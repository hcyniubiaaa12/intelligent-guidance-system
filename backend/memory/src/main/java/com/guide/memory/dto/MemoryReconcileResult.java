package com.guide.memory.dto;

import com.guide.memory.enums.CandidateField;
import com.guide.memory.enums.CandidateRelation;
import com.guide.memory.enums.MemoryType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 单次状态对账（{@code memory-reconcile}）的模型输出与校验后变更单（仅在 memory 模块内流转）。
 *
 * <p>一次模型调用同时产出记忆侧 {@code memory_ops}（{@code add} / {@code update} / {@code expire}）
 * 与健康档案候选侧 {@code profile_ops}（{@code add} / {@code remove}），经五道代码级硬防线校验后统一落库。
 */
public record MemoryReconcileResult(
        List<MemoryAdd> memoryAdds,
        List<MemoryUpdate> memoryUpdates,
        List<MemoryExpire> memoryExpires,
        List<ProfileAdd> profileAdds,
        List<ProfileRemove> profileRemoves) {

    public MemoryReconcileResult {
        memoryAdds = memoryAdds == null ? List.of() : List.copyOf(memoryAdds);
        memoryUpdates = memoryUpdates == null ? List.of() : List.copyOf(memoryUpdates);
        memoryExpires = memoryExpires == null ? List.of() : List.copyOf(memoryExpires);
        profileAdds = profileAdds == null ? List.of() : List.copyOf(profileAdds);
        profileRemoves = profileRemoves == null ? List.of() : List.copyOf(profileRemoves);
    }

    public static MemoryReconcileResult empty() {
        return new MemoryReconcileResult(List.of(), List.of(), List.of(), List.of(), List.of());
    }

    public boolean isEmpty() {
        return memoryAdds.isEmpty()
                && memoryUpdates.isEmpty()
                && memoryExpires.isEmpty()
                && profileAdds.isEmpty()
                && profileRemoves.isEmpty();
    }

    /** 记忆新增：偏好 / 健康背景 / 生活背景 */
    public record MemoryAdd(MemoryType type, String key, String value, String quote,
                            BigDecimal confidence, LocalDate validTo) {
    }

    /** 记忆原地更新：target 指向 1..M 生效旧记忆（同组校验已在解析层完成） */
    public record MemoryUpdate(int target, String key, String value, String quote,
                               BigDecimal confidence) {
    }

    /** 记忆主动收回：target 指向 1..M 生效旧记忆 */
    public record MemoryExpire(int target, String quote, BigDecimal confidence) {
    }

    /** 档案候选新增/补充/矛盾：全部进待确认 */
    public record ProfileAdd(CandidateField field, String value, CandidateRelation relation,
                             String occurredOn, String reason, String quote,
                             BigDecimal confidence) {
    }

    /** 档案候选建议移除：target 指向 1..K 档案快照，field 与 value 已由服务端锁死档案原值 */
    public record ProfileRemove(int target, CandidateField field, String value, String reason,
                                String quote, BigDecimal confidence) {
    }
}
