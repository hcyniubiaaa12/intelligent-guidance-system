package com.guide.chat.service;

import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.support.ChatHistory;
import com.guide.common.config.PromptProperties;
import com.guide.llm.client.ChatMsg;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.dto.RagTurn;
import com.guide.rag.support.PromptBuilder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * agent 的上下文组装：基础消息列表（system + 文本历史 + 当前用户消息）。
 *
 * <p>本工单只做单轮：历史走现有文本窗口（{@link ChatHistory#HISTORY_LIMIT}），
 * **不**回放历史工具调用；全量回放归工单 04。本工单内的工具调用与结果由循环在运行中
 * 追加到消息列表，保证同一轮内模型能看到上一次工具结果。
 */
@Component
@RequiredArgsConstructor
public class AgentContextBuilder {

    private final PromptBuilder promptBuilder;
    private final PromptProperties prompts;
    private final ChatMessageMapper messageMapper;

    /** 基础消息：agent 版 system（含工具规则）+ 历史 + 当前用户消息 */
    public List<ChatMsg> baseMessages(RagRequest request) {
        return promptBuilder.buildAgent(request, prompts.getAgent().getToolRules());
    }

    /** 本会话文本历史（不含刚落的当前用户消息） */
    public List<RagTurn> history(String sessionId) {
        return ChatHistory.load(messageMapper, sessionId);
    }
}
