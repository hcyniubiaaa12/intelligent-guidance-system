package com.guide.llm.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.llm.config.LlmProperties;
import com.guide.llm.support.HttpJson;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * LLM 适配层工具协议测试（缝二）：用本地桩 HTTP 服务验证工具请求携带与工具调用解析，
 * 不发真实模型请求。
 */
class ToolCallingClientTest {

    private HttpServer server;
    private LlmProperties properties;
    private HttpJson httpJson;
    private final List<String> capturedRequests = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        properties = new LlmProperties();
        properties.getDeepseek().setApiKey("test-key");
        properties.getDeepseek().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.getDeepseek().setModel("deepseek-chat");
        httpJson = new HttpJson(new ObjectMapper(), properties);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    @DisplayName("非流式工具轮：请求带 tools/tool_choice，解析 tool_calls、finish_reason 与 usage")
    void nonStreamToolTurnParsesToolCalls() {
        stub("""
                {"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,
                "tool_calls":[{"id":"call_1","type":"function","function":{"name":"rag_search","arguments":"{\\"query\\":\\"胸口闷\\"}"}}]}}],
                "usage":{"prompt_tokens":12,"completion_tokens":7,"total_tokens":19}}
                """);
        List<ToolDefinition> tools = List.of(ToolDefinition.function(
                "rag_search", "检索分诊知识", Map.of("type", "object")));

        ChatTurnResult result = new DeepSeekChatModel(properties, httpJson)
                .chatTurn(List.of(ChatMsg.user("胸口闷挂什么科")), tools, "auto");

        assertThat(capturedRequests).hasSize(1);
        assertThat(capturedRequests.get(0))
                .contains("\"tools\"")
                .contains("\"tool_choice\":\"auto\"")
                .contains("\"name\":\"rag_search\"");
        assertThat(result.content()).isNull();
        assertThat(result.finishReason()).isEqualTo("tool_calls");
        assertThat(result.toolCalls()).containsExactly(
                new ToolCall("call_1", "rag_search", "{\"query\":\"胸口闷\"}"));
        assertThat(result.usage()).isEqualTo(new Usage(12, 7, 19));
    }

    @Test
    @DisplayName("流式工具轮：delta.tool_calls 按 index 聚合 id/名称/参数分片，正文照常回调")
    void streamToolTurnAggregatesFragmentArgumentsByIndex() {
        stubSse("""
                data: {"choices":[{"delta":{"role":"assistant","content":""}}]}

                data: {"choices":[{"delta":{"content":"我先查"}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_9","type":"function","function":{"name":"rag_","arguments":"{\\"que"}}]}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"search","arguments":"ry\\":\\"胸"}}]}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"口闷\\"}"}}]},"finish_reason":"tool_calls"}]}

                data: {"choices":[],"usage":{"prompt_tokens":20,"completion_tokens":8,"total_tokens":28}}

                data: [DONE]

                """);
        List<String> deltas = new ArrayList<>();

        ChatTurnResult result = new DeepSeekChatModel(properties, httpJson).chatTurnStream(
                List.of(ChatMsg.user("胸口闷挂什么科")),
                List.of(ToolDefinition.function("rag_search", "检索分诊知识", Map.of("type", "object"))),
                "auto", deltas::add);

        assertThat(deltas).containsExactly("我先查");
        assertThat(result.content()).isEqualTo("我先查");
        assertThat(result.toolCalls()).containsExactly(
                new ToolCall("call_9", "rag_search", "{\"query\":\"胸口闷\"}"));
        assertThat(result.finishReason()).isEqualTo("tool_calls");
        assertThat(result.usage()).isEqualTo(new Usage(20, 8, 28));
        assertThat(capturedRequests.get(0)).contains("\"stream_options\":{\"include_usage\":true}");
    }

    @Test
    @DisplayName("usage 缺失：降级为 null，正文与结束原因照常返回，不抛异常")
    void missingUsageDegradesToNull() {
        stub("""
                {"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"好的"}}]}
                """);

        ChatTurnResult result = new DeepSeekChatModel(properties, httpJson)
                .chatTurn(List.of(ChatMsg.user("谢谢")),
                        List.of(ToolDefinition.function("rag_search", "检索", Map.of("type", "object"))),
                        "auto");

        assertThat(result.usage()).isNull();
        assertThat(result.content()).isEqualTo("好的");
        assertThat(result.finishReason()).isEqualTo("stop");
        assertThat(result.toolCalls()).isEmpty();
    }

    @Test
    @DisplayName("消息序列化：assistant tool_calls 可空正文、tool 角色回填 tool_call_id，不触发空指针")
    void serializesToolMessagesWithNullableContent() throws IOException {
        stub("""
                {"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"完成"}}]}
                """);
        List<ChatMsg> messages = List.of(
                ChatMsg.user("胸口闷"),
                new ChatMsg("assistant", null, null,
                        List.of(new ToolCall("call_1", "rag_search", "{}"))),
                ChatMsg.tool("call_1", "{\"results\":[]}"));

        new DeepSeekChatModel(properties, httpJson).chatTurn(messages,
                List.of(ToolDefinition.function("rag_search", "检索", Map.of("type", "object"))), null);

        com.fasterxml.jackson.databind.JsonNode body =
                new ObjectMapper().readTree(capturedRequests.get(0));
        com.fasterxml.jackson.databind.JsonNode assistant = body.path("messages").path(1);
        assertThat(assistant.path("role").asText()).isEqualTo("assistant");
        assertThat(assistant.has("content")).isTrue();
        assertThat(assistant.path("content").isNull()).isTrue();
        assertThat(assistant.path("tool_calls").path(0).path("id").asText()).isEqualTo("call_1");
        assertThat(assistant.path("tool_calls").path(0).path("function").path("name").asText())
                .isEqualTo("rag_search");
        com.fasterxml.jackson.databind.JsonNode tool = body.path("messages").path(2);
        assertThat(tool.path("role").asText()).isEqualTo("tool");
        assertThat(tool.path("tool_call_id").asText()).isEqualTo("call_1");
        assertThat(tool.path("content").asText()).isEqualTo("{\"results\":[]}");
        assertThat(body.has("tool_choice")).isFalse();
    }

    private void stub(String responseBody) {
        ObjectMapper mapper = new ObjectMapper();
        server.createContext("/", exchange -> {
            String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedRequests.add(raw);
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    private void stubSse(String sseText) {
        server.createContext("/", exchange -> {
            capturedRequests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = sseText.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }
}
