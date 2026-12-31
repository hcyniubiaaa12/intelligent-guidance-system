package com.guide.llm.client;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 仅对调用方圈定的同步工作收集用量。模型层不接收患者信息，也不依赖业务库。
 * 同一请求的模型调用与 HTTP 流的读取都在发起线程执行。线程池复用前必须恢复原作用域。
 */
public final class ChatUsageScope {
    private static final ThreadLocal<Consumer<Usage>> LISTENER = new ThreadLocal<>();

    private ChatUsageScope() {}

    public static <T> T observe(Consumer<Usage> listener, Supplier<T> work) {
        Consumer<Usage> previous = LISTENER.get();
        LISTENER.set(listener);
        try {
            return work.get();
        } finally {
            if (previous == null) LISTENER.remove();
            else LISTENER.set(previous);
        }
    }

    /** 一次响应只上报一次，null 表示未收到模型用量。 */
    static void report(Usage usage) {
        Consumer<Usage> listener = LISTENER.get();
        if (listener != null) listener.accept(usage);
    }
}
