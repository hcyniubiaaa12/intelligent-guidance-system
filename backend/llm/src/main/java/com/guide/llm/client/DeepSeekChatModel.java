package com.guide.llm.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.common.exception.TurnPausedException;
import com.guide.common.util.CancelToken;
import com.guide.llm.config.LlmProperties;
import com.guide.llm.support.HttpJson;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * DeepSeek 对话模型（OpenAI 兼容 /chat/completions）。
 * 流式与非流式共用同一请求体，只有 stream 开关不同。
 */
@Slf4j
@Component
public class DeepSeekChatModel implements ChatModel {

    private static final String DONE = "[DONE]";

    private final LlmProperties properties;
    private final HttpJson http;

    public DeepSeekChatModel(LlmProperties properties, HttpJson http) {
        this.properties = properties;
        this.http = http;
    }

    @Override
    public String chat(List<ChatMsg> messages) {
        requireKey();
        long start = System.currentTimeMillis();
        JsonNode response = http.postJson(url(), authHeaders(), requestBody(messages, false));
        String content = response.path("choices").path(0).path("message").path("content").asText("");
        if (log.isDebugEnabled()) {
            log.debug("对话模型（非流式）：model={} 消息={} 条｜耗时 {} ms｜输出 {} 字",
                    properties.getDeepseek().getModel(), messages.size(),
                    System.currentTimeMillis() - start, content.length());
        }
        return content;
    }

    @Override
    public String chatStream(List<ChatMsg> messages, Consumer<String> onDelta) {
        requireKey();
        long start = System.currentTimeMillis();
        StringBuilder full = new StringBuilder();
        http.postStream(url(), authHeaders(), requestBody(messages, true), line -> {
            String payload = ssePayload(line);
            if (payload == null || DONE.equals(payload)) {
                return;
            }
            try {
                JsonNode delta = http.mapper().readTree(payload)
                        .path("choices").path(0).path("delta").path("content");
                if (delta.isTextual() && !delta.asText().isEmpty()) {
                    full.append(delta.asText());
                    onDelta.accept(delta.asText());
                }
            } catch (Exception e) {
                // 单行解析失败不影响整体流：跳过该增量
                log.debug("跳过无法解析的流式分片：{}", payload);
            }
        });
        if (log.isDebugEnabled()) {
            log.debug("对话模型（流式）：model={} 消息={} 条｜耗时 {} ms｜输出 {} 字",
                    properties.getDeepseek().getModel(), messages.size(),
                    System.currentTimeMillis() - start, full.length());
        }
        return full.toString();
    }

    @Override
    public ChatTurnResult chatTurn(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice) {
        requireKey();
        long start = System.currentTimeMillis();
        JsonNode response = http.postJson(url(), authHeaders(),
                requestBody(messages, tools, toolChoice, false, false));
        JsonNode choice = response.path("choices").path(0);
        JsonNode message = choice.path("message");
        ChatTurnResult result = new ChatTurnResult(
                textOrNull(message.path("content")),
                parseToolCalls(message.path("tool_calls")),
                textOrNull(choice.path("finish_reason")),
                parseUsage(response.path("usage")));
        if (log.isDebugEnabled()) {
            log.debug("对话模型（工具轮/非流式）：model={} 消息={} 条｜耗时 {} ms｜工具调用 {} 次｜finish_reason={}",
                    properties.getDeepseek().getModel(), messages.size(),
                    System.currentTimeMillis() - start, result.toolCalls().size(), result.finishReason());
        }
        return result;
    }

    @Override
    public ChatTurnResult chatTurnStream(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice,
                                         Consumer<String> onDelta) {
        return chatTurnStream(messages, tools, toolChoice, onDelta, null);
    }

    @Override
    public ChatTurnResult chatTurnStream(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice,
                                         Consumer<String> onDelta,
                                         BiConsumer<String, String> onToolArgDelta) {
        return chatTurnStream(messages, tools, toolChoice, onDelta, onToolArgDelta, CancelToken.NONE);
    }

    @Override
    public ChatTurnResult chatTurnStream(List<ChatMsg> messages, List<ToolDefinition> tools, String toolChoice,
                                         Consumer<String> onDelta,
                                         BiConsumer<String, String> onToolArgDelta,
                                         CancelToken cancelToken) {
        requireKey();
        long start = System.currentTimeMillis();
        StringBuilder full = new StringBuilder();
        Map<Integer, ToolCallBuilder> toolCalls = new TreeMap<>();
        String[] finishReason = new String[1];
        Usage[] usage = new Usage[1];
        http.postStream(url(), authHeaders(), requestBody(messages, tools, toolChoice, true, true), line -> {
            String payload = ssePayload(line);
            if (payload == null || DONE.equals(payload)) {
                return;
            }
            try {
                JsonNode chunk = http.mapper().readTree(payload);
                JsonNode usageNode = chunk.path("usage");
                if (usageNode.isObject()) {
                    usage[0] = parseUsage(usageNode);
                }
                JsonNode choice = chunk.path("choices").path(0);
                if (choice.isMissingNode()) {
                    // include_usage 的最后一个 chunk 只有 usage、没有 choices
                    return;
                }
                String fr = textOrNull(choice.path("finish_reason"));
                if (fr != null) {
                    finishReason[0] = fr;
                }
                JsonNode content = choice.path("delta").path("content");
                if (content.isTextual() && !content.asText().isEmpty()) {
                    full.append(content.asText());
                    onDelta.accept(content.asText());
                }
                JsonNode fragments = choice.path("delta").path("tool_calls");
                if (fragments.isArray()) {
                    for (JsonNode fragment : fragments) {
                        int index = fragment.path("index").asInt(0);
                        ToolCallBuilder builder = toolCalls.computeIfAbsent(index, k -> new ToolCallBuilder());
                        String argChunk = builder.append(fragment);
                        if (onToolArgDelta != null && argChunk != null && !argChunk.isEmpty()) {
                            onToolArgDelta.accept(builder.currentName(), argChunk);
                        }
                    }
                }
            } catch (TurnPausedException | BizException e) {
                // 主动暂停或 SSE 断连必须立即向上冒泡，不得当作单行解析异常吞掉
                throw e;
            } catch (Exception e) {
                // 单行解析失败不影响整体流：跳过该增量
                log.debug("跳过无法解析的流式分片：{}", payload);
            }
        }, cancelToken);
        List<ToolCall> calls = toolCalls.values().stream().map(ToolCallBuilder::build).toList();
        ChatTurnResult result = new ChatTurnResult(full.isEmpty() ? null : full.toString(), calls,
                finishReason[0], usage[0]);
        if (log.isDebugEnabled()) {
            log.debug("对话模型（工具轮/流式）：model={} 消息={} 条｜耗时 {} ms｜工具调用 {} 次｜finish_reason={}",
                    properties.getDeepseek().getModel(), messages.size(),
                    System.currentTimeMillis() - start, result.toolCalls().size(), result.finishReason());
        }
        return result;
    }

    @Override
    public ChatTurnResult chatJson(List<ChatMsg> messages) {
        requireKey();
        long start = System.currentTimeMillis();
        JsonNode response = http.postJson(url(), authHeaders(), jsonRequestBody(messages));
        JsonNode choice = response.path("choices").path(0);
        JsonNode message = choice.path("message");
        ChatTurnResult result = new ChatTurnResult(
                textOrNull(message.path("content")),
                List.of(),
                textOrNull(choice.path("finish_reason")),
                parseUsage(response.path("usage")));
        if (log.isDebugEnabled()) {
            log.debug("对话模型（JSON Mode/非流式）：model={} 消息={} 条｜耗时 {} ms｜输出 {} 字｜finish_reason={}",
                    properties.getDeepseek().getModel(), messages.size(),
                    System.currentTimeMillis() - start,
                    result.content() == null ? 0 : result.content().length(), result.finishReason());
        }
        return result;
    }

    /** 取 SSE data 行负载；非 data 行（注释、事件名、空行）返回 null */
    private String ssePayload(String line) {
        if (line == null || !line.startsWith("data:")) {
            return null;
        }
        String payload = line.substring("data:".length()).trim();
        return payload.isEmpty() ? null : payload;
    }

    private Map<String, Object> requestBody(List<ChatMsg> messages, boolean stream) {
        // 旧纯文本调用：不带工具、不带 stream_options，请求形态保持原样
        return requestBody(messages, List.of(), null, stream, false);
    }

    private Map<String, Object> requestBody(List<ChatMsg> messages, List<ToolDefinition> tools,
                                            String toolChoice, boolean stream, boolean includeUsage) {
        List<Map<String, Object>> payload = new ArrayList<>(messages.size());
        for (ChatMsg msg : messages) {
            payload.add(messageBody(msg));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getDeepseek().getModel());
        body.put("messages", payload);
        body.put("stream", stream);
        body.put("temperature", properties.getDeepseek().getTemperature());
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools.stream().map(this::toolBody).toList());
            if (StringUtils.hasText(toolChoice)) {
                body.put("tool_choice", toolChoice);
            }
        }
        if (stream && includeUsage) {
            body.put("stream_options", Map.of("include_usage", true));
        }
        return body;
    }

    /** JSON Mode 请求体：普通非流式请求 + {@code response_format}；**不携带工具定义**。 */
    private Map<String, Object> jsonRequestBody(List<ChatMsg> messages) {
        Map<String, Object> body = requestBody(messages, List.of(), null, false, false);
        body.put("response_format", Map.of("type", "json_object"));
        return body;
    }

    /** 消息序列化：content 允许为 null（assistant 工具调用轮），不能用 Map.of */
    private Map<String, Object> messageBody(ChatMsg msg) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("role", msg.role());
        if (!msg.toolCalls().isEmpty()) {
            node.put("content", msg.content());
            node.put("tool_calls", msg.toolCalls().stream().map(this::toolCallBody).toList());
        } else if ("tool".equals(msg.role())) {
            node.put("tool_call_id", msg.toolCallId());
            node.put("content", msg.content());
        } else {
            node.put("content", msg.content());
        }
        return node;
    }

    private Map<String, Object> toolBody(ToolDefinition tool) {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", tool.name());
        function.put("description", tool.description());
        function.put("parameters", tool.parameters());
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("type", "function");
        node.put("function", function);
        return node;
    }

    private Map<String, Object> toolCallBody(ToolCall call) {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", call.name());
        function.put("arguments", call.arguments());
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", call.id());
        node.put("type", "function");
        node.put("function", function);
        return node;
    }

    private List<ToolCall> parseToolCalls(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<ToolCall> calls = new ArrayList<>(node.size());
        for (JsonNode item : node) {
            JsonNode function = item.path("function");
            calls.add(new ToolCall(textOrNull(item.path("id")), textOrNull(function.path("name")),
                    textOrNull(function.path("arguments"))));
        }
        return calls;
    }

    /** usage 整体缺失时返回 null（明确降级），不抛异常 */
    private Usage parseUsage(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        // DeepSeek 返回顶层 prompt_cache_hit_tokens；兼容 OpenAI 风格的 prompt_tokens_details.cached_tokens
        Integer cacheHit = intOrNull(node.path("prompt_cache_hit_tokens"));
        if (cacheHit == null) {
            cacheHit = intOrNull(node.path("prompt_tokens_details").path("cached_tokens"));
        }
        return new Usage(intOrNull(node.path("prompt_tokens")),
                intOrNull(node.path("completion_tokens")),
                intOrNull(node.path("total_tokens")),
                cacheHit);
    }

    private String textOrNull(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }

    private Integer intOrNull(JsonNode node) {
        return node != null && node.isNumber() ? node.asInt() : null;
    }

    private Map<String, String> authHeaders() {
        return Map.of("Authorization", "Bearer " + properties.getDeepseek().getApiKey());
    }

    private String url() {
        return trimTrailingSlash(properties.getDeepseek().getBaseUrl()) + "/chat/completions";
    }

    private void requireKey() {
        if (!StringUtils.hasText(properties.getDeepseek().getApiKey())) {
            throw new BizException(ErrorCode.LLM_NOT_CONFIGURED, "llm.deepseek.api-key 为空");
        }
    }

    private String trimTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /** 流式工具调用分片聚合器：同一 index 的 id / 名称 / 参数按到达顺序拼接 */
    private static final class ToolCallBuilder {
        private final StringBuilder id = new StringBuilder();
        private final StringBuilder name = new StringBuilder();
        private final StringBuilder arguments = new StringBuilder();

        String append(JsonNode fragment) {
            JsonNode idNode = fragment.path("id");
            if (idNode.isTextual()) {
                id.append(idNode.asText());
            }
            JsonNode function = fragment.path("function");
            JsonNode nameNode = function.path("name");
            if (nameNode.isTextual()) {
                name.append(nameNode.asText());
            }
            JsonNode argumentsNode = function.path("arguments");
            if (argumentsNode.isTextual()) {
                String chunk = argumentsNode.asText();
                arguments.append(chunk);
                return chunk;
            }
            return null;
        }

        String currentName() {
            return name.toString();
        }

        ToolCall build() {
            return new ToolCall(id.toString(), name.toString(), arguments.toString());
        }
    }
}
