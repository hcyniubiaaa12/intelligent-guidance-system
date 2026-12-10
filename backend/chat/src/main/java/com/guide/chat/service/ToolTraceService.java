package com.guide.chat.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.enums.ToolTraceStatus;
import com.guide.chat.mapper.ChatToolTraceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;

/**
 * 工具轨迹写入（只追加）。
 *
 * <p>轨迹是**旁路审计**：写失败只 WARN，不阻断对话——但正常路径必须写，
 * 因为上下文回放与评测溯源都读它。
 *
 * <p><b>载荷清洗</b>：{@code arguments} / {@code result} 列是 MySQL JSON 类型，
 * 只收合法 JSON。模型的原始参数串与工具的错误信息不保证合法（畸形 JSON、空串、裸控制字符
 * 都会出现），直接入库会让整条 insert 失败、轨迹整行丢失——回放与评测就出现静默空洞。
 * 故入库前统一清洗：合法 JSON 原样保存；非法 / 空 / null 包成 {@code {"raw":"<原文>"}} 信封，
 * 原文经 Jackson 转义后必为合法 JSON。**轨迹绝不因载荷内容丢行**。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolTraceService {

    private final ChatToolTraceMapper mapper;
    private final ObjectMapper objectMapper;

    public ChatToolTrace record(String sessionId, String messageId, int seq, String toolCallId,
                                String toolName, String arguments, String result,
                                ToolTraceStatus status, String errorMsg, long latencyMs) {
        ChatToolTrace trace = new ChatToolTrace();
        trace.setId(IdWorker.getIdStr());
        trace.setSessionId(sessionId);
        trace.setMessageId(messageId);
        trace.setSeq(seq);
        trace.setToolCallId(toolCallId);
        trace.setToolName(toolName);
        trace.setArguments(jsonSafe(arguments));
        trace.setResult(jsonSafe(result));
        trace.setStatus(status);
        trace.setErrorMsg(errorMsg);
        trace.setLatencyMs((int) Math.min(Integer.MAX_VALUE, Math.max(0, latencyMs)));
        try {
            mapper.insert(trace);
        } catch (RuntimeException e) {
            log.warn("工具轨迹写入失败（不影响本轮对话）：sessionId={} seq={} tool={} 原因={}",
                    sessionId, seq, toolName, e.getMessage());
        }
        return trace;
    }

    /**
     * 按会话与触发用户消息查询本轮已落库的工具轨迹（按 seq 升序）。
     * 在内存中再做一次 messageId 过滤与排序，兼容测试桩返回整会话轨迹的写法。
     */
    public List<ChatToolTrace> listByMessage(String sessionId, String messageId) {
        if (sessionId == null || sessionId.isBlank() || messageId == null || messageId.isBlank()) {
            return List.of();
        }
        List<ChatToolTrace> rows = mapper.selectList(Wrappers.<ChatToolTrace>lambdaQuery()
                .eq(ChatToolTrace::getSessionId, sessionId)
                .eq(ChatToolTrace::getMessageId, messageId)
                .orderByAsc(ChatToolTrace::getSeq)
                .orderByAsc(ChatToolTrace::getCreatedAt)
                .orderByAsc(ChatToolTrace::getId));
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        return rows.stream()
                .filter(t -> t != null && messageId.equals(t.getMessageId()))
                .sorted(Comparator
                        .comparingInt((ChatToolTrace t) -> t.getSeq() == null ? Integer.MAX_VALUE : t.getSeq())
                        .thenComparing(ChatToolTrace::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(ChatToolTrace::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    /**
     * JSON 列安全化：合法 JSON 原样返回；空 / null 返回空对象；其余包成 {@code {"raw":"..."}}。
     * 信封里的原文由 Jackson 序列化，转义后的字符串必然是合法 JSON。
     */
    private String jsonSafe(String value) {
        if (value == null || value.isBlank()) {
            return "{}";
        }
        try {
            objectMapper.readTree(value);
            return value;
        } catch (Exception e) {
            log.debug("工具轨迹载荷不是合法 JSON，包 raw 信封入库：{} 字", value.length());
            return rawEnvelope(value);
        }
    }

    private String rawEnvelope(String value) {
        com.fasterxml.jackson.databind.node.ObjectNode root = objectMapper.createObjectNode();
        root.put("raw", value);
        return root.toString();
    }
}
