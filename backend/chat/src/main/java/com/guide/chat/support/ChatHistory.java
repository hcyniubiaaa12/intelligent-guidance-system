package com.guide.chat.support;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.rag.dto.RagTurn;

import java.util.ArrayList;
import java.util.List;

/**
 * 文本历史装载（旧链路）。
 *
 * <p>最近 {@value #HISTORY_LIMIT} 条，不含刚落的当前用户消息，保留跟在其后的 notice。
 * question/info/ai/notice 一律映射为 assistant。这里不读 chat_tool_trace。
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
        // 观察词警告可能紧跟本轮患者发言。只排除最后一条 USER，保留独立提醒。
        int current = rows.size() - 1;
        while (current >= 0 && rows.get(current).getRole() == MessageRole.NOTICE) {
            current--;
        }
        int from = Math.max(0, rows.size() - 1 - HISTORY_LIMIT);
        for (int i = from; i < rows.size(); i++) {
            if (i == current) {
                continue;
            }
            ChatMessage row = rows.get(i);
            String role = row.getRole() == MessageRole.USER ? "user" : "assistant";
            history.add(new RagTurn(role, row.getContent()));
        }
        return history;
    }
}
