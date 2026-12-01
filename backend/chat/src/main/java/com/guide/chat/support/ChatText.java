package com.guide.chat.support;

/**
 * 链路 A 的日志摘要口径：折叠空白后按字数截断，超出加省略号。
 *
 * <p>轮次编排（{@link com.guide.chat.service.ChatService}）、终态事件（{@code GuideTurnSupport}）
 * 与旧链路入口（{@code LegacyGuidePipeline}）都要给日志截断同一段患者输入 / 模型输出。
 * 三处必须同口径——日志里同一段文本长得不一样，排查时会对错行。
 *
 * <p>注意与 {@link com.guide.common.util.TextUtil#abbreviate} 的区别：那个用 {@code "..."}
 * 且不折叠空白，面向患者可见/证据快照；这里用 {@code "…"} 并折叠换行，面向日志单行展示。
 */
public final class ChatText {

    private ChatText() {
    }

    /** 折叠空白为单空格；超长截断并加省略号；{@code null} 当空串 */
    public static String abbreviate(String text, int max) {
        if (text == null) {
            return "";
        }
        String flat = text.replaceAll("\s+", " ");
        return flat.length() > max ? flat.substring(0, max) + "…" : flat;
    }
}
