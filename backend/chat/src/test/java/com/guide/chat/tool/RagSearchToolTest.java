package com.guide.chat.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.common.model.ChunkHit;
import com.guide.common.model.MemoryHit;
import com.guide.common.port.MemoryRecallPort;
import com.guide.rag.RagService;
import com.guide.rag.dto.DeptOption;
import com.guide.rag.dto.ParentContextHit;
import com.guide.rag.dto.RagContext;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.dto.RagTurn;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * rag_search 工具的参数校验与上下文复用（缝一的工具侧补充）。
 *
 * <p>它不测循环，只测工具本身的外部契约：非法参数不调用检索、成功时**只替换 query**，
 * 其余档案/偏好/部位/科室/记忆端口/检索参数原样复用；单次最多 5 条。
 */
class RagSearchToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private RagService ragService;
    private RagSearchTool tool;
    private AgentToolContext context;

    @BeforeEach
    void setUp() {
        ragService = mock(RagService.class);
        tool = new RagSearchTool(ragService, JSON);
        MemoryRecallPort port = (query, vector) -> List.of();
        RagRequest request = new RagRequest(
                "原始主诉", List.of(new RagTurn("user", "上一句")),
                List.of(new DeptOption("d-cardio", "心血管内科", "诊治心脏疾病")),
                false, 20, 5, "糖尿病史", List.of("左腹部"), List.of("讲慢一点"),
                port, 0.7, 500, 5, 3);
        context = new AgentToolContext("u1", "s1", request);
    }

    @Test
    @DisplayName("参数非法（坏 JSON / 缺 query）：返回错误结果，不调用检索")
    void invalidArgumentsDoNotRetrieve() {
        ToolExecution badJson = tool.execute(context, "{not-json");
        assertFalse(badJson.ok());
        assertThat(badJson.errorMessage()).contains("参数非法");

        ToolExecution blank = tool.execute(context, "{\"query\":\"  \"}");
        assertFalse(blank.ok());
        assertThat(blank.errorMessage()).contains("query 不能为空");

        verify(ragService, never()).retrieve(any());
    }

    @Test
    @DisplayName("成功：只用工具 query 替换本轮原文，其余上下文原样复用；单次最多 5 条")
    void successfulSearchReusesContext() {
        List<ChunkHit> chunks = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            chunks.add(new ChunkHit("c" + i, "d-cardio", "标题" + i, "正文" + i, 0.9 - i * 0.01));
        }
        List<MemoryHit> memory = List.of(
                new MemoryHit("m-pref", "preference", "回答方式", "讲慢一点", 0.9, null, null),
                new MemoryHit("m-bg", "background_health", "慢病", "2型糖尿病", 0.8, null, null));
        when(ragService.retrieve(any())).thenReturn(new RagContext(
                "活动后胸闷", "活动后胸闷", chunks, 6, 6, memory, "", "活动后胸闷", 0.7));

        ToolExecution execution = tool.execute(context, "{\"query\":\"活动后胸闷\"}");

        assertTrue(execution.ok());
        ArgumentCaptor<RagRequest> captor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(captor.capture());
        RagRequest actual = captor.getValue();
        assertThat(actual.query()).isEqualTo("活动后胸闷");
        assertThat(actual.history()).isEqualTo(context.ragRequest().history());
        assertThat(actual.deptOptions()).isEqualTo(context.ragRequest().deptOptions());
        assertThat(actual.profileText()).isEqualTo("糖尿病史");
        assertThat(actual.parts()).containsExactly("左腹部");
        assertThat(actual.preferences()).containsExactly("讲慢一点");
        assertThat(actual.memoryRecallPort()).isSameAs(context.ragRequest().memoryRecallPort());
        assertThat(actual.topK()).isEqualTo(20);
        assertThat(actual.topN()).isEqualTo(5);

        RagSearchResult result = execution.ragSearch();
        assertThat(result.hits()).hasSize(5);
        assertThat(result.memory()).hasSize(1);
        assertThat(result.memory().get(0).value()).isEqualTo("2型糖尿病");

        JsonNode json = read(execution.resultJson());
        assertThat(json.path("query").asText()).isEqualTo("活动后胸闷");
        assertThat(json.path("results").size()).isEqualTo(5);
        assertThat(json.path("memory").get(0).asText()).isEqualTo("2型糖尿病");
        assertFalse(json.has("backgroundContexts"));
        assertFalse(json.path("truncated").asBoolean());
    }

    @Test
    @DisplayName("存在父块背景上下文时透传到 RagSearchResult 并在 JSON 独立分区附带说明")
    void forwardsParentContextsWhenPresent() {
        List<ChunkHit> chunks = List.of(new ChunkHit("c1", "d-cardio", "胸痛表", "劳力性压榨痛", 0.91));
        List<ParentContextHit> parents = List.of(
                new ParentContextHit("p1", "doc1", "三、胸痛跨科室鉴别决策表", "完整鉴别表正文", 0.02, 1, 2));
        when(ragService.retrieve(any())).thenReturn(new RagContext(
                "胸痛", "胸痛", chunks, 1, 1, List.of(), "", "胸痛", 0.7, parents));

        ToolExecution execution = tool.execute(context, "{\"query\":\"胸痛\"}");

        assertTrue(execution.ok());
        assertThat(execution.ragSearch().parentContexts()).singleElement()
                .satisfies(p -> {
                    assertThat(p.parentId()).isEqualTo("p1");
                    assertThat(p.content()).isEqualTo("完整鉴别表正文");
                });
        JsonNode json = read(execution.resultJson());
        assertThat(json.path("backgroundNote").asText()).contains("不占引用注号");
        assertThat(json.path("backgroundContexts").size()).isEqualTo(1);
        assertThat(json.path("backgroundContexts").get(0).path("parentId").asText()).isEqualTo("p1");
    }

    @Test
    @DisplayName("透传父块开关：context.ragRequest().includeParentContexts() 为 false 时传给 RagService")
    void forwardsIncludeParentContextsFlagToRagService() {
        AgentToolContext disabled = new AgentToolContext("u1", "s1",
                context.ragRequest().withIncludeParentContexts(false));
        when(ragService.retrieve(any())).thenReturn(new RagContext("胸痛", "胸痛", List.of(), 0, 0));

        tool.execute(disabled, "{\"query\":\"胸痛\"}");

        ArgumentCaptor<RagRequest> captor = ArgumentCaptor.forClass(RagRequest.class);
        verify(ragService).retrieve(captor.capture());
        assertFalse(captor.getValue().includeParentContexts());
    }

    private JsonNode read(String json) {
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            throw new AssertionError("工具结果不是合法 JSON：" + json, e);
        }
    }
}
