package com.guide.memory.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.auth.dto.HealthProfileDTO;
import com.guide.auth.enums.HealthTagType;
import com.guide.auth.service.HealthProfileService;
import com.guide.auth.service.SysConfigService;
import com.guide.auth.support.MedicationEntry;
import com.guide.auth.support.SurgeryEntry;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.memory.dto.MemoryDTO;
import com.guide.memory.dto.MemoryReconcileResult.ProfileAdd;
import com.guide.memory.dto.MemoryReconcileResult.ProfileRemove;
import com.guide.memory.entity.ProfileCandidate;
import com.guide.memory.enums.CandidateField;
import com.guide.memory.enums.CandidateOp;
import com.guide.memory.enums.CandidateRelation;
import com.guide.memory.enums.CandidateStatus;
import com.guide.memory.enums.MemoryActor;
import com.guide.memory.enums.MemoryOp;
import com.guide.memory.mapper.ProfileCandidateMapper;
import com.guide.memory.support.CandidateConflict;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 档案候选的确认流：建快照 → 落候选（add / remove）→ 患者接受/拒绝 → 写回/移除档案 → 过期清理。
 *
 * <p><b>它不属于记忆</b>：候选成功落库也不会进 {@code user_memory}、不产生向量、不进 prompt、
 * 不产生预警。它是「二手信息」，只有患者接受后才由
 * {@link HealthProfileService#appendProfileFact} 或 {@link HealthProfileService#removeProfileFact}
 * 改写正式档案——这是链路唯一的安全阀。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProfileCandidateService {

    /** 与 user_memory 值列宽、候选值输入框上限一致 */
    static final int VALUE_MAX_CHARS = 60;

    /** 自由文本拆段进入可编号移除清单的最大长度；超长复杂长句仅作只读备注 */
    static final int MAX_SHORT_OTHER_LENGTH = 20;

    private final ProfileCandidateMapper candidateMapper;
    private final HealthProfileService healthProfileService;
    private final MemoryLogService memoryLogService;
    private final SysConfigService sysConfigService;

    // ---------------- 档案编号快照 ----------------

    /**
     * 构建当前健康档案编号快照，供单次状态对账提示词与 {@code remove} 目标回填使用。
     *
     * <p>收集顺序固定：过敏标签 → 过敏自由文本 → 用药条目 → 用药自由文本 → 手术条目 → 手术自由文本；
     * 自由文本按顿号/逗号/分号拆段，单段 ≤ 20 字进入可编号移除清单（按 {@code (field, value)} 去重），
     * 超过 20 字的复杂长句仅进不可编号的只读备注。
     */
    public ProfileSnapshot buildProfileSnapshot(String userId) {
        HealthProfileDTO.ProfileVO profile = healthProfileService.getProfile(userId);
        if (profile == null) {
            return ProfileSnapshot.empty();
        }
        List<ProfileFactItem> items = new ArrayList<>();
        List<String> readonlyNotes = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();

        if (profile.getAllergyTags() != null) {
            for (String tag : profile.getAllergyTags()) {
                addFactItem(items, seenKeys, CandidateField.ALLERGY, tag, "[过敏] ");
            }
        }
        collectOtherText(items, readonlyNotes, seenKeys, CandidateField.ALLERGY, "[过敏] ",
                profile.getAllergyOther());

        if (profile.getMedicationEntries() != null) {
            for (MedicationEntry entry : profile.getMedicationEntries()) {
                if (entry == null || entry.value() == null || entry.value().isBlank()) {
                    continue;
                }
                String value = entry.value().trim();
                addFactItem(items, seenKeys, CandidateField.MEDICATION, value,
                        "[用药] " + formatMedicationEntry(entry), true);
            }
        }
        collectOtherText(items, readonlyNotes, seenKeys, CandidateField.MEDICATION, "[用药] ",
                profile.getMedicationOther());

        if (profile.getSurgeryEntries() != null) {
            for (SurgeryEntry entry : profile.getSurgeryEntries()) {
                if (entry == null || entry.value() == null || entry.value().isBlank()) {
                    continue;
                }
                String value = entry.value().trim();
                addFactItem(items, seenKeys, CandidateField.SURGERY, value,
                        "[手术] " + formatSurgeryEntry(entry), true);
            }
        }
        collectOtherText(items, readonlyNotes, seenKeys, CandidateField.SURGERY, "[手术] ",
                profile.getSurgeryOther());

        return new ProfileSnapshot(List.copyOf(items), List.copyOf(readonlyNotes));
    }

    private void addFactItem(List<ProfileFactItem> items, Set<String> seenKeys,
                             CandidateField field, String rawValue, String prefix) {
        if (rawValue == null || rawValue.isBlank()) {
            return;
        }
        String value = rawValue.trim();
        addFactItem(items, seenKeys, field, value, prefix + value, true);
    }

    private void addFactItem(List<ProfileFactItem> items, Set<String> seenKeys,
                             CandidateField field, String value, String displayText, boolean dedupe) {
        if (dedupe && !seenKeys.add(field.getCode() + '\u0000' + value)) {
            return;
        }
        items.add(new ProfileFactItem(field, value, displayText));
    }

    private void collectOtherText(List<ProfileFactItem> items, List<String> readonlyNotes,
                                  Set<String> seenKeys, CandidateField field,
                                  String prefix, String other) {
        if (other == null || other.isBlank()) {
            return;
        }
        for (String raw : other.split("[、,，;；]")) {
            String part = raw == null ? "" : raw.trim();
            if (part.isEmpty()) {
                continue;
            }
            if (part.length() <= MAX_SHORT_OTHER_LENGTH) {
                addFactItem(items, seenKeys, field, part, prefix + part, true);
            } else {
                readonlyNotes.add(prefix + part);
            }
        }
    }

    // ---------------- 落候选 ----------------

    /**
     * 将单次状态对账产出的档案提案（{@code add} 与 {@code remove}）写入「待确认」。
     *
     * <p>失败只记 WARN：抽取与对账是旁路，绝不阻塞主流程。
     */
    public void saveReconciledCandidates(String userId, List<ProfileAdd> adds, List<ProfileRemove> removes) {
        boolean hasAdds = adds != null && !adds.isEmpty();
        boolean hasRemoves = removes != null && !removes.isEmpty();
        if (!hasAdds && !hasRemoves) {
            return;
        }
        try {
            HealthProfileDTO.ProfileVO profile = healthProfileService.getProfile(userId);
            if (hasAdds) {
                for (ProfileAdd add : adds) {
                    saveAdd(userId, profile, add);
                }
            }
            if (hasRemoves) {
                for (ProfileRemove remove : removes) {
                    saveRemove(userId, profile, remove);
                }
            }
        } catch (RuntimeException e) {
            log.warn("档案候选落库失败（丢弃本批）：userId={}｜原因={}", userId, e.getMessage());
        }
    }

    private void saveAdd(String userId, HealthProfileDTO.ProfileVO profile, ProfileAdd add) {
        if (add == null || add.field() == null || add.value() == null || add.value().isBlank()) {
            return;
        }
        CandidateField field = add.field();
        String value = add.value().trim();
        if (isFullyCoveredByProfile(profile, field, value, add.occurredOn())) {
            log.debug("新增候选已被档案完整覆盖，跳过：userId={} field={} value={}",
                    userId, field.getCode(), value);
            return;
        }
        List<ProfileCandidate> prior = priorProposals(userId, field, value, CandidateOp.ADD);
        if (hasPendingOrRejected(prior)) {
            return;
        }
        if (CandidateConflict.detect(field, value, otherText(profile, field))) {
            log.warn("档案候选与档案否定表述冲突，仍进待确认并标记：userId={} field={} value={}",
                    userId, field.getCode(), value);
        }
        CandidateRelation relation = add.relation() == null ? CandidateRelation.NEW : add.relation();
        insert(userId, field, CandidateOp.ADD, value, add.occurredOn(),
                add.quote(), add.confidence(), relation, sanitizeNote(add.reason()));
    }

    private void saveRemove(String userId, HealthProfileDTO.ProfileVO profile, ProfileRemove remove) {
        if (remove == null || remove.field() == null || remove.value() == null || remove.value().isBlank()) {
            return;
        }
        CandidateField field = remove.field();
        String value = remove.value().trim();
        if (!existsInProfile(profile, field, value)) {
            log.debug("建议移除的目标已不在最新档案中，跳过：userId={} field={} value={}",
                    userId, field.getCode(), value);
            return;
        }
        List<ProfileCandidate> prior = priorProposals(userId, field, value, CandidateOp.REMOVE);
        if (hasPendingOrRejected(prior)) {
            return;
        }
        insert(userId, field, CandidateOp.REMOVE, value, null,
                remove.quote(), remove.confidence(), CandidateRelation.CONFLICT, sanitizeNote(remove.reason()));
    }

    private boolean hasPendingOrRejected(List<ProfileCandidate> prior) {
        return prior.stream().anyMatch(row ->
                row.getStatus() == CandidateStatus.REJECTED || row.getStatus() == CandidateStatus.PENDING);
    }

    private void insert(String userId, CandidateField field, CandidateOp op, String value,
                        String occurredOn, String quote, BigDecimal confidence,
                        CandidateRelation relation, String compareNote) {
        ProfileCandidate row = new ProfileCandidate();
        row.setUserId(userId);
        row.setField(field);
        row.setOp(op);
        row.setValue(value);
        row.setOccurredOn(occurredOn);
        row.setSourceQuote(quote);
        row.setConfidence(confidence);
        row.setStatus(CandidateStatus.PENDING);
        row.setRelation(relation == null ? CandidateRelation.NEW : relation);
        row.setCompareNote(compareNote);
        candidateMapper.insert(row);
    }

    private String sanitizeNote(String note) {
        if (note == null) {
            return null;
        }
        String flat = note.replaceAll("\\s+", " ").trim();
        if (flat.isEmpty()) {
            return null;
        }
        return flat.length() > MemoryExtractor.MAX_COMPARE_NOTE_LENGTH
                ? flat.substring(0, MemoryExtractor.MAX_COMPARE_NOTE_LENGTH) : flat;
    }

    /**
     * 判断一条事实目前是否仍存在于最新健康档案中（标签 / 结构化条目 / 自由文本分词精确匹配）。
     */
    boolean existsInProfile(HealthProfileDTO.ProfileVO profile, CandidateField field, String value) {
        if (profile == null || field == null || value == null || value.isBlank()) {
            return false;
        }
        String fact = value.trim();
        return switch (field) {
            case ALLERGY -> containsValue(profile.getAllergyTags(), fact)
                    || textContains(profile.getAllergyOther(), fact);
            case MEDICATION -> hasMedicationValue(profile.getMedicationEntries(), fact)
                    || textContains(profile.getMedicationOther(), fact);
            case SURGERY -> hasSurgeryValue(profile.getSurgeryEntries(), fact)
                    || textContains(profile.getSurgeryOther(), fact);
        };
    }

    private boolean hasMedicationValue(List<MedicationEntry> entries, String fact) {
        if (entries == null) {
            return false;
        }
        for (MedicationEntry entry : entries) {
            if (entry != null && fact.equals(entry.value())) {
                return true;
            }
        }
        return false;
    }

    private boolean hasSurgeryValue(List<SurgeryEntry> entries, String fact) {
        if (entries == null) {
            return false;
        }
        for (SurgeryEntry entry : entries) {
            if (entry != null && fact.equals(entry.value())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断一条候选是否已被当前档案**完整覆盖**（无停药冲突、无缺月份补全价值、无月份差异）。
     */
    boolean isFullyCoveredByProfile(HealthProfileDTO.ProfileVO profile, CandidateField field,
                                    String value, String occurredOn) {
        if (profile == null || field == null || value == null || value.isBlank()) {
            return false;
        }
        String fact = value.trim();
        String month = (occurredOn == null || occurredOn.isBlank()) ? null : occurredOn.trim();
        return switch (field) {
            case ALLERGY -> containsValue(profile.getAllergyTags(), fact)
                    || textContains(profile.getAllergyOther(), fact);
            case MEDICATION -> textContains(profile.getMedicationOther(), fact)
                    || medicationCovered(profile.getMedicationEntries(), fact, month);
            case SURGERY -> textContains(profile.getSurgeryOther(), fact)
                    || surgeryCovered(profile.getSurgeryEntries(), fact, month);
        };
    }

    private boolean containsValue(List<String> values, String value) {
        return values != null && values.stream().anyMatch(value::equals);
    }

    private boolean medicationCovered(List<MedicationEntry> entries, String fact, String candidateMonth) {
        if (entries == null) {
            return false;
        }
        for (MedicationEntry entry : entries) {
            if (entry == null || !fact.equals(entry.value())) {
                continue;
            }
            if (entry.endedOn() != null) {
                continue;
            }
            if (candidateMonth == null || candidateMonth.equals(entry.startedOn())) {
                return true;
            }
        }
        return false;
    }

    private boolean surgeryCovered(List<SurgeryEntry> entries, String fact, String candidateMonth) {
        if (entries == null) {
            return false;
        }
        for (SurgeryEntry entry : entries) {
            if (entry == null || !fact.equals(entry.value())) {
                continue;
            }
            if (candidateMonth == null || candidateMonth.equals(entry.occurredOn())) {
                return true;
            }
        }
        return false;
    }

    private String formatMedicationEntry(MedicationEntry entry) {
        String name = entry.value().trim();
        String start = emptyToNull(entry.startedOn());
        String end = emptyToNull(entry.endedOn());
        if (end != null) {
            return start != null
                    ? name + "（" + start + "至" + end + "，已停药）"
                    : name + "（至" + end + "，已停药）";
        }
        return start != null
                ? name + "（" + start + "至今）"
                : name + "（在用，时间未填）";
    }

    private String formatSurgeryEntry(SurgeryEntry entry) {
        String month = emptyToNull(entry.occurredOn());
        return month != null
                ? entry.value().trim() + "（" + month + "）"
                : entry.value().trim() + "（时间未填）";
    }

    private String emptyToNull(String raw) {
        return (raw == null || raw.isBlank()) ? null : raw.trim();
    }

    private boolean textContains(String text, String value) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (String part : text.split("[、,，;；]")) {
            if (part.trim().equals(value)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 同一用户 + 字段 + 值 + 操作类型已有的「尚未失效」提议（pending / rejected）。
     * {@code add} 与 {@code remove} 相互独立，不互相误挡。
     */
    private List<ProfileCandidate> priorProposals(String userId, CandidateField field,
                                                  String value, CandidateOp op) {
        List<ProfileCandidate> rows = candidateMapper.selectList(Wrappers.<ProfileCandidate>lambdaQuery()
                .eq(ProfileCandidate::getUserId, userId)
                .eq(ProfileCandidate::getField, field)
                .eq(ProfileCandidate::getValue, value)
                .eq(ProfileCandidate::getOp, op)
                .in(ProfileCandidate::getStatus,
                        List.of(CandidateStatus.PENDING, CandidateStatus.REJECTED)));
        return rows == null ? List.of() : rows;
    }

    // ---------------- 列表 ----------------

    /**
     * 「待确认」列表：只含当前用户的 pending 项，对照最新健康档案实时隐藏已过时项；冲突与移除项置顶。
     */
    public List<MemoryDTO.CandidateItemVO> list(String userId) {
        List<ProfileCandidate> rows = candidateMapper.selectList(Wrappers.<ProfileCandidate>lambdaQuery()
                .eq(ProfileCandidate::getUserId, userId)
                .eq(ProfileCandidate::getStatus, CandidateStatus.PENDING)
                .orderByDesc(ProfileCandidate::getCreatedAt));
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<ProfileCandidate> ordered = new ArrayList<>(rows);
        ordered.sort(Comparator.comparing(ProfileCandidate::getCreatedAt,
                Comparator.nullsLast(Comparator.reverseOrder())));
        HealthProfileDTO.ProfileVO profile = healthProfileService.getProfile(userId);
        List<MemoryDTO.CandidateItemVO> items = new ArrayList<>();
        for (ProfileCandidate row : ordered) {
            if (!visible(row, userId)) {
                continue;
            }
            CandidateOp op = row.getOp() != null ? row.getOp() : CandidateOp.ADD;
            boolean isConflict;
            CandidateRelation effective;
            if (op == CandidateOp.REMOVE) {
                if (!existsInProfile(profile, row.getField(), row.getValue())) {
                    log.debug("待确认移除候选已不在最新档案中，展示时隐藏：userId={} candidateId={} value={}",
                            userId, row.getId(), row.getValue());
                    continue;
                }
                isConflict = true;
                effective = CandidateRelation.CONFLICT;
            } else {
                if (isFullyCoveredByProfile(profile, row.getField(), row.getValue(), row.getOccurredOn())) {
                    log.debug("待确认候选已被最新档案完整覆盖，展示时隐藏：userId={} candidateId={} value={}",
                            userId, row.getId(), row.getValue());
                    continue;
                }
                CandidateRelation stored = row.getRelation() != null ? row.getRelation() : CandidateRelation.NEW;
                boolean ruleConflict = CandidateConflict.detect(row.getField(), row.getValue(),
                        otherText(profile, row.getField()));
                isConflict = (stored == CandidateRelation.CONFLICT) || ruleConflict;
                effective = isConflict ? CandidateRelation.CONFLICT : stored;
            }

            MemoryDTO.CandidateItemVO item = new MemoryDTO.CandidateItemVO();
            item.setId(row.getId());
            item.setField(row.getField() == null ? null : row.getField().getCode());
            item.setFieldLabel(row.getField() == null ? null : row.getField().getLabel());
            item.setOp(op.getCode());
            item.setOpLabel(op.getLabel());
            item.setValue(row.getValue());
            item.setOccurredOn(row.getOccurredOn());
            item.setSourceQuote(row.getSourceQuote());
            item.setStatus(row.getStatus() == null ? null : row.getStatus().getCode());
            item.setConflict(isConflict);
            item.setRelation(effective.getCode());
            item.setRelationLabel(effective.getLabel());
            item.setCompareNote(row.getCompareNote());
            items.add(item);
        }
        items.sort(Comparator.comparing(MemoryDTO.CandidateItemVO::isConflict).reversed());
        return items;
    }

    private boolean visible(ProfileCandidate row, String userId) {
        return row != null
                && userId != null
                && userId.equals(row.getUserId())
                && (row.getDeleted() == null || row.getDeleted() == 0)
                && row.getStatus() == CandidateStatus.PENDING;
    }

    // ---------------- 接受 / 拒绝 ----------------

    /**
     * 接受一条候选：
     * <ul>
     *   <li>{@code add}：按患者改后的值（或原值）追加/补全进档案，标 accepted，写 promote 审计；</li>
     *   <li>{@code remove}：忽略传入改写文本，锁死库里记录的精确原值调用精确移除，标 accepted，写 delete 审计。</li>
     * </ul>
     */
    @Transactional
    public void accept(String userId, String candidateId, String editedValue) {
        ProfileCandidate row = requirePending(userId, candidateId);
        CandidateOp op = row.getOp() != null ? row.getOp() : CandidateOp.ADD;

        if (op == CandidateOp.REMOVE) {
            String value = normalizeValue(row.getValue());
            healthProfileService.removeProfileFact(userId, toTagType(row.getField()), value);
            if (updateStatus(userId, candidateId, CandidateStatus.ACCEPTED) == 0) {
                throw new BizException(ErrorCode.MEMORY_CANDIDATE_NOT_FOUND);
            }
            memoryLogService.append(candidateId, userId, MemoryOp.DELETE,
                    row.getValue(), null, MemoryActor.USER);
            return;
        }

        String value = normalizeValue(editedValue == null ? row.getValue() : editedValue);
        healthProfileService.appendProfileFact(userId, toTagType(row.getField()), value, row.getOccurredOn());
        if (updateStatus(userId, candidateId, CandidateStatus.ACCEPTED) == 0) {
            throw new BizException(ErrorCode.MEMORY_CANDIDATE_NOT_FOUND);
        }
        memoryLogService.append(candidateId, userId, MemoryOp.PROMOTE,
                row.getValue(), value, MemoryActor.USER);
    }

    /** 拒绝：只标 rejected，不写档案；同一动作同值以后不再提议 */
    @Transactional
    public void reject(String userId, String candidateId) {
        requirePending(userId, candidateId);
        if (updateStatus(userId, candidateId, CandidateStatus.REJECTED) == 0) {
            throw new BizException(ErrorCode.MEMORY_CANDIDATE_NOT_FOUND);
        }
    }

    private ProfileCandidate requirePending(String userId, String candidateId) {
        ProfileCandidate row = (candidateId == null || candidateId.isBlank())
                ? null : candidateMapper.selectById(candidateId);
        if (row == null
                || userId == null
                || !userId.equals(row.getUserId())
                || (row.getDeleted() != null && row.getDeleted() != 0)
                || row.getStatus() != CandidateStatus.PENDING) {
            throw new BizException(ErrorCode.MEMORY_CANDIDATE_NOT_FOUND);
        }
        return row;
    }

    private String normalizeValue(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "候选内容不能为空");
        }
        if (value.length() > VALUE_MAX_CHARS) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "候选内容不能超过 " + VALUE_MAX_CHARS + " 字");
        }
        return value;
    }

    private HealthTagType toTagType(CandidateField field) {
        return switch (field) {
            case ALLERGY -> HealthTagType.ALLERGY;
            case MEDICATION -> HealthTagType.MEDICATION;
            case SURGERY -> HealthTagType.SURGERY;
        };
    }

    /** 条件更新（只从 pending 迁移）：返回影响行数，0 表示并发下已不是 pending */
    private int updateStatus(String userId, String candidateId, CandidateStatus status) {
        return candidateMapper.update(null, Wrappers.<ProfileCandidate>lambdaUpdate()
                .set(ProfileCandidate::getStatus, status)
                .set(ProfileCandidate::getUpdatedAt, LocalDateTime.now())
                .eq(ProfileCandidate::getId, candidateId)
                .eq(ProfileCandidate::getUserId, userId)
                .eq(ProfileCandidate::getStatus, CandidateStatus.PENDING));
    }

    // ---------------- 过期 ----------------

    /**
     * 把超过 {@code memory.candidate.expire.days} 天未处理的 pending 项标 expired。
     */
    @Transactional
    public int expireOverdue(LocalDateTime now) {
        int days = sysConfigService.getInt(SysConfigService.KEY_MEMORY_CANDIDATE_EXPIRE_DAYS,
                SysConfigService.DEFAULT_MEMORY_CANDIDATE_EXPIRE_DAYS);
        LocalDateTime cutoff = now.minusDays(Math.max(0, days));
        int expired = candidateMapper.update(null, Wrappers.<ProfileCandidate>lambdaUpdate()
                .set(ProfileCandidate::getStatus, CandidateStatus.EXPIRED)
                .set(ProfileCandidate::getUpdatedAt, now)
                .eq(ProfileCandidate::getStatus, CandidateStatus.PENDING)
                .lt(ProfileCandidate::getCreatedAt, cutoff));
        if (expired > 0) {
            log.info("档案候选过期清理：{} 条超过 {} 天未处理，已标记 expired", expired, days);
        }
        return expired;
    }

    /** 按字段取档案里**同类别**的自由文本（冲突判定只看它） */
    private String otherText(HealthProfileDTO.ProfileVO profile, CandidateField field) {
        if (profile == null || field == null) {
            return null;
        }
        return switch (field) {
            case ALLERGY -> profile.getAllergyOther();
            case MEDICATION -> profile.getMedicationOther();
            case SURGERY -> profile.getSurgeryOther();
        };
    }

    /** 可编号的档案条目：固定绑定系统侧精确 field 与 value，供 remove 直接锁死目标 */
    public record ProfileFactItem(CandidateField field, String value, String displayText) {
    }

    /** 健康档案编号快照：可编号短词/结构化条目（1..K）+ 超 20 字只读长句备注 */
    public record ProfileSnapshot(List<ProfileFactItem> items, List<String> readonlyNotes) {

        public ProfileSnapshot {
            items = items == null ? List.of() : List.copyOf(items);
            readonlyNotes = readonlyNotes == null ? List.of() : List.copyOf(readonlyNotes);
        }

        public static ProfileSnapshot empty() {
            return new ProfileSnapshot(List.of(), List.of());
        }

        public boolean isEmpty() {
            return items.isEmpty() && readonlyNotes.isEmpty();
        }

        public String formatForPrompt() {
            if (isEmpty()) {
                return "（无）";
            }
            StringBuilder text = new StringBuilder();
            int index = 1;
            for (ProfileFactItem item : items) {
                text.append(index++).append(". ").append(item.displayText()).append('\n');
            }
            if (!readonlyNotes.isEmpty()) {
                text.append("补充备注（只读，不可编号移除）：\n");
                for (String note : readonlyNotes) {
                    text.append("- ").append(note).append('\n');
                }
            }
            return text.toString().strip();
        }
    }
}
