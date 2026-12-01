package com.guide.chat.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.enums.ToolTraceStatus;
import com.guide.chat.mapper.ChatToolTraceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 工具轨迹写入（只追加）。
 *
 * <p>轨迹是**旁路审计**：写失败只 WARN，不阻断对话——但正常路径必须写，
 * 因为上下文回放与评测溯源都读它。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolTraceService {

    private final ChatToolTraceMapper mapper;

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
        trace.setArguments(arguments);
        trace.setResult(result);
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
}
