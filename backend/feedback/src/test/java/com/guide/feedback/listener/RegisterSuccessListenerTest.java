package com.guide.feedback.listener;

import com.guide.chat.event.RegisterSuccessEvent;
import com.guide.feedback.enums.TrackStage;
import com.guide.feedback.service.TrackService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 挂号成功埋点监听器单测：验证旁路落库调用、异常吞并（不回滚挂号）与 AFTER_COMMIT 契约。
 */
class RegisterSuccessListenerTest {

    @Test
    @DisplayName("收到挂号成功事件：委托 TrackService 记录 REGISTER_SUCCESS 埋点")
    void delegatesToTrackService() {
        TrackService trackService = mock(TrackService.class);
        RegisterSuccessListener listener = new RegisterSuccessListener(trackService);

        listener.onRegisterSuccess(new RegisterSuccessEvent("r1", "u1", "d-cardio"));

        verify(trackService).track(TrackStage.REGISTER_SUCCESS, "r1", "u1", "d-cardio");
    }

    @Test
    @DisplayName("埋点落库抛异常：只记 WARN 不向外抛（旁路不阻塞、不回滚挂号事实）")
    void swallowsTrackingFailures() {
        TrackService trackService = mock(TrackService.class);
        doThrow(new RuntimeException("db timeout"))
                .when(trackService).track(TrackStage.REGISTER_SUCCESS, "r1", "u1", "d-cardio");
        RegisterSuccessListener listener = new RegisterSuccessListener(trackService);

        assertThatCode(() -> listener.onRegisterSuccess(new RegisterSuccessEvent("r1", "u1", "d-cardio")))
                .doesNotThrowAnyException();
        verify(trackService).track(TrackStage.REGISTER_SUCCESS, "r1", "u1", "d-cardio");
    }

    @Test
    @DisplayName("事件监听阶段固定为 AFTER_COMMIT 且开启 fallbackExecution（无事务环境也可执行）")
    void listensAfterCommitWithFallback() throws NoSuchMethodException {
        Method method = RegisterSuccessListener.class.getMethod("onRegisterSuccess", RegisterSuccessEvent.class);
        TransactionalEventListener annotation = method.getAnnotation(TransactionalEventListener.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
        assertThat(annotation.fallbackExecution()).isTrue();
    }
}
