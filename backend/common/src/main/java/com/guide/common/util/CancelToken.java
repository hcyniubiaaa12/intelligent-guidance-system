package com.guide.common.util;

import com.guide.common.exception.TurnPausedException;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 跨模块轻量取消令牌（无业务状态，仅传递“已取消”信号与中断回调）。
 *
 * <p>由 {@code chat} 模块在轮次启动时创建，并沿着 {@code chat → llm → common} 的合法单向依赖
 * 透传至流式 HTTP 客户端，用于在患者点击暂停时毫秒级掐断阻塞中的流读取。
 */
@Slf4j
public class CancelToken {

    /** 不可变空令牌：永远处于未取消状态，注册与取消操作均为空操作 */
    public static final CancelToken NONE = new CancelToken(true);

    private static final Registration NOOP_REGISTRATION = () -> {};

    private final boolean immutable;
    private final Object lock = new Object();
    private final Map<Object, Runnable> callbacks = new LinkedHashMap<>();
    private volatile boolean cancelled;

    public CancelToken() {
        this(false);
    }

    private CancelToken(boolean immutable) {
        this.immutable = immutable;
    }

    /** 当前是否已被触发取消 */
    public boolean isCancelled() {
        return cancelled;
    }

    /** 若已触发取消则立即抛出 {@link TurnPausedException} */
    public void throwIfCancelled() {
        if (cancelled) {
            throw new TurnPausedException();
        }
    }

    /**
     * 幂等触发取消：置位标记并按注册顺序在锁外执行所有未注销的回调。
     * 单个回调抛错不会阻断其余回调执行。
     */
    public void cancel() {
        if (immutable) {
            return;
        }
        List<Runnable> toRun;
        synchronized (lock) {
            if (cancelled) {
                return;
            }
            cancelled = true;
            toRun = new ArrayList<>(callbacks.values());
            callbacks.clear();
        }
        for (Runnable callback : toRun) {
            safeRun(callback);
        }
    }

    /**
     * 注册取消回调。若调用时令牌已处于取消状态，会在锁外立即执行一次回调并返回空注销句柄；
     * 正常结束后调用 {@link Registration#close()} 注销回调，避免长轮次重复累计句柄。
     */
    public Registration onCancel(Runnable callback) {
        if (immutable || callback == null) {
            return NOOP_REGISTRATION;
        }
        Object key = new Object();
        boolean runNow = false;
        synchronized (lock) {
            if (cancelled) {
                runNow = true;
            } else {
                callbacks.put(key, callback);
            }
        }
        if (runNow) {
            safeRun(callback);
            return NOOP_REGISTRATION;
        }
        return () -> {
            synchronized (lock) {
                callbacks.remove(key);
            }
        };
    }

    private void safeRun(Runnable callback) {
        try {
            callback.run();
        } catch (RuntimeException e) {
            log.debug("取消回调执行异常（已忽略）：{}", e.getMessage());
        }
    }

    /** 回调注销句柄（不抛受检异常，便于在 finally / try-with-resources 中清理） */
    @FunctionalInterface
    public interface Registration extends AutoCloseable {
        @Override
        void close();
    }
}
