package com.guide.memory.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.auth.service.MemorySettingService;
import com.guide.auth.service.SysConfigService;
import com.guide.common.event.TurnCompletedEvent;
import com.guide.common.port.SessionActivityPort;
import com.guide.common.port.SessionActivityPort.DialogueTurn;
import com.guide.common.port.SessionActivityPort.IdleSession;
import com.guide.memory.dto.MemoryExtractionResult;
import com.guide.memory.dto.MemoryExtractionResult.BackgroundDraft;
import com.guide.memory.dto.MemoryExtractionResult.PreferenceDraft;
import com.guide.memory.entity.Memory;
import com.guide.memory.enums.MemoryActor;
import com.guide.memory.enums.MemoryDedupAction;
import com.guide.memory.enums.MemoryOp;
import com.guide.memory.enums.MemoryStatus;
import com.guide.memory.enums.MemoryType;
import com.guide.memory.mapper.MemoryMapper;
import com.guide.memory.service.MemoryExtractor.DedupDecision;
import com.guide.memory.service.MemoryExtractor.DedupItem;
import com.guide.memory.service.MemoryExtractor.ExistingMemory;
import com.guide.memory.service.MemoryExtractor.MergedPreference;
import com.guide.memory.service.MemoryExtractor.PreferenceItem;
import com.guide.memory.support.MemoryNegation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 记忆抽取编排（两次模型调用）：开关 → 取最近对话 → 患者更正 → 规则预筛 → 申领配额
 * → 取生效旧记忆快照 → P1 抽取 → 按条件 P2 判重 → 落库/跳过 + 审计。
 *
 * <p><b>全链路旁路</b>：任何一步失败都只记 WARN，不重试、不上抛——抽取慢或挂掉不能影响患者当前这轮回答。
 * 唯一的「副作用」是配额可能已被消费（配额在调模型前申领，这是有意的：失败也计入次数，避免通过抖动白嫖）。
 *
 * <p><b>两条入口共用同一落库路径</b>：
 * <ul>
 *   <li>轮次完成（{@link #onTurnCompleted}）：先做规则预筛，没命中连模型都不调；</li>
 *   <li>会话空闲 30 分钟（{@link #extractIdleSession}）：真正的兜底——预筛可能漏掉的长对话，
 *       或有价值信息出现在最后一句之外的会话。配额仍是同一个计数，最多 3 次。</li>
 * </ul>
 *
 * <p><b>P1 / P2 的职责（工单 02）</b>：
 * <ul>
 *   <li>P1 只抽「偏好 / 稳定背景 / 档案候选」，不看旧记忆、不带 {@code action} / {@code target}；
 *       失败（模型 / 坏 JSON）→ 整轮零写入。</li>
 *   <li>P2 只在「P1 有偏好或背景」且「生效旧记忆非空」时调用，只回处理结论；
 *       整次失败 → 本批偏好/背景零写入，**档案候选已在 P2 之前落表**，配额不退还。</li>
 *   <li>P1 之后、构造 P2 清单之前做一次 {@code (key, value)} 字面预去重（与本批重复、与生效旧记忆全等
 *       都只留第一条，背景按 {@code type + key + value} 归一）；它挡的是模型把同一条说两遍，
 *       与 P2 的语义判重是两层防线。**后续编号与落库只认去重后的两份列表**，序号不会错位。</li>
 *   <li>没有 P2（空结果 / 只有候选 / 旧记忆为空）→ 偏好与背景直接按 {@code new} 落库。</li>
 * </ul>
 *
 * <p><b>判重结论的落库口径</b>：{@code new} 插入、{@code update} 原地改（CAS）、{@code skip} 零写入；
 * 分派由纯函数 {@link MemoryDedupPlanner} 完成，任何复核失败都**跳过**（不降级为新增）。
 *
 * <p><b>「上次记忆未更新」标记</b>（{@code user.memory_extract_failed_at}，工单 03）：
 * P1 失败或 P2 整次失败 → 置位；P1 成功且 P2 未整次失败（含空结果 / 只有候选 / 旧记忆为空）→ 清除；
 * 开关关闭、规则预筛未命中、配额用尽、没有对话等「未发生抽取」路径既不置也不清。
 * 单条结论非法与 CAS 未命中不算失败，不置位。标记读写本身失败只 WARN，绝不上抛。
 *
 * <p><b>背景的 {@code update} 多一步</b>：同步刷新 {@code retrieval_text} / {@code updated_at} 并重算向量，
 * 否则召回继续用旧文本的向量（改口等于没改）。{@code retrieval_text} 先写新值，
 * 检索扩展文本由落库后的 {@link MemoryEnricher} 异步覆盖（抽取提示词不生成它——同次生成会挤占抽取质量）。
 * 偏好永远全量注入、不向量化，没有这一步。
 *
 * <p><b>满额合并</b>（{@code memory-merge}）保留为兜底，只接收「P2 放行、确实要新增」的草稿。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryExtractionService {

    /** 送入模型的最近对话条数（8 条 ≈ 4 轮问答，够覆盖当次就诊的关键陈述） */
    static final int DIALOGUE_LIMIT = 8;

    /**
     * 规则预筛：最后一条患者消息命中这些词才值得花一次模型调用。
     * 命中「我」几乎覆盖了自我陈述；「喜欢 / 希望 / 记得 / 讲 / 说」偏好；
     * 「有 / 做过 / 吃 / 过敏 / 不能」健康事实。
     */
    private static final Pattern PREFILTER = Pattern.compile("我|喜欢|希望|有|做过|吃|过敏|不能|记得|讲|说");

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
            extract(event.userId(), event.sessionId(), true);
        } catch (RuntimeException e) {
            log.warn("记忆抽取失败（不影响对话）：sessionId={}｜原因={}", event.sessionId(), e.getMessage());
        }
    }

    /** 空闲会话兜底入口（由 {@code MemoryIdleExtractionJob} 调用；跳过规则预筛） */
    public void extractIdleSession(IdleSession session) {
        if (session == null) {
            return;
        }
        try {
            extract(session.userId(), session.sessionId(), false);
        } catch (RuntimeException e) {
            log.warn("记忆空闲兜底抽取失败：sessionId={}｜原因={}", session.sessionId(), e.getMessage());
        }
    }

    private void extract(String userId, String sessionId, boolean applyPrefilter) {
        if (userId == null || userId.isBlank() || sessionId == null || sessionId.isBlank()) {
            return;
        }
        List<DialogueTurn> turns = sessionActivityPort.recentDialogue(sessionId, DIALOGUE_LIMIT);
        if (turns == null || turns.isEmpty()) {
            return;
        }
        // 患者更正先处理：这是收回既有记忆，不是"自动记忆"的产出，不调模型、不占抽取配额；
        // 开关关闭时也要执行——否则患者说了"我没有糖尿病"，重新开启记忆后旧结论又活了。
        retractCorrectedBackgrounds(userId, turns);
        // 开关在每次抽取开始时只读一次（P1/P2 中途不再读）：中途切换不打断当前批次，下一批用新值。
        // 关闭时不调任何模型（关的是自动记忆，档案与旧记忆都不受影响）。
        if (!memorySettingService.isEnabled(userId)) {
            log.debug("自动记忆已关闭，跳过抽取：userId={} sessionId={}", userId, sessionId);
            return;
        }
        if (applyPrefilter && !shouldExtract(turns)) {
            log.debug("规则预筛未命中，跳过抽取：sessionId={}", sessionId);
            return;
        }
        int sessionMax = sysConfigService.getInt(SysConfigService.KEY_MEMORY_EXTRACT_SESSION_MAX,
                SysConfigService.DEFAULT_MEMORY_EXTRACT_SESSION_MAX);
        // 只在真要调模型时计数；原子条件更新，并发下不会超出上限。拆成两次调用不改变配额口径。
        if (!sessionActivityPort.tryIncrementExtractCount(sessionId, sessionMax)) {
            log.info("会话抽取次数已用尽（上限 {} 次），跳过：sessionId={}", sessionMax, sessionId);
            return;
        }

        String dialogue = dialogueText(turns);
        // 旧记忆快照在「患者更正收回」之后取一次：P2 提示词与 target 解析共用这一份，顺序不再重排。
        List<Memory> remembered = rememberedRows(userId);
        MemoryExtractionResult result;
        try {
            result = memoryExtractor.extract(dialogue);
        } catch (RuntimeException e) {
            // P1 失败不是「本轮没抽到」：整轮零写入（候选也不落），由这里兜住异常、不阻塞对话。
            log.warn("记忆抽取失败（本轮不写任何东西）：userId={} sessionId={}｜原因={}",
                    userId, sessionId, e.getMessage());
            markFailedQuietly(userId);
            return;
        }
        if (result == null) {
            return;
        }
        // 档案候选不受判重影响：先落候选，P2 失败也照常出现在「待确认」。
        profileCandidateService.recordCandidates(userId, result.candidates());
        // 字面预去重放在 P1 之后、构造 P2 待判清单之前：同批重复与「已生效旧记忆全等」都只留第一条。
        // P2 的 item 序号、分组偏移与落库分派必须共用这两份去重后的列表，否则编号会错位。
        List<PreferenceDraft> preferences = dedupePreferences(remembered, result.preferences());
        List<BackgroundDraft> backgrounds = dedupeBackgrounds(remembered, result.backgrounds());
        if (preferences.isEmpty() && backgrounds.isEmpty()) {
            log.info("本轮未抽到可落库的记忆（或与已生效记忆全等）：sessionId={}", sessionId);
            // P1 成功（含空结果）：上次失败已被一次成功抽取覆盖，清除提示标记
            clearFailedQuietly(userId);
            return;
        }

        List<DedupDecision> decisions;
        if (remembered.isEmpty()) {
            // 没有可比对象：不调 P2，全部按 new 落库。
            decisions = allNewDecisions(preferences.size() + backgrounds.size());
        } else {
            try {
                decisions = memoryExtractor.dedup(pendingItems(preferences, backgrounds),
                        existingMemories(remembered));
            } catch (RuntimeException e) {
                // P2 整次失败（调用失败 / 坏 JSON / 不可解析）：本批偏好与背景一条都不写。
                // 候选已在上方落表；配额已在调模型前消费，不退还。
                log.warn("记忆判重失败（本批偏好与背景不写入，档案候选已照常落表）："
                                + "userId={} sessionId={}｜原因={}", userId, sessionId, e.getMessage());
                markFailedQuietly(userId);
                return;
            }
        }
        savePreferences(userId, remembered, preferences, decisions);
        saveBackgrounds(userId, remembered, backgrounds, preferences.size(), decisions, dialogue);
        // 走到这里 = P1 成功且 P2 未整次失败：清除「上次记忆未更新」标记。
        // 单条结论非法 / CAS 未命中在落库层被跳过，不算失败，不在这里置位。
        clearFailedQuietly(userId);
    }

    /** 置失败标记：标记读写是旁路，失败只 WARN，绝不上抛、不影响对话 */
    private void markFailedQuietly(String userId) {
        try {
            memorySettingService.markExtractFailed(userId);
        } catch (RuntimeException e) {
            log.warn("记忆失败标记写入失败（不影响对话）：userId={}｜原因={}", userId, e.getMessage());
        }
    }

    /** 清失败标记：同上，读写失败只 WARN */
    private void clearFailedQuietly(String userId) {
        try {
            memorySettingService.clearExtractFailed(userId);
        } catch (RuntimeException e) {
            log.warn("记忆失败标记清除失败（不影响对话）：userId={}｜原因={}", userId, e.getMessage());
        }
    }

    /** P2 的待判清单：**偏好在前、背景在后**，序号只认这一份（与提示词渲染共用同一顺序）。 */
    private List<DedupItem> pendingItems(List<PreferenceDraft> preferences, List<BackgroundDraft> backgrounds) {
        List<DedupItem> items = new ArrayList<>();
        for (PreferenceDraft preference : preferences) {
            items.add(new DedupItem(MemoryType.PREFERENCE, preference.key(), preference.value()));
        }
        for (BackgroundDraft background : backgrounds) {
            items.add(new DedupItem(backgroundType(background), background.key(), background.value()));
        }
        return items;
    }

    /** 旧记忆为空时的合成结论：等价于 P2 对每条都判 new（不调模型的降级是明确的，不是故障）。 */
    private List<DedupDecision> allNewDecisions(int itemCount) {
        List<DedupDecision> decisions = new ArrayList<>();
        for (int i = 1; i <= itemCount; i++) {
            decisions.add(new DedupDecision(i, MemoryDedupAction.NEW, null));
        }
        return decisions;
    }

    /** 预筛只看最后一条患者消息（助手消息、追问不算患者的自我陈述） */
    private boolean shouldExtract(List<DialogueTurn> turns) {
        for (int i = turns.size() - 1; i >= 0; i--) {
            DialogueTurn turn = turns.get(i);
            if ("user".equals(turn.role()) && turn.content() != null) {
                return PREFILTER.matcher(turn.content()).find();
            }
        }
        return false;
    }

    /**
     * 患者明确更正/否认一条已有背景时，把那条标记失效。
     *
     * <p>为什么必须做：抽取侧的否定句过滤只会"不记这句"，**不会收回之前记对的那条**——
     * 患者说「说错了我没有2型糖尿病」之后，旧记忆仍然 active，换个会话继续拿它当背景。
     *
     * <p>落点是 **expired + validTo=今天**，不物理删除：控制面不再显示、召回不再注入，
     * 但审计行还在（`user_memory_log` 记一笔 delete），出了问题能查"当初从哪句记的"。
     */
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
                row.setStatus(MemoryStatus.EXPIRED);
                row.setValidTo(LocalDate.now());
                memoryMapper.updateById(row);
                vectorIndexer.delete(row.getId());
                memoryLogService.append(row.getId(), userId, MemoryOp.DELETE,
                        row.getMvalue(), null, MemoryActor.EXTRACT);
                log.info("患者更正了长期背景，已标记失效：userId={} memoryId={} value={}",
                        userId, row.getId(), row.getMvalue());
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

    /**
     * 取给模型判重用的旧记忆清单：**只取生效中的**，在「患者更正收回」之后取。
     *
     * <p>顺序很重要：更正那一步会把被否定的背景置 expired，先取旧清单就等于把患者刚放弃的说法
     * 又摆回模型面前。偏好与背景一起编号（模型不认 id，只认序号）。
     *
     * <p>取不到（DB 抖动）按空清单处理：判重退化成「全部 new」，仍是可用的降级——
     * 不能因为拿不到旧记忆就连抽取都不做。
     */
    private List<Memory> rememberedRows(String userId) {
        try {
            return activeMemories(userId, MemoryType.PREFERENCE,
                    MemoryType.BACKGROUND_HEALTH, MemoryType.BACKGROUND_OTHER);
        } catch (RuntimeException e) {
            log.warn("读取已记住的记忆失败，本轮判重按「全部新增」处理：userId={}｜原因={}",
                    userId, e.getMessage());
            return List.of();
        }
    }

    /** 送进提示词的形态（模型只认序号 + 键 + 值，不认 id） */
    private List<ExistingMemory> existingMemories(List<Memory> rows) {
        List<ExistingMemory> items = new ArrayList<>();
        for (Memory row : rows) {
            items.add(new ExistingMemory(row.getType(), row.getMkey(), row.getMvalue()));
        }
        return items;
    }

    // ---------------- 偏好 ----------------

    /**
     * 偏好落库：按 P2 结论分派——{@code new} 插入、{@code update} 原地改旧行、{@code skip} 零写入。
     *
     * <p><b>只做分派，不再做「全等去重」</b>：字面重复已在 P1 之后、构造 P2 清单之前剔除
     * （见 {@link #dedupePreferences}），这里收到的 {@code drafts} 就是 P2 判过的那一份。
     * 一条是「已经说过」还是「改口」由 P2 判断，两层防线分工明确；此处再删条目会让序号与结论错位。
     *
     * <p><b>update 失败（CAS 未命中）就跳过</b>：不覆盖、不复活、也不降级为新增。
     * 满额合并（{@code memory-merge}）只接收 {@code new} 放行的草稿，仍是兜底。
     *
     * @param remembered **送进 P2 提示词的那份清单**（同一个顺序）——target 的序号就是它的下标
     * @param decisions  P2 结论（item 按「偏好在前、背景在后」的总清单编号）
     */
    private void savePreferences(String userId, List<Memory> remembered, List<PreferenceDraft> drafts,
                                 List<DedupDecision> decisions) {
        if (drafts == null || drafts.isEmpty()) {
            return;
        }
        try {
            MemoryDedupPlanner.Plan<PreferenceDraft> plan =
                    MemoryDedupPlanner.plan(drafts, 0, decisions, remembered);
            for (MemoryDedupPlanner.Update<PreferenceDraft> update : plan.updates()) {
                // 返回 false = CAS 未命中或写库失败：跳过该条（不新增、不写审计）
                applyPreferenceUpdate(userId, update);
            }
            List<PreferenceDraft> toInsert = new ArrayList<>(plan.news());
            if (toInsert.isEmpty()) {
                return;
            }
            List<Memory> existing = filterType(remembered, MemoryType.PREFERENCE);
            int max = preferenceMax();
            if (existing.size() + toInsert.size() <= max) {
                for (PreferenceDraft draft : toInsert) {
                    Memory saved = insert(userId, MemoryType.PREFERENCE, draft.key(), draft.value(),
                            draft.quote(), draft.confidence(), null);
                    audit(saved, userId, MemoryOp.ADD, null, draft.value());
                }
                return;
            }
            mergePreferences(userId, existing, toInsert, max);
        } catch (RuntimeException e) {
            log.warn("偏好落库失败（丢弃本批）：userId={}｜原因={}", userId, e.getMessage());
        }
    }

    /**
     * 偏好全等去重：与**已有的生效偏好**全等、以及同一批里重复的，都只留第一条。
     *
     * <p>它挡的是「同一句话被说两遍」（模型在同次输出里重复），与 P2 的语义判重是两件事：
     * 前者是字面重复，后者是「说过 / 改口 / 已覆盖」的语义结论。两层都保留——
     * 模型 P2 漏判时这里仍能挡住最明显的重复；旧记忆为空、根本不调 P2 时也靠它。
     *
     * <p>调用点固定在 P1 之后、构造 P2 待判清单之前：去重后的列表就是后续编号与落库的唯一依据。
     */
    private List<PreferenceDraft> dedupePreferences(List<Memory> remembered, List<PreferenceDraft> drafts) {
        Set<String> seen = new HashSet<>();
        for (Memory row : filterType(remembered, MemoryType.PREFERENCE)) {
            seen.add(key(row.getMkey(), row.getMvalue()));
        }
        List<PreferenceDraft> fresh = new ArrayList<>();
        if (drafts == null) {
            return fresh;
        }
        for (PreferenceDraft draft : drafts) {
            if (seen.add(key(draft.key(), draft.value()))) {
                fresh.add(draft);
            }
        }
        return fresh;
    }

    /**
     * 原地改一条偏好：id 不变，只改值 / 原话 / 置信度 / 观察时间。
     *
     * <p><b>用 {@code LambdaUpdateWrapper} 显式列字段，不用 {@code updateById}</b>：后者会把整份实体
     * 写回去，手上这份是判重时取的旧快照，会把别的列（例如同批前一条刚改过的值）覆盖掉。
     *
     * <p><b>偏好不碰 retrieval_text</b>：偏好永远全量注入、不向量化，刷它是给一个不会被用到的派生列做无用功
     * （背景那边必须刷）。
     *
     * @return 是否改成功；false ⇒ 调用方跳过该条（不降级为新增）
     */
    private boolean applyPreferenceUpdate(String userId, MemoryDedupPlanner.Update<PreferenceDraft> update) {
        Memory row = update.row();
        PreferenceDraft draft = update.draft();
        String oldValue = row.getMvalue();
        LocalDateTime now = LocalDateTime.now();
        int affected;
        try {
            var wrapper = Wrappers.<Memory>lambdaUpdate()
                    .set(Memory::getMkey, draft.key())
                    .set(Memory::getMvalue, draft.value())
                    .set(Memory::getSourceQuote, draft.quote())
                    .set(Memory::getConfidence, draft.confidence())
                    .set(Memory::getObservedAt, now)
                    .set(Memory::getUpdatedAt, now)
                    .eq(Memory::getId, row.getId())
                    .eq(Memory::getUserId, userId)
                    .eq(Memory::getStatus, MemoryStatus.ACTIVE);
            // CAS：快照旧值必须仍是落笔时的值（至少 mvalue）；快照更新时间为空时用 isNull，不能生成 = null
            if (oldValue == null) {
                wrapper.isNull(Memory::getMvalue);
            } else {
                wrapper.eq(Memory::getMvalue, oldValue);
            }
            if (row.getUpdatedAt() == null) {
                wrapper.isNull(Memory::getUpdatedAt);
            } else {
                wrapper.eq(Memory::getUpdatedAt, row.getUpdatedAt());
            }
            affected = memoryMapper.update(null, wrapper);
        } catch (RuntimeException e) {
            log.warn("偏好原地更新失败，跳过本条（不新增、不写审计）：userId={} memoryId={}｜原因={}",
                    userId, row.getId(), e.getMessage());
            return false;
        }
        // CAS 命中 0 行 = 目标已被删除 / 收回 / 手动改值 / 并发改值：
        // 本条跳过，不覆盖、不复活、不新增、不写审计（spec「失败与冲突一律不写」）。
        if (affected <= 0) {
            log.warn("偏好原地更新 CAS 未命中（目标可能已失效或被改值），跳过本条：userId={} memoryId={}",
                    userId, row.getId());
            return false;
        }
        // 快照跟着改：同批后续步骤与合并输入读到的都该是新值
        row.setMkey(draft.key());
        row.setMvalue(draft.value());
        row.setSourceQuote(draft.quote());
        row.setConfidence(draft.confidence());
        row.setObservedAt(now);
        row.setUpdatedAt(now);
        auditUpdate(row.getId(), userId, oldValue, draft.value());
        log.info("偏好已按新说法原地更新：userId={} memoryId={} {} → {}",
                userId, row.getId(), oldValue, draft.value());
        return true;
    }

    private List<Memory> filterType(List<Memory> rows, MemoryType type) {
        List<Memory> matched = new ArrayList<>();
        if (rows == null) {
            return matched;
        }
        for (Memory row : rows) {
            if (row.getType() == type) {
                matched.add(row);
            }
        }
        return matched;
    }

    /**
     * 偏好满额：调一次合并提示词，用合并结果替换旧偏好。
     *
     * <p>失败兜底：**丢弃本批新偏好、保留旧偏好**——合并是整理，不是拿旧数据冒险的场合。
     * 先插入合并结果再删旧行：插入失败时旧偏好仍在，不会因为一次模型抖动把患者的记忆清空。
     */
    private void mergePreferences(String userId, List<Memory> existing,
                                  List<PreferenceDraft> fresh, int max) {
        List<MergedPreference> merged;
        try {
            merged = memoryExtractor.merge(itemsOf(existing), itemsOfDrafts(fresh));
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
        // 合并结果已写入后再清旧行：审计逐条留痕，谁被合并掉了可追溯
        for (Memory old : existing) {
            memoryMapper.deleteById(old.getId());
            memoryLogService.append(old.getId(), userId, MemoryOp.MERGE,
                    old.getMvalue(), mergedSummary, MemoryActor.EXTRACT);
        }
        log.info("偏好已合并：旧 {} 条 + 新 {} 条 → {} 条", existing.size(), fresh.size(), merged.size());
    }

    // ---------------- 稳定背景 ----------------

    /**
     * 稳定背景落库：与偏好同一套 P2 结论分派——{@code new} 插入、{@code update} 原地改旧行、
     * {@code skip} 零写入。分派器与偏好共用一个，不为背景另写一套。
     *
     * <p><b>与偏好唯一的差别在 update 的副作用</b>：背景要维护向量一致性——改值时同步刷新
     * {@code retrieval_text} / {@code updated_at} 并重算向量（见 {@link #applyBackgroundUpdate}）；
     * 偏好永远全量注入、不向量化，没有这一步。
     *
     * <p><b>满额只看「真正要新增」的条数</b>：{@code update} 不增条数、{@code skip} 完全不算。
     * 否则患者满 10 条时，一次「补充细节」（旧说法 → 更完整的说法）会被满额逻辑误杀——
     * 而那恰恰是判重最该生效的场景。
     *
     * @param remembered **送进 P2 提示词的那份清单**（同一个顺序）——target 的序号就是它的下标
     * @param itemOffset 本组第一条草稿在待判总清单里的起始下标（= 偏好条数）
     */
    private void saveBackgrounds(String userId, List<Memory> remembered, List<BackgroundDraft> drafts,
                                 int itemOffset, List<DedupDecision> decisions, String dialogue) {
        if (drafts == null || drafts.isEmpty()) {
            return;
        }
        try {
            MemoryDedupPlanner.Plan<BackgroundDraft> plan =
                    MemoryDedupPlanner.plan(drafts, itemOffset, decisions, remembered);
            for (MemoryDedupPlanner.Update<BackgroundDraft> update : plan.updates()) {
                // 返回 false = CAS 未命中或写库失败：跳过该条（不新增、不动向量、不写审计）
                applyBackgroundUpdate(userId, update, dialogue);
            }
            List<BackgroundDraft> toInsert = new ArrayList<>(plan.news());
            if (toInsert.isEmpty()) {
                // 本批全是 update / skip：条数没变，不必走满额判断（满额时也要放行改口）
                return;
            }
            int max = backgroundMax();
            int existingCount = backgroundRows(remembered).size();
            if (existingCount + toInsert.size() > max) {
                log.warn("稳定背景已满（{} + {} > {}），保留旧背景、丢弃本批新增；页面会提示患者整理",
                        existingCount, toInsert.size(), max);
                return;
            }
            for (BackgroundDraft draft : toInsert) {
                Memory saved = insert(userId, backgroundType(draft), draft.key(), draft.value(),
                        draft.quote(), draft.confidence(), draft.validTo());
                audit(saved, userId, MemoryOp.ADD, null, draft.value());
                // 稳定背景需要向量才能被按需召回；写入失败由 indexer 降级（WARN + 回填任务补），
                // 抽取本身已在线程池里，这里同步调用即可，不再多包一层异步。
                vectorIndexer.index(saved);
                // 落库成功后再异步生成检索扩展文本：先写 mvalue 保证召回不回退，
                // 扩写成功才覆盖 retrieval_text。上下文只用来理解患者怎么表达，不据此新增事实。
                memoryEnricher.scheduleAfterExtract(userId, saved.getId(), draft.key(), draft.value(),
                        draft.quote(), dialogue);
            }
            log.info("稳定背景已写入 {} 条：userId={}", toInsert.size(), userId);
        } catch (RuntimeException e) {
            log.warn("稳定背景落库失败（丢弃本批）：userId={}｜原因={}", userId, e.getMessage());
        }
    }

    /**
     * 背景全等去重：与**已有的生效背景**全等、以及同一批里重复的，都只留第一条。
     *
     * <p>键按 {@code type + key + value} 归一：同一条事实抽成 {@code health} 还是 {@code other}
     * 是两种分类，不能当成同一条；只有三项都相同才算字面重复。
     * 与 {@link #dedupePreferences} 一样固定在 P1 之后、构造 P2 待判清单之前。
     */
    private List<BackgroundDraft> dedupeBackgrounds(List<Memory> remembered, List<BackgroundDraft> drafts) {
        Set<String> seen = new HashSet<>();
        for (Memory row : backgroundRows(remembered)) {
            seen.add(typedKey(row.getType().getCode(), row.getMkey(), row.getMvalue()));
        }
        List<BackgroundDraft> fresh = new ArrayList<>();
        if (drafts == null) {
            return fresh;
        }
        for (BackgroundDraft draft : drafts) {
            if (seen.add(typedKey(backgroundType(draft).getCode(), draft.key(), draft.value()))) {
                fresh.add(draft);
            }
        }
        return fresh;
    }

    /** 草稿的 type 归一：只有 {@code other} 落 background_other，其余按 background_health（与解析层同口径） */
    private MemoryType backgroundType(BackgroundDraft draft) {
        return "other".equalsIgnoreCase(draft.type())
                ? MemoryType.BACKGROUND_OTHER : MemoryType.BACKGROUND_HEALTH;
    }

    /** 背景两类都算：复用 {@link #filterType}，不另写一份过滤循环 */
    private List<Memory> backgroundRows(List<Memory> remembered) {
        List<Memory> matched = filterType(remembered, MemoryType.BACKGROUND_HEALTH);
        matched.addAll(filterType(remembered, MemoryType.BACKGROUND_OTHER));
        return matched;
    }

    /**
     * 原地改一条稳定背景：id 不变，改键 / 值 / 原话 / 置信度 / 观察时间，并**同步向量**。
     *
     * <p><b>为什么这条比偏好多一步</b>：背景的 embedding 文本是 {@code retrieval_text}，
     * 值变了却只改 {@code mvalue}，重算出来的向量仍指向旧说法——召回继续拿旧文本把他引到旧结论。
     * 顺序是：
     * <ol>
     *   <li>MySQL 一条 UPDATE 写全内容列 + {@code retrieval_text} + {@code updated_at}（事实源先落定）；</li>
     *   <li>审计 {@code update}（old→new，actor=extract）；</li>
     *   <li>刷新内存快照后重算向量——与患者手动编辑共用
     *       {@link MemoryVectorIndexer#refreshBackgroundValue}，不写第二份实现。</li>
     * </ol>
     * 向量写失败不上抛（旁路）：MySQL 的 {@code updated_at} 已比向量行新，
     * {@code MemoryVectorBackfillJob.needsIndex()} 下一轮会按它补上。
     *
     * <p><b>用 {@code LambdaUpdateWrapper} 显式列字段，不用 {@code updateById}</b>：手上这份是判重时
     * 取的旧快照，整实体回写会把它没读到的列覆盖掉。
     *
     * <p>字段集不含 {@code valid_to} / {@code status} / {@code type}：改口改的是「这件事是什么」，
     * 不是它的有效期与分类——到期背景走插入路径、患者更正走 retract 路径，各自有归属。
     *
     * @return 是否改成功；false ⇒ 调用方跳过该条（不降级为新增、不动向量、不写审计）
     */
    private boolean applyBackgroundUpdate(String userId, MemoryDedupPlanner.Update<BackgroundDraft> update,
                                          String dialogue) {
        Memory row = update.row();
        BackgroundDraft draft = update.draft();
        String oldValue = row.getMvalue();
        LocalDateTime now = LocalDateTime.now();
        int affected;
        try {
            var wrapper = Wrappers.<Memory>lambdaUpdate()
                    .set(Memory::getMkey, draft.key())
                    .set(Memory::getMvalue, draft.value())
                    .set(Memory::getSourceQuote, draft.quote())
                    .set(Memory::getConfidence, draft.confidence())
                    .set(Memory::getObservedAt, now)
                    .set(Memory::getUpdatedAt, now)
                    // 先回退成新值：扩写由落库后的 MemoryEnricher 异步补，成功才覆盖
                    .set(Memory::getRetrievalText, draft.value())
                    .eq(Memory::getId, row.getId())
                    .eq(Memory::getUserId, userId)
                    .eq(Memory::getStatus, MemoryStatus.ACTIVE);
            // CAS：快照旧值必须仍是落笔时的值（至少 mvalue）；快照更新时间为空时用 isNull，不能生成 = null
            if (oldValue == null) {
                wrapper.isNull(Memory::getMvalue);
            } else {
                wrapper.eq(Memory::getMvalue, oldValue);
            }
            if (row.getUpdatedAt() == null) {
                wrapper.isNull(Memory::getUpdatedAt);
            } else {
                wrapper.eq(Memory::getUpdatedAt, row.getUpdatedAt());
            }
            affected = memoryMapper.update(null, wrapper);
        } catch (RuntimeException e) {
            log.warn("稳定背景原地更新失败，跳过本条（不新增、不动向量、不写审计）："
                    + "userId={} memoryId={}｜原因={}", userId, row.getId(), e.getMessage());
            return false;
        }
        // CAS 命中 0 行 = 目标已被删除 / 收回 / 手动改值 / 并发改值：本条跳过，不覆盖、不复活、不新增
        if (affected <= 0) {
            log.warn("稳定背景原地更新 CAS 未命中（目标可能已失效或被改值），跳过本条：userId={} memoryId={}",
                    userId, row.getId());
            return false;
        }
        // 快照跟着改：同批后续步骤与应用内缓存读到的都该是新值
        row.setMkey(draft.key());
        row.setMvalue(draft.value());
        row.setSourceQuote(draft.quote());
        row.setConfidence(draft.confidence());
        row.setObservedAt(now);
        row.setUpdatedAt(now);
        auditUpdate(row.getId(), userId, oldValue, draft.value());
        // 向量重算是旁路：MySQL 已写成新值，这里失败只 WARN，回填任务会按 updated_at 补
        try {
            vectorIndexer.refreshBackgroundValue(row, draft.value(), now);
        } catch (RuntimeException e) {
            log.warn("稳定背景向量刷新失败（记忆本身已更新，回填任务会补）：userId={} memoryId={}｜原因={}",
                    userId, row.getId(), e.getMessage());
        }
        // 改口后异步补扩写：先写新值保证向量不指向旧说法，扩写成功再覆盖 retrieval_text
        memoryEnricher.scheduleAfterExtract(userId, row.getId(), draft.key(), draft.value(),
                draft.quote(), dialogue);
        log.info("稳定背景已按新说法原地更新：userId={} memoryId={} {} → {}",
                userId, row.getId(), oldValue, draft.value());
        return true;
    }

    // ---------------- 公共落库 ----------------

    private Memory insert(String userId, MemoryType type, String key, String value, String quote,
                          BigDecimal confidence, LocalDate validTo) {
        LocalDateTime now = LocalDateTime.now();
        Memory memory = new Memory();
        memory.setUserId(userId);
        memory.setType(type);
        memory.setMkey(key);
        memory.setMvalue(value);
        // retrieval_text 先与 value 同值（召回行为与没有扩写时一致）；
        // 背景落库后由 MemoryEnricher 异步补真正的扩展文本，成功才覆盖
        memory.setRetrievalText(value);
        memory.setSourceQuote(quote);
        memory.setConfidence(confidence);
        memory.setObservedAt(now);
        memory.setValidTo(validTo);
        memory.setStatus(validTo != null && validTo.isBefore(LocalDate.now())
                ? MemoryStatus.EXPIRED : MemoryStatus.ACTIVE);
        memoryMapper.insert(memory);
        return memory;
    }

    /**
     * 原地更新的审计：**刻意独立于 UPDATE 的成败判定**。
     *
     * <p>审计写失败只 WARN——它不能让调用方把「已经改成功的行」当成没改成而降级为新增，
     * 那会造成同一事实两行（一条旧的已改、一条新插入）。审计丢了是可追溯性问题，
     * 重复落库是患者可见的数据错误，后者更重。
     */
    private void auditUpdate(String memoryId, String userId, String oldValue, String newValue) {
        try {
            memoryLogService.append(memoryId, userId, MemoryOp.UPDATE, oldValue, newValue, MemoryActor.EXTRACT);
        } catch (RuntimeException e) {
            log.warn("记忆更新审计写入失败（更新本身已生效，不回滚、不重复落库）：userId={} memoryId={} op=update｜原因={}",
                    userId, memoryId, e.getMessage());
        }
    }

    /** 审计必须挂在真实 id 上：insert 已由 MyBatis-Plus 回填 id，缺失只可能是 mock/异常路径 */
    private void audit(Memory saved, String userId, MemoryOp op, String oldValue, String newValue) {
        if (saved == null || saved.getId() == null) {
            log.warn("记忆已写入但 id 缺失，跳过审计日志：userId={} op={} value={}",
                    userId, op, newValue);
            return;
        }
        memoryLogService.append(saved.getId(), userId, op, oldValue, newValue, MemoryActor.EXTRACT);
    }

    private List<Memory> activeMemories(String userId, MemoryType... types) {
        List<Memory> rows = memoryMapper.selectList(Wrappers.<Memory>lambdaQuery()
                .eq(Memory::getUserId, userId)
                .in(Memory::getType, List.of(types))
                .eq(Memory::getStatus, MemoryStatus.ACTIVE)
                .orderByDesc(Memory::getObservedAt));
        return rows == null ? List.of() : rows;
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

    /** 合并只需「键 + 值」：旧偏好带上自己的 key，模型不必凭空编一个新键 */
    private List<PreferenceItem> itemsOf(List<Memory> rows) {
        return rows.stream().map(row -> new PreferenceItem(row.getMkey(), row.getMvalue())).toList();
    }

    private List<PreferenceItem> itemsOfDrafts(List<PreferenceDraft> drafts) {
        return drafts.stream().map(draft -> new PreferenceItem(draft.key(), draft.value())).toList();
    }

    /**
     * 合并结果的一条该挂谁的原话。
     *
     * <p>顺序是「**新原话优先**，其次旧原话，最后才是旧原话串联」：合并后的值若是本批新说法的改写，
     * 依据就该是患者刚说的那句；只在旧行里找（原先的行为）会把一条改口挂到**改口前**的原话上——
     * 「我记住的」里看到的出处与值互相矛盾，患者据此无法判断系统到底记住了什么。
     *
     * <p>仍保留「值全等才算对上」这条保守规则：对不上任何一条（模型自己揉出来的新说法）时，
     * 串起旧原话，至少还能追到这批记忆从哪来。
     */
    private String bestQuote(String value, List<Memory> existing, List<PreferenceDraft> fresh) {
        for (PreferenceDraft draft : fresh) {
            if (value.equals(draft.value()) && draft.quote() != null && !draft.quote().isBlank()) {
                return draft.quote();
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

    private BigDecimal bestConfidence(String value, List<Memory> existing, List<PreferenceDraft> fresh) {
        BigDecimal best = null;
        for (Memory row : existing) {
            if (value.equals(row.getMvalue())) {
                best = max(best, row.getConfidence());
            }
        }
        for (PreferenceDraft draft : fresh) {
            if (value.equals(draft.value())) {
                best = max(best, draft.confidence());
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

    /** 字面去重键：NUL 分隔，避免「ab + c」与「a + bc」拼成同一个键 */
    private String key(String mkey, String mvalue) {
        return mkey + '\u0000' + mvalue;
    }

    /** 背景的去重键还要带 type（health / other 是不同分类） */
    private String typedKey(String type, String mkey, String mvalue) {
        return type + '\u0000' + key(mkey, mvalue);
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
