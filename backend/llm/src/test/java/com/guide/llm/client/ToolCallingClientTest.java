package com.guide.llm.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.common.exception.TurnPausedException;
import com.guide.common.util.CancelToken;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    @DisplayName("流式工具轮 5 参重载：实时回调工具名与参数分片（供终态工具 reply 流式提取）")
    void streamToolTurnFiresOnToolArgDeltaCallback() {
        stubSse("""
                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"ask_followup","arguments":"{\\"reply\\":\\"请"}}]}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"问持续多久？\\"}"}}]},"finish_reason":"tool_calls"}]}

                data: [DONE]

                """);
        List<String> toolChunks = new ArrayList<>();

        ChatTurnResult result = new DeepSeekChatModel(properties, httpJson).chatTurnStream(
                List.of(ChatMsg.user("腰疼")),
                List.of(ToolDefinition.function("ask_followup", "追问", Map.of("type", "object"))),
                "auto", s -> {}, (name, chunk) -> toolChunks.add(name + ":" + chunk));

        assertThat(toolChunks).containsExactly("ask_followup:{\"reply\":\"请", "ask_followup:问持续多久？\"}");
        assertThat(result.toolCalls()).containsExactly(
                new ToolCall("c1", "ask_followup", "{\"reply\":\"请问持续多久？\"}"));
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

    @Test
    @DisplayName("JSON Mode 非流式：显式 response_format、不带工具与 stream_options，正文与 usage 照常解析")
    void jsonModeCarriesResponseFormatWithoutTools() {
        stub("""
                {"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"{\\"verdict\\":\\"ASK\\"}"}}],
                "usage":{"prompt_tokens":5,"completion_tokens":3,"total_tokens":8}}
                """);

        ChatTurnResult result = new DeepSeekChatModel(properties, httpJson)
                .chatJson(List.of(ChatMsg.user("我腰部疼痛持续很久了")));

        assertThat(capturedRequests).hasSize(1);
        assertThat(capturedRequests.get(0))
                .contains("\"response_format\":{\"type\":\"json_object\"}")
                .contains("\"stream\":false")
                .doesNotContain("\"tools\"")
                .doesNotContain("\"tool_choice\"")
                .doesNotContain("\"stream_options\"");
        assertThat(result.content()).isEqualTo("{\"verdict\":\"ASK\"}");
        assertThat(result.toolCalls()).isEmpty();
        assertThat(result.finishReason()).isEqualTo("stop");
        assertThat(result.usage()).isEqualTo(new Usage(5, 3, 8));
    }

    @Test
    @DisplayName("JSON Mode 非 2xx：沿用既有失败矩阵映射为 LLM_CALL_FAILED")
    void jsonModeFailureMapsToLlmCallFailed() {
        stubStatus(500, "{\"error\":\"boom\"}");

        assertThatThrownBy(() -> new DeepSeekChatModel(properties, httpJson)
                .chatJson(List.of(ChatMsg.user("你好"))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.LLM_CALL_FAILED.getCode()));
    }

    @Test
    @DisplayName("usage 缓存命中解析：读取 DeepSeek prompt_cache_hit_tokens 并兼容 cached_tokens")
    void parsesPromptCacheHitTokens() {
        stubSse("data: {\"choices\":[{\"delta\":{\"content\":\"好的\"},\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":1612,\"completion_tokens\":20,\"total_tokens\":1632,"
                + "\"prompt_cache_hit_tokens\":1408}}\n\n"
                + "data: [DONE]\n\n");

        ChatTurnResult streamResult = new DeepSeekChatModel(properties, httpJson)
                .chatTurnStream(List.of(ChatMsg.user("你好")), List.of(), null, d -> {});

        assertThat(streamResult.usage()).isEqualTo(new Usage(1612, 20, 1632, 1408));
    }

    @Test
    @DisplayName("流式取消（请求前已取消）：直接抛 TurnPausedException 且不发出 HTTP 请求")
    void preCancelledTokenThrowsTurnPausedWithoutSendingRequest() {
        stubSse("data: [DONE]\n\n");
        CancelToken token = new CancelToken();
        token.cancel();

        assertThatThrownBy(() -> new DeepSeekChatModel(properties, httpJson)
                .chatTurnStream(List.of(ChatMsg.user("胸口闷")), List.of(), null, d -> {}, null, token))
                .isInstanceOf(TurnPausedException.class);
        assertThat(capturedRequests).isEmpty();
    }

    @Test
    @DisplayName("流式取消（阻塞等待分片中取消）：立即中断流并抛 TurnPausedException，不走 LLM_CALL_FAILED")
    void cancelDuringStalledStreamAbortsImmediatelyWithTurnPaused() throws InterruptedException {
        CountDownLatch releaseServer = new CountDownLatch(1);
        server.createContext("/", exchange -> {
            capturedRequests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write("data: {\"choices\":[{\"delta\":{\"content\":\"我先查\"}}]}\n\n"
                        .getBytes(StandardCharsets.UTF_8));
                out.flush();
                releaseServer.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
                // 客户端主动断流预期会关闭连接
            }
        });

        CancelToken token = new CancelToken();
        List<String> deltas = new ArrayList<>();
        CountDownLatch firstDeltaSeen = new CountDownLatch(1);
        Thread canceller = new Thread(() -> {
            try {
                if (firstDeltaSeen.await(2, TimeUnit.SECONDS)) {
                    Thread.sleep(40);
                    token.cancel();
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        canceller.start();

        long startedAt = System.currentTimeMillis();
        try {
            assertThatThrownBy(() -> new DeepSeekChatModel(properties, httpJson)
                    .chatTurnStream(List.of(ChatMsg.user("胸口闷")), List.of(), null,
                            d -> {
                                deltas.add(d);
                                firstDeltaSeen.countDown();
                            },
                            null, token))
                    .isInstanceOf(TurnPausedException.class);
        } finally {
            releaseServer.countDown();
            canceller.join(2000);
        }
        long elapsed = System.currentTimeMillis() - startedAt;

        assertThat(deltas).containsExactly("我先查");
        assertThat(elapsed).isLessThan(2_000L);
    }

    @Test
    @DisplayName("新旧流式链路均只记录最后一份用量，重复分片和正文不重复计费")
    void observesUsageOncePerStream() {
        stubSse("""
                data: {"choices":[{"delta":{"content":"OK"}}],"usage":{"total_tokens":2}}

                data: {"choices":[],"usage":{"prompt_tokens":6,"completion_tokens":3,"total_tokens":9}}

                data: {"choices":[],"usage":{"prompt_tokens":6,"completion_tokens":3,"total_tokens":9}}

                data: [DONE]

                """);
        var calls = new ArrayList<Usage>();
        var model = new DeepSeekChatModel(properties, httpJson);
        ChatUsageScope.observe(calls::add, () -> {
            assertThat(model.chatStream(List.of(ChatMsg.user("旧")), ignored -> {})).isEqualTo("OK");
            return model.chatTurnStream(List.of(ChatMsg.user("新")), List.of(), null, ignored -> {});
        });
        assertThat(capturedRequests).hasSize(2).allSatisfy(body -> assertThat(body).contains("include_usage"));
        assertThat(calls).containsExactly(new Usage(6, 3, 9), new Usage(6, 3, 9));
    }

    @Test
    @DisplayName("嵌套作用域发生异常后恢复外层，线程复用不再上报上一名患者的用量")
    void restoresObservationAfterFailure() {
        var outer = new ArrayList<Usage>();
        var inner = new ArrayList<Usage>();
        var usage = new Usage(5, 1, 6);
        ChatUsageScope.observe(outer::add, () -> {
            assertThatThrownBy(() -> ChatUsageScope.observe(inner::add, () -> {
                ChatUsageScope.report(null);
                throw new IllegalStateException();
            })).isInstanceOf(IllegalStateException.class);
            ChatUsageScope.report(usage);
            return true;
        });
        ChatUsageScope.report(usage);
        assertThat(outer).containsExactly(usage);
        assertThat(inner).hasSize(1).containsNull();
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

    private void stubStatus(int status, String responseBody) {
        server.createContext("/", exchange -> {
            capturedRequests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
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
