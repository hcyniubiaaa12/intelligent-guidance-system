package com.guide.memory.service;

import com.guide.memory.dto.MemoryExtractionResult.BackgroundDraft;
import com.guide.memory.dto.MemoryExtractionResult.PreferenceDraft;
import com.guide.memory.entity.Memory;
import com.guide.memory.enums.MemoryDedupAction;
import com.guide.memory.enums.MemoryStatus;
import com.guide.memory.enums.MemoryType;
import com.guide.memory.service.MemoryExtractor.DedupDecision;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 判重分派的**纯函数**：把「P2 回的 item / action / target」翻译成「改哪一行、插哪几条、跳过哪几条」。
 *
 * <p><b>两个序号，不是 id</b>：
 * <ul>
 *   <li>{@code item} 指**待判总清单**（偏好在前、背景在后，从 1 起）——本批草稿是其中的一组，
 *       所以需要调用方传 {@code itemOffset}（偏好组 = 0，背景组 = 偏好条数）；</li>
 *   <li>{@code target} 指**同一份生效旧记忆清单**（偏好与背景混排，从 1 起）。</li>
 * </ul>
 *
 * <p><b>四道复核，任何一道不成立都跳过（不新增、不补默认值）</b>：
 * <ol>
 *   <li>{@code target} 在旧清单范围内；</li>
 *   <li>指到的那一行还生效（{@link MemoryStatus#ACTIVE}）；</li>
 *   <li>指到的那一行与本条草稿**同类**——偏好说的是「怎么回答我」，背景说的是「我是谁」，
 *       跨组 update 一定是模型看错了行；</li>
 *   <li>同一行在本批里只被改一次：第二条指向同一行的结论跳过。</li>
 * </ol>
 *
 * <p><b>为什么失败跳过而不是降级为新增</b>：判重是「这条旧记忆该怎么处理」的结论；
 * 结论不可用时写一条新记忆等于把可能重复/冲突的内容塞给患者，而他又无从发现
 * （spec「失败与冲突一律不写」）。
 */
@Slf4j
public final class MemoryDedupPlanner {

    private MemoryDedupPlanner() {
    }

    /**
     * 分派一组草稿（偏好组或背景组）。
     *
     * @param drafts    本轮抽到、已通过校验的草稿（同一组）
     * @param itemOffset 本组第一条草稿在**待判总清单**里的起始下标（偏好组 0、背景组 = 偏好条数）
     * @param decisions P2 结论（item 按总清单编号；同一 item 只认第一条）
     * @param remembered **送进 P2 提示词的那份生效旧记忆清单**（同一个顺序）；为空 ⇒ 没有可判重的行
     */
    public static <T> Plan<T> plan(List<T> drafts, int itemOffset, List<DedupDecision> decisions,
                                   List<Memory> remembered) {
        if (drafts == null || drafts.isEmpty()) {
            return new Plan<>(List.of(), List.of());
        }
        List<Memory> rows = remembered == null ? List.of() : remembered;

        Map<Integer, DedupDecision> byItem = new HashMap<>();
        if (decisions != null) {
            for (DedupDecision decision : decisions) {
                if (decision != null) {
                    byItem.putIfAbsent(decision.item(), decision);
                }
            }
        }

        List<Update<T>> updates = new ArrayList<>();
        List<T> news = new ArrayList<>();
        Set<String> updatedIds = new HashSet<>();

        for (int i = 0; i < drafts.size(); i++) {
            T draft = drafts.get(i);
            int item = itemOffset + i + 1;
            DedupDecision decision = byItem.get(item);
            // 没有该条的结论 = 模型漏回或单条结论非法：跳过，不默认 new
            if (decision == null) {
                log.warn("item={} draft={}：P2 未给出该条结论，已跳过", item, draftText(draft));
                continue;
            }
            if (decision.action() == MemoryDedupAction.SKIP) {
                // 旧值已经更好或等价：零写入、零审计（不能当新增，也不能刷新观察时间）
                continue;
            }
            if (decision.action() == MemoryDedupAction.NEW) {
                news.add(draft);
                continue;
            }
            Memory target = resolve(decision.target(), rows);
            if (target == null
                    || target.getStatus() != MemoryStatus.ACTIVE
                    || !sameKind(target.getType(), draft)
                    || !updatedIds.add(target.getId())) {
                log.warn("判重结论不可用，已跳过本条（target={}）：不覆盖、不复活、不新增｜draft={}",
                        decision.target(), draftValue(draft));
                continue;
            }
            updates.add(new Update<>(target, draft));
        }
        return new Plan<>(updates, news);
    }

    private static Memory resolve(Integer target, List<Memory> rows) {
        if (target == null || target < 1 || target > rows.size()) {
            return null;
        }
        Memory row = rows.get(target - 1);
        // 没有 id 的行无法定位（真实数据不可能出现，mock/异常路径兜底）
        return row == null || row.getId() == null ? null : row;
    }

    /** 偏好只改偏好行、背景只改背景行：跨组合并会把「怎么回答我」和「我是谁」搅在一起 */
    private static boolean sameKind(MemoryType type, Object draft) {
        if (draft instanceof PreferenceDraft) {
            return type == MemoryType.PREFERENCE;
        }
        if (draft instanceof BackgroundDraft) {
            return type == MemoryType.BACKGROUND_HEALTH || type == MemoryType.BACKGROUND_OTHER;
        }
        return false;
    }

    private static String draftValue(Object draft) {
        if (draft instanceof PreferenceDraft preference) {
            return preference.value();
        }
        if (draft instanceof BackgroundDraft background) {
            return background.value();
        }
        return "";
    }

    /** WARN 用的草稿定位：带 key 与 value，排查时不必回头对 P1 输出 */
    private static String draftText(Object draft) {
        if (draft instanceof PreferenceDraft preference) {
            return preference.key() + "=" + preference.value();
        }
        if (draft instanceof BackgroundDraft background) {
            return background.key() + "=" + background.value();
        }
        return String.valueOf(draft);
    }

    /**
     * 一次分派的结果：{@code updates} 要原地改的行（按草稿顺序），{@code news} 要插入的草稿。
     *
     * <p>两个列表互斥；两者都没有覆盖到的草稿就是本批的 skip（零写入、零审计）。
     */
    public record Plan<T>(List<Update<T>> updates, List<T> news) {
    }

    /** 一条原地更新：改哪一行（旧快照） + 用哪条草稿的新值 */
    public record Update<T>(Memory row, T draft) {
    }
}
