package com.guide.chat.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.enums.ToolTraceStatus;
import com.guide.chat.mapper.ChatToolTraceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工具轨迹载荷清洗：arguments / result 列是 MySQL JSON 类型，
 * 模型给的原始参数串可能是非法 JSON 或空串——直接入库会让整条 insert 失败、轨迹整行丢失。
 * 清洗必须保证「任何载荷都能落一行合法 JSON」，否则 SessionReplay 回放出现静默空洞。
 */
class ToolTraceServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private ChatToolTraceMapper mapper;
    private ToolTraceService service;

    @BeforeEach
    void setUp() {
        mapper = mock(ChatToolTraceMapper.class);
        when(mapper.insert(any(ChatToolTrace.class))).thenReturn(1);
        service = new ToolTraceService(mapper, JSON);
    }

    @Test
    @DisplayName("非法 JSON 参数：包成 {raw: 原文} 信封落库，轨迹行不丢")
    void invalidArgumentsJsonIsWrappedInEnvelope() throws Exception {
        String badArgs = "这不是JSON{{";

        service.record("s1", "m1", 1, "c1", "rag_search", badArgs,
                "{\"ok\":true}", ToolTraceStatus.OK, null, 10);

        ArgumentCaptor<ChatToolTrace> captor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(mapper).insert(captor.capture());
        String stored = captor.getValue().getArguments();
        JsonNode node = JSON.readTree(stored);
        assertThat(node.isObject()).isTrue();
        assertEquals(badArgs, node.path("raw").asText(), "原文必须原样保留在 raw 字段里");
    }

    @Test
    @DisplayName("空串参数：落为空对象 {}（无信息可保留，行照常落库）")
    void emptyArgumentsStoredAsEmptyObject() throws Exception {
        service.record("s1", "m1", 1, "c1", "rag_search", "",
                "{\"ok\":true}", ToolTraceStatus.OK, null, 10);

        ArgumentCaptor<ChatToolTrace> captor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(mapper).insert(captor.capture());
        JsonNode node = JSON.readTree(captor.getValue().getArguments());
        assertThat(node.isObject()).isTrue();
        assertThat(node.size()).isZero();
    }

    @Test
    @DisplayName("合法 JSON 参数：原样落库，不加信封")
    void validArgumentsJsonStoredVerbatim() throws Exception {
        String goodArgs = "{\"query\":\"活动后胸闷\"}";

        service.record("s1", "m1", 1, "c1", "rag_search", goodArgs,
                "{\"ok\":true}", ToolTraceStatus.OK, null, 10);

        ArgumentCaptor<ChatToolTrace> captor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(mapper).insert(captor.capture());
        JsonNode node = JSON.readTree(captor.getValue().getArguments());
        assertEquals("活动后胸闷", node.path("query").asText());
        assertThat(captor.getValue().getArguments()).doesNotContain("raw");
    }

    @Test
    @DisplayName("null 参数：按空对象落库")
    void nullArgumentsStoredAsEmptyObject() throws Exception {
        service.record("s1", "m1", 1, "c1", "rag_search", null,
                "{\"ok\":true}", ToolTraceStatus.OK, null, 10);

        ArgumentCaptor<ChatToolTrace> captor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(mapper).insert(captor.capture());
        JsonNode node = JSON.readTree(captor.getValue().getArguments());
        assertThat(node.isObject()).isTrue();
    }

    @Test
    @DisplayName("非法 JSON 结果：同样包信封——append-only 轨迹不因载荷内容丢行")
    void invalidResultJsonIsWrappedToo() throws Exception {
        String badResult = "模型吐的半截结果\"没有闭合";

        assertDoesNotThrow(() -> service.record("s1", "m1", 1, "c1", "rag_search",
                "{\"query\":\"x\"}", badResult, ToolTraceStatus.ERROR, "解析失败", 10));

        ArgumentCaptor<ChatToolTrace> captor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(mapper).insert(captor.capture());
        JsonNode node = JSON.readTree(captor.getValue().getResult());
        assertEquals(badResult, node.path("raw").asText());
    }

    @Test
    @DisplayName("裸控制字符混进参数（字符串内裸换行，非法 JSON）：包 raw 信封后原文可完整取回")
    void controlCharactersAreEscaped() throws Exception {
        // 字符串里带裸换行 = 非法 JSON（控制字符必须转义），清洗器应包信封且原文不丢
        String invalidWithBareNewline = "{\"query\":\"第一行\n第二行\"}";

        service.record("s1", "m1", 1, "c1", "rag_search", invalidWithBareNewline,
                "{\"ok\":true}", ToolTraceStatus.OK, null, 10);

        ArgumentCaptor<ChatToolTrace> captor = ArgumentCaptor.forClass(ChatToolTrace.class);
        verify(mapper).insert(captor.capture());
        JsonNode node = JSON.readTree(captor.getValue().getArguments());
        assertEquals(invalidWithBareNewline, node.path("raw").asText());
    }
}
