package com.guide.chat.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatToolTraceMapper;
import com.guide.chat.support.SessionReplay;
import com.guide.common.config.PromptProperties;
import com.guide.llm.client.ChatMsg;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.support.PromptBuilder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * agent 的上下文组装：每次模型调用前重建完整消息列表。
 *
 * <p><b>本轮起为全量回放</b>（工单 04）：不再使用旧链路的 8 条文本窗口，而是读本会话**全部**
 * {@code chat_message}（user / ai / question / info）与 {@code chat_tool_trace}，
 * 按「用户消息 → 该轮工具轨迹（assistant.tool_calls + tool 结果，按 seq）→ 该轮回复」重建
 * （{@link SessionReplay}）。历史工具结果逐字回放，不截断、不摘要、不做窗口裁剪；
 * 只有当前轮新检索的证据受 {@code EvidenceBudget} 的 7k 预算与注号约束。
 *
 * <p>当前用户消息与当前轮工具消息由循环负责追加，本类按 {@code currentUserMessageId} 排除，
 * 保证不重复。首轮（会话只有当前消息）回放为空，模型只看到 system + 当前原文。
 */
@Component
@RequiredArgsConstructor
public class AgentContextBuilder {

    private final PromptBuilder promptBuilder;
    private final PromptProperties prompts;
    private final ChatMessageMapper messageMapper;
    private final ChatToolTraceMapper traceMapper;

    /**
     * 基础消息：静态 system + 本会话全量回放 + 本轮背景（可选）+ 当前用户消息。
     *
     * <p>顺序刻意如此（工单 09）：静态 system 在最前、逐字节稳定，历史紧随其后，
     * 让 DeepSeek 的自动前缀缓存能命中「system + 历史」；所有按请求变化的内容
     * （候选科室 / 档案 / 记忆 / 部位 / 必须检索提示 / 强制结论）只出现在历史之后、
     * 当前用户消息之前的一条背景消息里。
     *
     * @param sessionId            当前会话 id
     * @param request              本轮装配参数（背景渲染用）
     * @param currentUserMessageId 本轮已落库的用户消息 id（从回放中排除，避免与循环追加重复）
     * @param mustRetrieve         本轮是否属于医疗/症状类（提示侧放进动态背景，不污染静态 system）
     */
    public List<ChatMsg> baseMessages(String sessionId, RagRequest request, String currentUserMessageId,
                                      boolean mustRetrieve) {
        return baseMessages(sessionId, request, currentUserMessageId, mustRetrieve, false);
    }

    /**
     * 基础消息（支持按终态模式切换静态 system 与动态背景协议提醒）：
     * {@code terminalToolMode=true} 时使用三分终态 Function Calling 模板；{@code false} 时使用传统分隔符模板。
     */
    public List<ChatMsg> baseMessages(String sessionId, RagRequest request, String currentUserMessageId,
                                      boolean mustRetrieve, boolean terminalToolMode) {
        List<ChatMsg> messages = new ArrayList<>();
        if (terminalToolMode) {
            String rules = prompts.getAgent().getTerminalToolRules();
            messages.add(promptBuilder.agentToolSystem(
                    rules != null && !rules.isBlank() ? rules : prompts.getAgent().getToolRules()));
        } else {
            messages.add(promptBuilder.agentSystem(prompts.getAgent().getToolRules()));
        }
        messages.addAll(replay(sessionId, currentUserMessageId));
        ChatMsg context = terminalToolMode
                ? promptBuilder.agentToolContext(request, mustRetrieve, request.forceConclusion())
                : promptBuilder.agentContext(request, mustRetrieve, request.forceConclusion());
        if (context != null) {
            messages.add(context);
        }
        messages.add(ChatMsg.user(request.query()));
        return messages;
    }

    /** 兼容旧调用：默认非医疗/症状类（不注入必须检索提示）。 */
    public List<ChatMsg> baseMessages(String sessionId, RagRequest request, String currentUserMessageId) {
        return baseMessages(sessionId, request, currentUserMessageId, false);
    }

    /** 本会话全量历史（不含当前用户消息与当前轮工具轨迹） */
    public List<ChatMsg> replay(String sessionId, String currentUserMessageId) {
        List<ChatMessage> messages = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByAsc(ChatMessage::getCreatedAt)
                .orderByAsc(ChatMessage::getId));
        List<ChatToolTrace> traces = traceMapper.selectList(Wrappers.<ChatToolTrace>lambdaQuery()
                .eq(ChatToolTrace::getSessionId, sessionId)
                .orderByAsc(ChatToolTrace::getCreatedAt)
                .orderByAsc(ChatToolTrace::getId));
        return SessionReplay.rebuild(messages, traces, currentUserMessageId);
    }
}
