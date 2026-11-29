package com.guide.memory.support;

import com.guide.memory.dto.MemoryExtractionResult.BackgroundDraft;
import com.guide.memory.dto.MemoryExtractionResult.PreferenceDraft;
import com.guide.memory.entity.Memory;
import com.guide.memory.enums.MemoryType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * 字面预去重（生产编排与金标集评估共用的**纯函数**）：P1 之后、P2 之前，按字面键把
 * 「与生效旧记忆全等」与「同一批里重复」的草稿只留第一条。
 *
 * <p><b>它和 P2 的语义判重是两层防线</b>：这里只挡「同一句话被说两遍」的字面重复
 * （模型同次输出重复、旧记忆为空时 P2 根本不会被调用），P2 才判断「说过 / 改口 / 已覆盖」。
 * 去重后的列表就是后续 item 编号与落库的唯一依据，所以这里的行为在生产和评估里必须完全一致——
 * 两边各写一份就是序号错位的来源。
 *
 * <p><b>键归一（逐字对齐原生产实现）</b>：
 * <ul>
 *   <li>偏好：{@code key + '\u0000' + value}，不看 type（偏好只有一种）；</li>
 *   <li>背景：{@code type.code + '\u0000' + key + '\u0000' + value}——{@code health} 与 {@code other}
 *       是两种分类，只有三项都相同才算字面重复。</li>
 * </ul>
 * 用 NUL 分隔是为了避免「ab + c」与「a + bc」拼成同一个键。
 *
 * <p><b>偏好与背景互不影响</b>：预置键只取同类旧记忆，两条方法各管一组。
 */
public final class MemoryDraftDeduper {

    private MemoryDraftDeduper() {
    }

    /**
     * 偏好字面去重：旧记忆只取 {@link MemoryType#PREFERENCE}。
     *
     * @param remembered 生效旧记忆快照（可以为 null）
     * @param drafts     P1 抽到的偏好草稿（可以为 null）
     * @return 保留与丢弃两份列表，均按输入顺序
     */
    public static Outcome<PreferenceDraft> dedupePreferences(List<Memory> remembered,
                                                             List<PreferenceDraft> drafts) {
        Set<String> seen = new HashSet<>();
        if (remembered != null) {
            for (Memory row : remembered) {
                if (row.getType() == MemoryType.PREFERENCE) {
                    seen.add(preferenceKey(row.getMkey(), row.getMvalue()));
                }
            }
        }
        return partition(drafts, seen, draft -> preferenceKey(draft.key(), draft.value()));
    }

    /**
     * 背景字面去重：旧记忆取两类背景（{@code background_health} / {@code background_other}）。
     *
     * @param remembered 生效旧记忆快照（可以为 null）
     * @param drafts     P1 抽到的背景草稿（可以为 null）
     * @return 保留与丢弃两份列表，均按输入顺序
     */
    public static Outcome<BackgroundDraft> dedupeBackgrounds(List<Memory> remembered,
                                                             List<BackgroundDraft> drafts) {
        Set<String> seen = new HashSet<>();
        if (remembered != null) {
            for (Memory row : remembered) {
                if (row.getType() == MemoryType.BACKGROUND_HEALTH
                        || row.getType() == MemoryType.BACKGROUND_OTHER) {
                    seen.add(backgroundKey(row.getType(), row.getMkey(), row.getMvalue()));
                }
            }
        }
        return partition(drafts, seen, draft -> backgroundKey(backgroundType(draft),
                draft.key(), draft.value()));
    }

    /** 偏好的字面键：NUL 分隔，避免「ab + c」与「a + bc」拼成同一个键 */
    static String preferenceKey(String key, String value) {
        return key + '\u0000' + value;
    }

    /** 背景的字面键还要带 type（health / other 是不同分类） */
    static String backgroundKey(MemoryType type, String key, String value) {
        return type.getCode() + '\u0000' + preferenceKey(key, value);
    }

    /** 草稿的 type 归一：只有 {@code other} 落 background_other，其余按 background_health（与解析层同口径） */
    static MemoryType backgroundType(BackgroundDraft draft) {
        return "other".equalsIgnoreCase(draft.type())
                ? MemoryType.BACKGROUND_OTHER : MemoryType.BACKGROUND_HEALTH;
    }

    private static <T> Outcome<T> partition(List<T> drafts, Set<String> seen,
                                            Function<T, String> keyOf) {
        List<T> kept = new ArrayList<>();
        List<T> dropped = new ArrayList<>();
        if (drafts == null) {
            return new Outcome<>(kept, dropped);
        }
        for (T draft : drafts) {
            if (seen.add(keyOf.apply(draft))) {
                kept.add(draft);
            } else {
                dropped.add(draft);
            }
        }
        return new Outcome<>(kept, dropped);
    }

    /**
     * 一次字面去重的结果：{@code kept} 进入后续 item 编号与落库，{@code dropped} 是字面重复
     * （可观察结果为零写入，评估里等价于一条 skip）。
     */
    public record Outcome<T>(List<T> kept, List<T> dropped) {
    }
}
