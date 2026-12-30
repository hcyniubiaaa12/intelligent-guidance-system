package com.guide.memory.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.auth.service.MemorySettingService;
import com.guide.auth.service.SysConfigService;
import com.guide.common.event.TurnCompletedEvent;
import com.guide.common.port.SessionActivityPort;
import com.guide.common.port.SessionActivityPort.DialogueTurn;
import com.guide.common.port.SessionActivityPort.IdleSession;
import com.guide.memory.dto.MemoryReconcileResult;
import com.guide.memory.dto.MemoryReconcileResult.MemoryAdd;
import com.guide.memory.dto.MemoryReconcileResult.MemoryExpire;
import com.guide.memory.dto.MemoryReconcileResult.MemoryUpdate;
import com.guide.memory.entity.Memory;
import com.guide.memory.enums.MemoryActor;
import com.guide.memory.enums.MemoryOp;
import com.guide.memory.enums.MemoryStatus;
import com.guide.memory.enums.MemoryType;
import com.guide.memory.mapper.MemoryMapper;
import com.guide.memory.service.MemoryExtractor.ExistingMemory;
import com.guide.memory.service.MemoryExtractor.MergedPreference;
import com.guide.memory.service.MemoryExtractor.PreferenceItem;
import com.guide.memory.service.ProfileCandidateService.ProfileSnapshot;
import com.guide.memory.support.MemoryNegation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 长期记忆与健康档案单次状态对账编排：
 * 开关 → 取最近对话 → 患者更正兜底 → 规则预筛 → 申领配额 → 装配旧记忆与档案快照
 * → 单次 {@code memory-reconcile} 模型调用 → 分派落库（expire / update / add / profile_ops）+ 审计。
 *
 * <p><b>全链路旁路</b>：任何一步失败都只记 WARN，不重试、不上抛——抽取慢或挂掉不能影响患者当前这轮回答。
 * 配额在调模型前原子申领（失败也计入次数，避免通过抖动白嫖）。
 *
 * <p><b>「记错记忆不如不记住」零写入安全阀</b>：单次对账模型调用失败、返回坏 JSON、
 * 或缺少必须的 {@code memory_ops} / {@code profile_ops} 顶层数组时，本批偏好、稳定背景与档案候选
 * 全部零写入并置位 {@code user.memory_extract_failed_at}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryExtractionService {

    /** 送入模型的最近对话条数（8 条 ≈ 4 轮问答，够覆盖当次就诊的关键陈述） */
    static final int DIALOGUE_LIMIT = 8;

    /**
     * 规则预筛：最后一条患者消息命中自我陈述、偏好、健康事实、否定或停药线索时才调用模型。
     */
    private static final Pattern PREFILTER = Pattern.compile(
            "我|喜欢|希望|不要|别|有|做过|吃|过敏|不能|记得|讲|说|停药|停了|不吃|不过敏|没过敏|没做|记错|填错");

    private final MemorySettingService memorySettingService;
    private final SessionActivityPort sessionActivityPort;
    private final MemoryExtractor memoryExtractor;
    private final MemoryMapper memoryMapper;
    private final MemoryLogService memoryLogService;
    private final SysConfigService sysConfigService;
    private final MemoryVectorIndexer vectorIndexer;
    private final ProfileCandidateService profileCandidateService;
    private final MemoryEnricher memoryEnricher;

    /** 轮次完成入口（由 {@code MemoryExtractionListener} 在线程池里调用） */
    public void onTurnCompleted(TurnCompletedEvent event) {
        if (event == null) {
            return;
        }
        try {
            extract(event.userId(), event.sessionId(), null);
        } catch (RuntimeException e) {
            log.warn("记忆对账失败（不影响对话）：sessionId={}｜原因={}", event.sessionId(), e.getMessage());
        }
    }

    /** 空闲会话兜底入口（由 {@code MemoryIdleExtractionJob} 调用；跳过规则预筛） */
    public void extractIdleSession(IdleSession session) {
        if (session == null) {
            return;
        }
        try {
            extract(session.userId(), session.sessionId(), session);
        } catch (RuntimeException e) {
            log.warn("记忆空闲兜底对账失败：sessionId={}｜原因={}", session.sessionId(), e.getMessage());
        }
    }

    private void extract(String userId, String sessionId, IdleSession idle) {
        if (userId == null || userId.isBlank() || sessionId == null || sessionId.isBlank()) {
            return;
        }
        List<DialogueTurn> turns = sessionActivityPort.recentDialogue(sessionId, DIALOGUE_LIMIT);
        if (turns == null || turns.isEmpty()) {
            return;
        }
        // 正常完成的轮次允许随时纠正旧记忆，即使关闭自动抽取或配额已用尽。
        if (idle == null) {
            retractCorrectedBackgrounds(userId, turns);
        }

        if (!memorySettingService.isEnabled(userId)) {
            log.debug("自动记忆已关闭，跳过对账：userId={} sessionId={}", userId, sessionId);
            return;
        }
        if (idle == null && !shouldExtract(turns)) {
            log.debug("规则预筛未命中，跳过对账：sessionId={}", sessionId);
            return;
        }
        int sessionMax = sysConfigService.getInt(SysConfigService.KEY_MEMORY_EXTRACT_SESSION_MAX,
                SysConfigService.DEFAULT_MEMORY_EXTRACT_SESSION_MAX);
        boolean claimed = idle == null
                ? sessionActivityPort.tryIncrementExtractCount(sessionId, sessionMax)
                : sessionActivityPort.tryClaimIdleExtract(idle, sessionMax);
        if (!claimed) {
            log.debug("本轮未取得抽取配额，跳过：sessionId={} idle={}", sessionId, idle != null);
            return;
        }

        // 空闲任务可能已过期，先确认没有新发言、暂停或重复申领，再允许任何写入。
        if (idle != null) {
            retractCorrectedBackgrounds(userId, turns);
        }
        String dialogue = dialogueText(turns);
        List<Memory> remembered = rememberedRows(userId);

        MemoryReconcileResult result;
        try {
            ProfileSnapshot profileSnapshot = profileCandidateService.buildProfileSnapshot(userId);
            result = memoryExtractor.reconcile(dialogue, existingMemories(remembered), profileSnapshot);
        } catch (RuntimeException e) {
            log.warn("单次状态对账失败（本批偏好、背景与档案候选全部零写入）：userId={} sessionId={}｜原因={}",
                    userId, sessionId, e.getMessage());
            markFailedQuietly(userId);
            return;
        }

        if (result == null || result.isEmpty()) {
            log.info("本轮无新增或变更的对账项：sessionId={}", sessionId);
            clearFailedQuietly(userId);
            return;
        }

        applyMemoryExpires(userId, remembered, result.memoryExpires());
        applyMemoryUpdates(userId, remembered, result.memoryUpdates(), dialogue);
        applyMemoryAdds(userId, remembered, result.memoryAdds(), dialogue);
        profileCandidateService.saveReconciledCandidates(
                userId, result.profileAdds(), result.profileRemoves());

        clearFailedQuietly(userId);
    }

    // ---------------- 记忆失效（expire） ----------------

    private void applyMemoryExpires(String userId, List<Memory> remembered, List<MemoryExpire> expires) {
        if (expires == null || expires.isEmpty()) {
            return;
        }
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        for (MemoryExpire expire : expires) {
            if (expire == null || expire.target() < 1 || expire.target() > remembered.size()) {
                continue;
            }
            Memory row = remembered.get(expire.target() - 1);
            if (row == null || row.getStatus() != MemoryStatus.ACTIVE) {
                continue;
            }
            expireIfUnchanged(userId, row, today, now);
        }
    }

    /** 规则收回与模型收回复用版本校验，避免覆盖患者刚修改的背景或重复删除向量。 */
    private void expireIfUnchanged(String userId, Memory row, LocalDate today, LocalDateTime now) {
        String oldValue = row.getMvalue();
        int affected;
        try {
            var wrapper = Wrappers.<Memory>lambdaUpdate()
                    .set(Memory::getStatus, MemoryStatus.EXPIRED)
                    .set(Memory::getValidTo, today)
                    .set(Memory::getUpdatedAt, now)
                    .eq(Memory::getId, row.getId())
                    .eq(Memory::getUserId, userId)
                    .eq(Memory::getStatus, MemoryStatus.ACTIVE);
            applyCasGuards(wrapper, oldValue, row.getUpdatedAt());
            affected = memoryMapper.update(null, wrapper);
        } catch (RuntimeException e) {
            log.warn("记忆主动收回失败，跳过本条：userId={} memoryId={}｜原因={}",
                    userId, row.getId(), e.getMessage());
            return;
        }
        if (affected <= 0) {
            log.warn("记忆主动收回 CAS 未命中（可能已失效或并发改值），跳过本条：userId={} memoryId={}",
                    userId, row.getId());
            return;
        }
        row.setStatus(MemoryStatus.EXPIRED);
        row.setValidTo(today);
        row.setUpdatedAt(now);
        if (row.getType() != MemoryType.PREFERENCE) {
            try {
                vectorIndexer.delete(row.getId());
            } catch (RuntimeException e) {
                log.warn("记忆收回后删除向量失败（记忆本身已失效）：userId={} memoryId={}｜原因={}",
                        userId, row.getId(), e.getMessage());
            }
        }
        auditDelete(row.getId(), userId, oldValue);
        log.info("对账收回旧记忆：userId={} memoryId={} value={}", userId, row.getId(), oldValue);
    }

    // ---------------- 记忆更新（update） ----------------

    private void applyMemoryUpdates(String userId, List<Memory> remembered, List<MemoryUpdate> updates,
                                    String dialogue) {
        if (updates == null || updates.isEmpty()) {
            return;
        }
        for (MemoryUpdate update : updates) {
            if (update == null || update.target() < 1 || update.target() > remembered.size()) {
                continue;
            }
            Memory row = remembered.get(update.target() - 1);
            if (row == null || row.getStatus() != MemoryStatus.ACTIVE) {
                continue;
            }
            if (row.getType() == MemoryType.PREFERENCE) {
                applyPreferenceUpdate(userId, row, update);
            } else {
                applyBackgroundUpdate(userId, row, update, dialogue);
            }
        }
    }

    private boolean applyPreferenceUpdate(String userId, Memory row, MemoryUpdate update) {
        String oldValue = row.getMvalue();
        LocalDateTime now = LocalDateTime.now();
        int affected;
        try {
            var wrapper = Wrappers.<Memory>lambdaUpdate()
                    .set(Memory::getMkey, update.key())
                    .set(Memory::getMvalue, update.value())
                    .set(Memory::getRetrievalText, null)
                    .set(Memory::getSourceQuote, update.quote())
                    .set(Memory::getConfidence, update.confidence())
                    .set(Memory::getObservedAt, now)
                    .set(Memory::getUpdatedAt, now)
                    .eq(Memory::getId, row.getId())
                    .eq(Memory::getUserId, userId)
                    .eq(Memory::getStatus, MemoryStatus.ACTIVE);
            applyCasGuards(wrapper, oldValue, row.getUpdatedAt());
            affected = memoryMapper.update(null, wrapper);
        } catch (RuntimeException e) {
            log.warn("偏好原地更新失败，跳过本条：userId={} memoryId={}｜原因={}",
                    userId, row.getId(), e.getMessage());
            return false;
        }
        if (affected <= 0) {
            log.warn("偏好原地更新 CAS 未命中，跳过本条：userId={} memoryId={}", userId, row.getId());
            return false;
        }
        row.setMkey(update.key());
        row.setMvalue(update.value());
        row.setRetrievalText(null);
        row.setSourceQuote(update.quote());
        row.setConfidence(update.confidence());
        row.setObservedAt(now);
        row.setUpdatedAt(now);
        auditUpdate(row.getId(), userId, oldValue, update.value());
        log.info("偏好已原地更新：userId={} memoryId={} {} → {}",
                userId, row.getId(), oldValue, update.value());
        return true;
    }

    private boolean applyBackgroundUpdate(String userId, Memory row, MemoryUpdate update, String dialogue) {
        String oldValue = row.getMvalue();
        LocalDateTime now = LocalDateTime.now();
        int affected;
        try {
            var wrapper = Wrappers.<Memory>lambdaUpdate()
                    .set(Memory::getMkey, update.key())
                    .set(Memory::getMvalue, update.value())
                    .set(Memory::getSourceQuote, update.quote())
                    .set(Memory::getConfidence, update.confidence())
                    .set(Memory::getObservedAt, now)
                    .set(Memory::getUpdatedAt, now)
                    .set(Memory::getRetrievalText, update.value())
                    .eq(Memory::getId, row.getId())
                    .eq(Memory::getUserId, userId)
                    .eq(Memory::getStatus, MemoryStatus.ACTIVE);
            applyCasGuards(wrapper, oldValue, row.getUpdatedAt());
            affected = memoryMapper.update(null, wrapper);
        } catch (RuntimeException e) {
            log.warn("稳定背景原地更新失败，跳过本条：userId={} memoryId={}｜原因={}",
                    userId, row.getId(), e.getMessage());
            return false;
        }
        if (affected <= 0) {
            log.warn("稳定背景原地更新 CAS 未命中，跳过本条：userId={} memoryId={}", userId, row.getId());
            return false;
        }
        row.setMkey(update.key());
        row.setMvalue(update.value());
        row.setSourceQuote(update.quote());
        row.setConfidence(update.confidence());
        row.setObservedAt(now);
        row.setUpdatedAt(now);
        auditUpdate(row.getId(), userId, oldValue, update.value());
        try {
            vectorIndexer.refreshBackgroundValue(row, update.value(), now);
        } catch (RuntimeException e) {
            log.warn("稳定背景向量刷新失败（记忆本身已更新，回填任务会补）：userId={} memoryId={}｜原因={}",
                    userId, row.getId(), e.getMessage());
        }
        memoryEnricher.scheduleAfterExtract(userId, row.getId(), update.key(), update.value(),
                update.quote(), dialogue);
        log.info("稳定背景已原地更新：userId={} memoryId={} {} → {}",
                userId, row.getId(), oldValue, update.value());
        return true;
    }

    private void applyCasGuards(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Memory> wrapper,
                                String oldValue, LocalDateTime updatedAt) {
        if (oldValue == null) {
            wrapper.isNull(Memory::getMvalue);
        } else {
            wrapper.eq(Memory::getMvalue, oldValue);
        }
        if (updatedAt == null) {
            wrapper.isNull(Memory::getUpdatedAt);
        } else {
            wrapper.eq(Memory::getUpdatedAt, updatedAt);
        }
    }

    // ---------------- 记忆新增（add） ----------------

    private void applyMemoryAdds(String userId, List<Memory> remembered, List<MemoryAdd> adds, String dialogue) {
        if (adds == null || adds.isEmpty()) {
            return;
        }
        List<MemoryAdd> prefAdds = new ArrayList<>();
        List<MemoryAdd> bgAdds = new ArrayList<>();
        for (MemoryAdd add : adds) {
            if (add == null || add.type() == null) {
                continue;
            }
            if (matchesActiveMemory(remembered, add)) {
                continue;
            }
            if (add.type() == MemoryType.PREFERENCE) {
                prefAdds.add(add);
            } else {
                bgAdds.add(add);
            }
        }
        savePreferences(userId, activeRows(remembered, MemoryType.PREFERENCE), prefAdds);
        saveBackgrounds(userId, activeBackgroundRows(remembered), bgAdds, dialogue);
    }

    private boolean matchesActiveMemory(List<Memory> remembered, MemoryAdd add) {
        for (Memory row : remembered) {
            if (row == null || row.getStatus() != MemoryStatus.ACTIVE) {
                continue;
            }
            if (row.getType() == add.type()
                    && add.key().equals(row.getMkey())
                    && add.value().equals(row.getMvalue())) {
                return true;
            }
        }
        return false;
    }

    private void savePreferences(String userId, List<Memory> existing, List<MemoryAdd> toInsert) {
        if (toInsert.isEmpty()) {
            return;
        }
        try {
            int max = preferenceMax();
            if (existing.size() + toInsert.size() <= max) {
                for (MemoryAdd add : toInsert) {
                    Memory saved = insert(userId, MemoryType.PREFERENCE, add.key(), add.value(),
                            add.quote(), add.confidence(), null);
                    audit(saved, userId, MemoryOp.ADD, null, add.value());
                }
                return;
            }
            mergePreferences(userId, existing, toInsert, max);
        } catch (RuntimeException e) {
            log.warn("偏好新增落库失败（丢弃本批）：userId={}｜原因={}", userId, e.getMessage());
        }
    }

    private void saveBackgrounds(String userId, List<Memory> existing, List<MemoryAdd> toInsert, String dialogue) {
        if (toInsert.isEmpty()) {
            return;
        }
        try {
            int max = backgroundMax();
            if (existing.size() + toInsert.size() > max) {
                log.warn("稳定背景已满（{} + {} > {}），保留旧背景、丢弃本批新增；页面会提示患者整理",
                        existing.size(), toInsert.size(), max);
                return;
            }
            for (MemoryAdd add : toInsert) {
                Memory saved = insert(userId, add.type(), add.key(), add.value(),
                        add.quote(), add.confidence(), add.validTo());
                audit(saved, userId, MemoryOp.ADD, null, add.value());
                vectorIndexer.index(saved);
                memoryEnricher.scheduleAfterExtract(userId, saved.getId(), add.key(), add.value(),
                        add.quote(), dialogue);
            }
            log.info("稳定背景已写入 {} 条：userId={}", toInsert.size(), userId);
        } catch (RuntimeException e) {
            log.warn("稳定背景新增落库失败（丢弃本批）：userId={}｜原因={}", userId, e.getMessage());
        }
    }

    private void mergePreferences(String userId, List<Memory> existing, List<MemoryAdd> fresh, int max) {
        List<MergedPreference> merged;
        try {
            merged = memoryExtractor.merge(itemsOf(existing), itemsOfAdds(fresh));
        } catch (RuntimeException e) {
            log.warn("偏好合并失败，丢弃本批新偏好（旧偏好保留）：userId={}｜原因={}", userId, e.getMessage());
            return;
        }
        if (merged == null || merged.isEmpty()) {
            log.warn("偏好合并结果为空，丢弃本批新偏好（旧偏好保留）：userId={}", userId);
            return;
        }
        if (merged.size() > max) {
            log.warn("偏好合并结果 {} 条超过上限 {}，截断保留前 {} 条", merged.size(), max, max);
            merged = merged.subList(0, max);
        }

        String mergedSummary = String.join("、", merged.stream().map(MergedPreference::value).toList());
        for (MergedPreference item : merged) {
            String quote = bestQuote(item.value(), existing, fresh);
            BigDecimal confidence = bestConfidence(item.value(), existing, fresh);
            Memory saved = insert(userId, MemoryType.PREFERENCE, item.key(), item.value(),
                    quote, confidence, null);
            audit(saved, userId, MemoryOp.MERGE, null, item.value());
        }
        for (Memory old : existing) {
            memoryMapper.deleteById(old.getId());
            memoryLogService.append(old.getId(), userId, MemoryOp.MERGE,
                    old.getMvalue(), mergedSummary, MemoryActor.EXTRACT);
        }
        log.info("偏好已合并：旧 {} 条 + 新 {} 条 → {} 条", existing.size(), fresh.size(), merged.size());
    }

    // ---------------- 兜底与公共辅助 ----------------

    /** 预筛只看最后一条患者消息 */
    private boolean shouldExtract(List<DialogueTurn> turns) {
        for (int i = turns.size() - 1; i >= 0; i--) {
            DialogueTurn turn = turns.get(i);
            if ("user".equals(turn.role()) && turn.content() != null) {
                return PREFILTER.matcher(turn.content()).find();
            }
        }
        return false;
    }

    /** 患者明确更正/否认一条已有背景时，零模型成本立即标记失效（开关关闭时同样执行） */
    private void retractCorrectedBackgrounds(String userId, List<DialogueTurn> turns) {
        String message = lastUserMessage(turns);
        if (message == null) {
            return;
        }
        try {
            for (Memory row : activeMemories(userId,
                    MemoryType.BACKGROUND_HEALTH, MemoryType.BACKGROUND_OTHER)) {
                if (row.getMvalue() == null || !MemoryNegation.retracted(message, row.getMvalue())) {
                    continue;
                }
                expireIfUnchanged(userId, row, LocalDate.now(), LocalDateTime.now());
            }
        } catch (RuntimeException e) {
            log.warn("背景更正处理失败（不影响对话）：userId={}｜原因={}", userId, e.getMessage());
        }
    }

    private String lastUserMessage(List<DialogueTurn> turns) {
        for (int i = turns.size() - 1; i >= 0; i--) {
            DialogueTurn turn = turns.get(i);
            if ("user".equals(turn.role()) && turn.content() != null && !turn.content().isBlank()) {
                return turn.content();
            }
        }
        return null;
    }

    private List<Memory> rememberedRows(String userId) {
        try {
            return activeMemories(userId, MemoryType.PREFERENCE,
                    MemoryType.BACKGROUND_HEALTH, MemoryType.BACKGROUND_OTHER);
        } catch (RuntimeException e) {
            log.warn("读取已记住的记忆失败，本轮按空旧记忆处理：userId={}｜原因={}",
                    userId, e.getMessage());
            return List.of();
        }
    }

    private List<ExistingMemory> existingMemories(List<Memory> rows) {
        List<ExistingMemory> items = new ArrayList<>();
        for (Memory row : rows) {
            items.add(new ExistingMemory(row.getType(), row.getMkey(), row.getMvalue()));
        }
        return items;
    }

    private List<Memory> activeRows(List<Memory> rows, MemoryType type) {
        List<Memory> matched = new ArrayList<>();
        for (Memory row : rows) {
            if (row != null && row.getStatus() == MemoryStatus.ACTIVE && row.getType() == type) {
                matched.add(row);
            }
        }
        return matched;
    }

    private List<Memory> activeBackgroundRows(List<Memory> rows) {
        List<Memory> matched = new ArrayList<>();
        for (Memory row : rows) {
            if (row != null && row.getStatus() == MemoryStatus.ACTIVE
                    && (row.getType() == MemoryType.BACKGROUND_HEALTH
                    || row.getType() == MemoryType.BACKGROUND_OTHER)) {
                matched.add(row);
            }
        }
        return matched;
    }

    private void markFailedQuietly(String userId) {
        try {
            memorySettingService.markExtractFailed(userId);
        } catch (RuntimeException e) {
            log.warn("记忆失败标记写入失败（不影响对话）：userId={}｜原因={}", userId, e.getMessage());
        }
    }

    private void clearFailedQuietly(String userId) {
        try {
            memorySettingService.clearExtractFailed(userId);
        } catch (RuntimeException e) {
            log.warn("记忆失败标记清除失败（不影响对话）：userId={}｜原因={}", userId, e.getMessage());
        }
    }

    private Memory insert(String userId, MemoryType type, String key, String value, String quote,
                          BigDecimal confidence, LocalDate validTo) {
        LocalDateTime now = LocalDateTime.now();
        Memory memory = new Memory();
        memory.setUserId(userId);
        memory.setType(type);
        memory.setMkey(key);
        memory.setMvalue(value);
        if (type != MemoryType.PREFERENCE) {
            memory.setRetrievalText(value);
        }
        memory.setSourceQuote(quote);
        memory.setConfidence(confidence);
        memory.setObservedAt(now);
        memory.setValidTo(validTo);
        memory.setStatus(validTo != null && validTo.isBefore(LocalDate.now())
                ? MemoryStatus.EXPIRED : MemoryStatus.ACTIVE);
        memoryMapper.insert(memory);
        return memory;
    }

    private void auditUpdate(String memoryId, String userId, String oldValue, String newValue) {
        try {
            memoryLogService.append(memoryId, userId, MemoryOp.UPDATE, oldValue, newValue, MemoryActor.EXTRACT);
        } catch (RuntimeException e) {
            log.warn("记忆更新审计写入失败（更新本身已生效）：userId={} memoryId={}｜原因={}",
                    userId, memoryId, e.getMessage());
        }
    }

    private void auditDelete(String memoryId, String userId, String oldValue) {
        try {
            memoryLogService.append(memoryId, userId, MemoryOp.DELETE, oldValue, null, MemoryActor.EXTRACT);
        } catch (RuntimeException e) {
            log.warn("记忆收回审计写入失败（收回本身已生效）：userId={} memoryId={}｜原因={}",
                    userId, memoryId, e.getMessage());
        }
    }

    private void audit(Memory saved, String userId, MemoryOp op, String oldValue, String newValue) {
        if (saved == null || saved.getId() == null) {
            log.warn("记忆已写入但 id 缺失，跳过审计日志：userId={} op={} value={}",
                    userId, op, newValue);
            return;
        }
        memoryLogService.append(saved.getId(), userId, op, oldValue, newValue, MemoryActor.EXTRACT);
    }

    private List<Memory> activeMemories(String userId, MemoryType... types) {
        LocalDate today = LocalDate.now();
        List<Memory> rows = memoryMapper.selectList(Wrappers.<Memory>lambdaQuery()
                .eq(Memory::getUserId, userId)
                .in(Memory::getType, List.of(types))
                .eq(Memory::getStatus, MemoryStatus.ACTIVE)
                .and(w -> w.isNull(Memory::getValidTo)
                        .or()
                        .ge(Memory::getValidTo, today))
                .orderByDesc(Memory::getObservedAt));
        if (rows == null) {
            return List.of();
        }
        List<Memory> effective = new ArrayList<>();
        for (Memory row : rows) {
            if (row.getValidTo() == null || !row.getValidTo().isBefore(today)) {
                effective.add(row);
            }
        }
        return effective;
    }

    private String dialogueText(List<DialogueTurn> turns) {
        StringBuilder text = new StringBuilder();
        for (DialogueTurn turn : turns) {
            if (turn.content() == null || turn.content().isBlank()) {
                continue;
            }
            text.append("user".equals(turn.role()) ? "患者：" : "助手：")
                    .append(turn.content().strip()).append('\n');
        }
        return text.toString().strip();
    }

    private List<PreferenceItem> itemsOf(List<Memory> rows) {
        return rows.stream().map(row -> new PreferenceItem(row.getMkey(), row.getMvalue())).toList();
    }

    private List<PreferenceItem> itemsOfAdds(List<MemoryAdd> adds) {
        return adds.stream().map(add -> new PreferenceItem(add.key(), add.value())).toList();
    }

    private String bestQuote(String value, List<Memory> existing, List<MemoryAdd> fresh) {
        for (MemoryAdd add : fresh) {
            if (value.equals(add.value()) && add.quote() != null && !add.quote().isBlank()) {
                return add.quote();
            }
        }
        for (Memory row : existing) {
            if (value.equals(row.getMvalue()) && row.getSourceQuote() != null) {
                return row.getSourceQuote();
            }
        }
        StringBuilder quotes = new StringBuilder();
        for (Memory row : existing) {
            if (row.getSourceQuote() == null || row.getSourceQuote().isBlank()) {
                continue;
            }
            if (quotes.length() > 0) {
                quotes.append("；");
            }
            quotes.append(row.getSourceQuote());
            if (quotes.length() >= 500) {
                break;
            }
        }
        return quotes.length() == 0 ? null : quotes.toString();
    }

    private BigDecimal bestConfidence(String value, List<Memory> existing, List<MemoryAdd> fresh) {
        BigDecimal best = null;
        for (Memory row : existing) {
            if (value.equals(row.getMvalue())) {
                best = max(best, row.getConfidence());
            }
        }
        for (MemoryAdd add : fresh) {
            if (value.equals(add.value())) {
                best = max(best, add.confidence());
            }
        }
        return best;
    }

    private BigDecimal max(BigDecimal a, BigDecimal b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.compareTo(b) >= 0 ? a : b;
    }

    private int preferenceMax() {
        return sysConfigService.getInt(SysConfigService.KEY_MEMORY_PREFERENCE_MAX,
                SysConfigService.DEFAULT_MEMORY_PREFERENCE_MAX);
    }

    private int backgroundMax() {
        return sysConfigService.getInt(SysConfigService.KEY_MEMORY_BACKGROUND_MAX,
                SysConfigService.DEFAULT_MEMORY_BACKGROUND_MAX);
    }
}
