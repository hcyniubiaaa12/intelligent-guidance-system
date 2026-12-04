package com.guide.feedback.listener;

import com.guide.chat.event.RegisterSuccessEvent;
import com.guide.feedback.enums.TrackStage;
import com.guide.feedback.service.TrackService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 挂号成功埋点监听（链路 C 配套）：监听 {@code chat} 在挂号事务提交后发布的
 * {@link RegisterSuccessEvent}，旁路补记 {@code track_event(stage=register_success)}。
 *
 * <p>为什么走事务提交后事件监听：手动挂号与对话内代挂共用同一条埋点旁路，且严守
 * {@code chat} 不反向依赖 {@code feedback} 的单向模块依赖；埋点落库失败只记 WARN，
 * 绝不回滚已提交的挂号事实。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RegisterSuccessListener {

    private final TrackService trackService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRegisterSuccess(RegisterSuccessEvent event) {
        if (event == null) {
            return;
        }
        try {
            trackService.track(TrackStage.REGISTER_SUCCESS, event.recordId(), event.userId(), event.deptId());
        } catch (Exception e) {
            log.warn("register_success 埋点落库失败（旁路，不影响挂号）：recordId={} error={}",
                    event.recordId(), e.getMessage());
        }
    }
}
