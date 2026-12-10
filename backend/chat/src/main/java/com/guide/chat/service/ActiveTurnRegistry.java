package com.guide.chat.service;

import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.common.util.CancelToken;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内活动导诊轮次注册表：管理正在运行中的会话 SSE 轮次及其 {@link CancelToken}。
 *
 * <p>职责：
 * <ul>
 *   <li>单会话互斥保护：同一 {@code sessionId} 同一时刻只允许一条活跃轮次运行；</li>
 *   <li>显式暂停信号路由：患者调用 {@code POST /api/chat/pause} 时校验归属并立即触发 {@link CancelToken#cancel()}。</li>
 * </ul>
 */
@Component
public class ActiveTurnRegistry {

    private final ConcurrentHashMap<String, ActiveTurn> activeBySession = new ConcurrentHashMap<>();

    /**
     * 登记一个正在执行中的轮次；若同一会话已有轮次在运行则抛出 {@link ErrorCode#CHAT_TURN_BUSY}。
     */
    public ActiveTurn register(String sessionId, String userId) {
        String turnId = UUID.randomUUID().toString();
        CancelToken cancelToken = new CancelToken();
        ActiveTurn created = new ActiveTurn(turnId, sessionId, userId, cancelToken);
        if (sessionId == null || sessionId.isBlank()) {
            return created;
        }
        activeBySession.compute(sessionId, (key, existing) -> {
            if (existing != null) {
                throw new BizException(ErrorCode.CHAT_TURN_BUSY);
            }
            return created;
        });
        return created;
    }

    /** 按轮次标识精确注销，防止迟到的 finally 误删后继新轮次的登记 */
    public void unregister(String sessionId, String turnId) {
        if (sessionId == null || sessionId.isBlank() || turnId == null) {
            return;
        }
        activeBySession.computeIfPresent(sessionId, (key, existing) ->
                turnId.equals(existing.turnId()) ? null : existing);
    }

    /**
     * 触发指定会话当前活跃轮次的暂停信号。
     *
     * @return {@code true} 表示成功命中本人活跃轮次并已发出取消信号；{@code false} 表示无活跃轮次或非本人会话
     */
    public boolean pause(String userId, String sessionId) {
        if (userId == null || userId.isBlank() || sessionId == null || sessionId.isBlank()) {
            return false;
        }
        ActiveTurn turn = activeBySession.get(sessionId);
        if (turn == null || !userId.equals(turn.userId())) {
            return false;
        }
        turn.cancelToken().cancel();
        return true;
    }

    /** 活跃轮次句柄 */
    public record ActiveTurn(String turnId, String sessionId, String userId, CancelToken cancelToken) {
    }
}
