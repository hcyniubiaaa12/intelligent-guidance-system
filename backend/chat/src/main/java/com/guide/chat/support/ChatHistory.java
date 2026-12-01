package com.guide.chat.support;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.rag.dto.RagTurn;

import java.util.ArrayList;
import java.util.List;

/**
 * 文本历史装载（旧链路与 agent 单轮共用同一口径）。
 *
 * <p>agent 本工单只沿用现有文本历史：最近 {@value #HISTORY_LIMIT} 条（不含刚落的当前用户消息），
 * question/info/ai 一律映射为 assistant。全量工具回放留给工单 04，这里不读 chat_tool_trace。
 */
public final class ChatHistory {

    /** 送入模型的历史条数上限（控制 token 与串话风险） */
    public static final int HISTORY_LIMIT = 8;

    private ChatHistory() {
    }

    public static List<RagTurn> load(ChatMessageMapper messageMapper, String sessionId) {
        List<ChatMessage> rows = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByAsc(ChatMessage::getCreatedAt)
                .orderByAsc(ChatMessage::getId));
        List<RagTurn> history = new ArrayList<>();
        int end = Math.max(0, rows.size() - 1);
        int from = Math.max(0, end - HISTORY_LIMIT);
        for (ChatMessage row : rows.subList(from, end)) {
            String role = row.getRole() == MessageRole.USER ? "user" : "assistant";
            history.add(new RagTurn(role, row.getContent()));
        }
        return history;
    }
}
