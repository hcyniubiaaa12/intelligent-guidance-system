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
    public ChatMessage saveMessage(String sessionId, MessageRole role, String content) {
        ChatMessage message = new ChatMessage();
        message.setSessionId(sessionId);
        message.setRole(role);
        message.setContent(content == null ? "" : content);
        messageMapper.insert(message);
        return message;
    }

    /**
     * 追问分支：轮次 +1 + question/done 事件（消息落库由调用方负责）。
     * 注意追问文本在 ASK 轮已随 delta 流过——question 事件是「这条气泡属追问」的权威标记，
     * 前端据此把流式气泡定性为追问，而不是再渲染一遍。
     */
    public void ask(SseEmitter emitter, ChatSession session, String question) {
        int nextRound = (session.getAskRound() == null ? 0 : session.getAskRound()) + 1;
        log.info("追问发出：轮次 {} → {}｜内容：{}", session.getAskRound(), nextRound,
                ChatText.abbreviate(question, 120));
        session.setAskRound(nextRound);
        sessionMapper.updateById(session);
        send(emitter, SseEvents.QUESTION, new SseEvents.QuestionEvent(session.getId(), question, nextRound));
        send(emitter, SseEvents.DONE, new SseEvents.DoneEvent(session.getId(), false));
    }

    /**
     * 不计入追问预算的追问（规则门槛的**无效输入**专用）：只发事件、只落库，**不动 ask_round**。
     *
     * <p>存在的理由：让通用话术吃光预算，末轮就会触发 forceConclusion，而对"患者从未描述过症状"
     * 的会话强制出结论只能是编造。不计预算 ⇒ 预算永远推不动 ⇒ 永远走不到那一步。
     */
    public void askWithoutBudget(SseEmitter emitter, ChatSession session, String question, int askRound) {
        log.info("追问发出（不计预算）：轮次保持 {}｜内容：{}", askRound, ChatText.abbreviate(question, 120));
        send(emitter, SseEvents.QUESTION, new SseEvents.QuestionEvent(session.getId(), question, askRound));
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
