package com.guide.common.exception;

/**
 * 当前轮次已被患者主动暂停中断（非网络或模型故障）。
 *
 * <p>刻意不继承 {@link BizException}，确保与 {@code LLM_CALL_FAILED}、{@code SSE_DISCONNECT}
 * 严格隔离，避免在循环或适配层被误当作异常故障触发重试或降级旧链路。
 */
public class TurnPausedException extends RuntimeException {

    public TurnPausedException() {
        super("当前导诊已暂停");
    }

    public TurnPausedException(String message) {
        super(message);
    }

    public TurnPausedException(String message, Throwable cause) {
        super(message, cause);
    }
}
