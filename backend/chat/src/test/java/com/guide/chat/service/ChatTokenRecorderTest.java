package com.guide.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.chat.mapper.ChatTokenUsageMapper;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.DeepSeekChatModel;
import com.guide.llm.config.LlmProperties;
import com.guide.llm.support.HttpJson;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ChatTokenRecorderTest {
    private final ChatTokenUsageMapper mapper = mock(ChatTokenUsageMapper.class);
    private final ChatTokenRecorder recorder = new ChatTokenRecorder(mapper);
    private final HttpJson http = mock(HttpJson.class);
    private final DeepSeekChatModel model;
    private final List<ChatMsg> messages = List.of(ChatMsg.user("测试"));

    ChatTokenRecorderTest() {
        var properties = new LlmProperties();
        properties.getDeepseek().setApiKey("test-key");
        model = new DeepSeekChatModel(properties, http);
    }

    @Test
    void measuresEachResponseOnceAndResumesOnlyNewCalls() throws IOException {
        List<List<ChatTokenUsageMapper.Call>> calls = new ArrayList<>();
        when(mapper.append(eq("s"), eq("message"), anyList())).thenAnswer(invocation -> {
            calls.add(invocation.getArgument(2));
            return calls.get(calls.size() - 1).size();
        });
        ObjectMapper json = new ObjectMapper();
        when(http.postJson(anyString(), anyMap(), any())).thenReturn(
                json.readTree("""
                        {"usage":{"prompt_tokens":100,"completion_tokens":40,"total_tokens":140,"prompt_cache_hit_tokens":90}}
                        """),
                json.readTree("""
                        {"usage":{"prompt_tokens":2000000000,"completion_tokens":2000000000}}
                        """),
                json.readTree("""
                        {"usage":{"prompt_tokens":1,"completion_tokens":-1,"total_tokens":4294967300}}
                        """),
                json.readTree("{}"),
                json.readTree("""
                        {"usage":{"total_tokens":16}}
                        """));

        recorder.measure("s", "message", () -> {
            model.chat(messages);
            model.chatTurn(messages, List.of(), null);
            model.chatJson(messages);
            return model.chat(messages);
        });
        recorder.measure("s", "message", () -> model.chat(messages));

        assertEquals(2, calls.size());
        var batch = calls.get(0);
        assertEquals(4, batch.size());
        assertEquals(140L, batch.get(0).total());
        assertEquals(4_000_000_000L, batch.get(1).total());
        assertNull(batch.get(2).total());
        assertNull(batch.get(3).total());
        assertEquals(4, batch.stream().map(ChatTokenUsageMapper.Call::id).distinct().count());
        assertEquals(1, calls.get(1).size());
        assertEquals(16L, calls.get(1).get(0).total());
    }

    @Test
    void exceptionsFlushAlreadyReceivedUsageWithoutReplacingTheTurnFailure() throws IOException {
        when(http.postJson(anyString(), anyMap(), any())).thenReturn(new ObjectMapper().readTree("{}"));
        when(mapper.append(anyString(), anyString(), anyList())).thenThrow(new IllegalStateException("数据库暂不可用"));
        var original = new IllegalArgumentException("轮次中断");
        assertSame(original, assertThrows(IllegalArgumentException.class, () -> recorder.measure("s", "m", () -> {
            model.chat(messages);
            throw original;
        })));
        assertEquals("完成", recorder.measure("s", "m2", () -> {
            model.chat(messages);
            return "完成";
        }));
        verify(mapper).append(eq("s"), eq("m"), anyList());
        verify(mapper).append(eq("s"), eq("m2"), anyList());
    }

    @Test
    void noModelOrOutOfScopeCallWritesNothing() throws IOException {
        when(http.postJson(anyString(), anyMap(), any())).thenReturn(new ObjectMapper().readTree("{}"));
        recorder.measure("s", "m", () -> true);
        model.chatJson(messages);
        verifyNoInteractions(mapper);
    }
}
