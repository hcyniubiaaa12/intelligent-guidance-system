package com.guide.memory.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 一次 P1 抽取的模型输出（只在 memory 模块内流转，不对外暴露）。
 *
 * <p>三类输出各走各的落点：偏好与稳定背景进 {@code user_memory}，
 * {@code profile_candidates}（过敏 / 用药 / 手术）进 {@code profile_candidate} 等患者确认——
 * **候选不写记忆**，见 spec §1「同一事实只存一处」。
 *
 * <p>这些 draft 是**未经校验**的原始结果：能不能落库由
 * {@code MemoryExtractValidator}（偏好/背景）与 {@code CandidateValidator}（候选）统一判定。
 *
 * <p><b>草稿不再带 {@code action} / {@code target}</b>（工单 02）：抽取只回答「抽到了什么」，
 * 判重结论由独立的 P2 调用产出，经 {@code MemoryDedupPlanner} 分派。两套协议不再绑在同一次输出里。
 */
public record MemoryExtractionResult(List<PreferenceDraft> preferences, List<BackgroundDraft> backgrounds,
                                     List<ProfileCandidateDraft> candidates) {

    public MemoryExtractionResult {
        preferences = preferences == null ? List.of() : List.copyOf(preferences);
        backgrounds = backgrounds == null ? List.of() : List.copyOf(backgrounds);
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
    }

    /** 兼容只关心偏好/背景的调用方（既有测试与工单边界） */
    public MemoryExtractionResult(List<PreferenceDraft> preferences, List<BackgroundDraft> backgrounds) {
        this(preferences, backgrounds, List.of());
    }

    public static MemoryExtractionResult empty() {
        return new MemoryExtractionResult(List.of(), List.of(), List.of());
    }

    public boolean isEmpty() {
        return preferences.isEmpty() && backgrounds.isEmpty() && candidates.isEmpty();
    }

    /**
     * 偏好草稿：key / value / 患者原话 / 置信度。
     *
     * <p>不含判重字段：这条是「没说过的」还是「旧清单里的某一条」由独立 P2 调用判断。
     */
    public record PreferenceDraft(String key, String value, String quote, BigDecimal confidence) {
    }

    /**
     * 稳定背景草稿。
     *
     * <p>**不含检索扩展文本**：抽取只负责「抽什么」，`retrieval_text` 由落库后的
     * {@code MemoryEnricher} 异步补写（在抽取同一次调用里让模型多写一个字段会挤占抽取质量，
     * 2026-11-17 金标集实测 F1 从 0.871 降到 0.824）。
     *
     * @param type    health / other（其余值按 health 处理）
     * @param validTo 可选结束日期（已结束的长期用药等）
     */
    public record BackgroundDraft(String key, String value, String type, String quote,
                                  BigDecimal confidence, LocalDate validTo) {
    }

    /**
     * 档案候选草稿：目标字段 / 值 / 发生月份（YYYY-MM，空 = 未填）/ 原话 / 置信度。
     *
     * <p>{@code field} 是模型给的小写字段名（allergy / medication / surgery），
     * 白名单校验在 {@code CandidateValidator}。
     *
     * <p><b>候选不参与判重</b>：它本来就要患者逐条确认，重复项当场可见可拒（spec「不动的地方」）。
     */
    public record ProfileCandidateDraft(String field, String value, String occurredOn,
                                        String quote, BigDecimal confidence) {
    }
}
