package com.guide.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.chat.dto.SseEvents;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatSessionMapper;
import com.guide.chat.support.ChatText;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;

/**
 * 单轮的「落库 + SSE 输出」小件：被轮次编排（{@link ChatService}）与旧链路入口
 * （{@link LegacyGuidePipeline}）共用，保证两条入口写消息、发事件的字节与顺序完全一致。
 *
 * <p>只做机械动作：消息 insert、事件序列化并写入 emitter、追问轮次自增。
 * 判定（敏感词、规则门槛、verdict 分流）各自留在上层。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GuideTurnSupport {

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final ObjectMapper objectMapper;

    /**
     * 消息落库（空内容按空串写，与既有行为一致）。
     *
     * @return 已回填 id 的消息行——agent 工具轨迹用它的 id 挂到轮次（{@code chat_tool_trace.message_id}）
     */
    @Transactional
    public ChatMessage saveMessage(String sessionId, MessageRole role, String content) {
        // 挂号后仍有合法的代挂终答。只对新发言做进行中校验。
        if (role == MessageRole.USER) {
            requireOngoingRound(sessionId);
        }
        ChatMessage message = new ChatMessage();
        message.setSessionId(sessionId);
        message.setRole(role);
        message.setContent(content == null ? "" : content);
        messageMapper.insert(message);
        return message;
    }

    /** 追问与预算同事务。无效输入也要确认会话仍在进行，但不消耗预算。 */
    @Transactional
    public void saveQuestion(ChatSession session, String question, boolean consumesRound, int askMaxRounds) {
        int round = requireOngoingRound(session.getId());
        if (consumesRound) {
            // 多实例可能同时生成追问。锁内沿用首张卡前的预算，不能用旧轮次越过上限。
            if (!Integer.valueOf(1).equals(session.getHasResult()) && round >= askMaxRounds) {
                throw new BizException(ErrorCode.CHAT_TURN_BUSY);
            }
            sessionMapper.incrementAskRound(session.getId());
            round++;
        }
        saveMessage(session.getId(), MessageRole.QUESTION, question);
        session.setAskRound(round);
    }

    private int requireOngoingRound(String sessionId) {
        Integer round = sessionMapper.lockOngoingRound(sessionId);
        if (round == null) {
            throw new BizException(ErrorCode.SESSION_CLOSED);
        }
        return round;
    }

    /** 事务提交后再发事件，避免客户端慢读占用会话行锁。 */
    public void emitQuestion(SseEmitter emitter, ChatSession session, String question) {
        log.info("追问发出：当前轮次 {}｜内容：{}", session.getAskRound(), ChatText.abbreviate(question, 120));
        send(emitter, SseEvents.QUESTION, new SseEvents.QuestionEvent(session.getId(), question, session.getAskRound()));
        send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(session.getId(), false));
    }

    /** 流式增量文本（逐字渲染同一气泡） */
    public void emitText(SseEmitter emitter, String sessionId, String text) {
        send(emitter, SseEvents.DELTA, new SseEvents.DeltaEvent(sessionId, text));
    }

    /** 事件序列化并写入 emitter；客户端断开发 {@link BizException}，终止本轮流 */
    public void send(SseEmitter emitter, String event, Object payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            log.debug("SSE 事件：{}｜{} 字", event, json.length());
            emitter.send(SseEmitter.event()
                    .name(event)
                    .data(json, MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            // 客户端断开：终止本轮流，不再继续生成与落库。
            // 用专用错误码（而不是 INTERNAL_ERROR）：agent 循环靠它区分「真断开」与
            // 「模型请求体序列化失败」（后者也抛 INTERNAL_ERROR，但应走重试/降级矩阵）。
            throw new BizException(ErrorCode.SSE_DISCONNECT, "连接已断开");
        } catch (IllegalStateException e) {
            log.debug("SSE 已完成，跳过事件 {}：{}", event, e.getMessage());
        }
    }
}
