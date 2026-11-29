package com.guide.memory.service;

import com.guide.auth.service.MemorySettingService;
import com.guide.auth.service.SysConfigService;
import com.guide.common.event.TurnCompletedEvent;
import com.guide.common.port.SessionActivityPort;
import com.guide.common.port.SessionActivityPort.DialogueTurn;
import com.guide.common.port.SessionActivityPort.IdleSession;
import com.guide.memory.MpTableInfoTestSupport;
import com.guide.memory.dto.MemoryExtractionResult;
import com.guide.memory.dto.MemoryExtractionResult.BackgroundDraft;
import com.guide.memory.dto.MemoryExtractionResult.PreferenceDraft;
import com.guide.memory.dto.MemoryExtractionResult.ProfileCandidateDraft;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 两步抽取编排（service 层）：开关、规则预筛、配额、P1 → P2 → 落库、CAS、失败与跳过语义。
 *
 * <p><b>主缝</b>：本类是工单 02 的最高缝——模型侧（{@link MemoryExtractor}）在外层 mock，
 * 这里只钉「什么时候调 P1 / P2、收到什么清单、写哪些行、跳过哪些条」。
 * 解析、校验、纯函数分派各有自己的测试类，不在这里重复。
 */
class MemoryExtractionServiceTest {

    private static final String USER = "u1";
    private static final String SESSION = "s1";

    private MemorySettingService memorySettingService;
    private SessionActivityPort sessionActivityPort;
    private MemoryExtractor memoryExtractor;
    private MemoryMapper memoryMapper;
    private MemoryLogService memoryLogService;
    private SysConfigService sysConfigService;
    private MemoryVectorIndexer vectorIndexer;
    private ProfileCandidateService profileCandidateService;
    private MemoryEnricher memoryEnricher;
    private MemoryExtractionService service;
    private final AtomicInteger idSeq = new AtomicInteger();

    /** LambdaUpdateWrapper 的 set 会立即解析列名：纯单测里得先手工建 TableInfo 缓存 */
    @BeforeAll
    static void initTableInfo() {
        MpTableInfoTestSupport.init(Memory.class);
    }

    @BeforeEach
    void setUp() {
        memorySettingService = mock(MemorySettingService.class);
        sessionActivityPort = mock(SessionActivityPort.class);
        memoryExtractor = mock(MemoryExtractor.class);
        memoryMapper = mock(MemoryMapper.class);
        memoryLogService = mock(MemoryLogService.class);
        sysConfigService = mock(SysConfigService.class);
        vectorIndexer = mock(MemoryVectorIndexer.class);
        profileCandidateService = mock(ProfileCandidateService.class);
        memoryEnricher = mock(MemoryEnricher.class);
        service = new MemoryExtractionService(memorySettingService, sessionActivityPort, memoryExtractor,
                memoryMapper, memoryLogService, sysConfigService, vectorIndexer, profileCandidateService,
                memoryEnricher);

        when(memorySettingService.isEnabled(USER)).thenReturn(true);
        when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                .thenReturn(List.of(
                        new DialogueTurn("user", "我有2型糖尿病，希望你讲慢一点", LocalDateTime.now()),
                        new DialogueTurn("ai", "请说说哪里不舒服", LocalDateTime.now())));
        when(sessionActivityPort.tryIncrementExtractCount(SESSION, 3)).thenReturn(true);
        when(sysConfigService.getInt(SysConfigService.KEY_MEMORY_EXTRACT_SESSION_MAX,
                SysConfigService.DEFAULT_MEMORY_EXTRACT_SESSION_MAX)).thenReturn(3);
        when(sysConfigService.getInt(SysConfigService.KEY_MEMORY_PREFERENCE_MAX,
                SysConfigService.DEFAULT_MEMORY_PREFERENCE_MAX)).thenReturn(5);
        when(sysConfigService.getInt(SysConfigService.KEY_MEMORY_BACKGROUND_MAX,
                SysConfigService.DEFAULT_MEMORY_BACKGROUND_MAX)).thenReturn(10);
        when(memoryMapper.insert(any(Memory.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, Memory.class).setId("m" + idSeq.incrementAndGet());
            return 1;
        });
        // 默认视为 CAS 命中并改了一行；「命中 0 行」由专门用例覆盖
        when(memoryMapper.update(any(), any())).thenReturn(1);
        when(memoryMapper.selectList(any())).thenReturn(List.of());
        when(memoryExtractor.extract(anyString())).thenReturn(MemoryExtractionResult.empty());
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of());
    }

    // ---------------- P1 / P2 跳过条件 ----------------

    @Test
    @DisplayName("P1 空结果：不调 P2、零写入")
    void extractEmptyResultSkipsP2() {
        when(memoryExtractor.extract(anyString())).thenReturn(MemoryExtractionResult.empty());

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryExtractor, never()).dedup(anyList(), anyList());
        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).update(any(), any());
        verify(profileCandidateService).recordCandidates(USER, List.of());
    }

    @Test
    @DisplayName("只有档案候选：不调 P2，候选照常落表，不写记忆")
    void onlyCandidatesSkipsP2() {
        ProfileCandidateDraft candidate = new ProfileCandidateDraft(
                "allergy", "青霉素", null, "我青霉素过敏", new BigDecimal("0.95"));
        when(memoryExtractor.extract(anyString())).thenReturn(
                new MemoryExtractionResult(List.of(), List.of(), List.of(candidate)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryExtractor, never()).dedup(anyList(), anyList());
        verify(profileCandidateService).recordCandidates(USER, List.of(candidate));
        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("有偏好/背景但生效旧记忆为空：不调 P2，全部按 new 落库")
    void emptyOldMemoriesInsertAllAsNew() {
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("回答方式", "讲慢一点", "我希望你讲慢一点", "0.9")),
                List.of(background("慢病", "2型糖尿病", "health", "我有2型糖尿病", "0.9", null))));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryExtractor, never()).dedup(anyList(), anyList());
        ArgumentCaptor<Memory> inserted = ArgumentCaptor.forClass(Memory.class);
        verify(memoryMapper, times(2)).insert(inserted.capture());
        assertThat(inserted.getAllValues()).extracting(Memory::getType)
                .containsExactly(MemoryType.PREFERENCE, MemoryType.BACKGROUND_HEALTH);
        verify(memoryLogService).append("m1", USER, MemoryOp.ADD, null, "讲慢一点", MemoryActor.EXTRACT);
        verify(memoryLogService).append("m2", USER, MemoryOp.ADD, null, "2型糖尿病", MemoryActor.EXTRACT);
    }

    // ---------------- 字面预去重（P1 之后、P2 之前） ----------------

    @Test
    @DisplayName("旧记忆为空且同批两条偏好完全相同：字面去重只留一条，只插入一行")
    void literalDedupeSameBatchWithNoOldMemoriesInsertsOnce() {
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("回答方式", "讲慢一点", "我希望你讲慢一点", "0.9"),
                        pref("回答方式", "讲慢一点", "我希望你讲慢一点", "0.9")), List.of()));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        // 旧记忆为空本来就不调 P2；同批重复仍只落一条
        verify(memoryExtractor, never()).dedup(anyList(), anyList());
        ArgumentCaptor<Memory> inserted = ArgumentCaptor.forClass(Memory.class);
        verify(memoryMapper, times(1)).insert(inserted.capture());
        assertThat(inserted.getValue().getMvalue()).isEqualTo("讲慢一点");
        verify(memoryLogService, times(1)).append("m1", USER, MemoryOp.ADD, null,
                "讲慢一点", MemoryActor.EXTRACT);
    }

    @Test
    @DisplayName("新抽到的偏好与生效旧偏好全等：字面去重后为空，零写入且不调 P2")
    void literalDedupeDropsPreferenceEqualToActiveOldOneWithoutP2() {
        Memory old = existing("p0", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("回答方式", "讲慢一点", "我希望你讲慢一点", "0.9")), List.of()));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        // 全等重复在字面层就消掉了，不必交给 P2 判 skip
        verify(memoryExtractor, never()).dedup(anyList(), anyList());
        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).update(any(), any());
        verify(memoryLogService, never()).append(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("同批重复去重后：P2 只收到去重后的条目，item 序号按去重清单正确落库")
    void dedupeShrinksP2ItemsAndKeepsItemIndexAligned() {
        Memory oldPref = existing("p0", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        Memory oldBackground = existing("b0", MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(oldPref, oldBackground));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                // 同批两条完全相同的偏好 → 去重后只剩 1 条
                List.of(pref("称呼", "叫我老王", "叫我老王就行", "0.9"),
                        pref("称呼", "叫我老王", "叫我老王就行", "0.9")),
                List.of(background("慢病", "2型糖尿病，控制良好", "health",
                        "2型糖尿病，控制良好", "0.9", null))));
        // 去重后总清单应只有 2 条：item1=偏好 new、item2=背景 update target2（旧背景）
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.NEW, null),
                decision(2, MemoryDedupAction.UPDATE, 2)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DedupItem>> items = ArgumentCaptor.forClass(List.class);
        verify(memoryExtractor).dedup(items.capture(), anyList());
        // P2 收到的是去重后的条数（2 条，不是原始 3 条）
        assertThat(items.getValue()).containsExactly(
                new DedupItem(MemoryType.PREFERENCE, "称呼", "叫我老王"),
                new DedupItem(MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病，控制良好"));

        // item1=new → 只插入一条；item2 的偏移按去重后的偏好条数(1)算，正确命中旧背景并原地更新
        ArgumentCaptor<Memory> inserted = ArgumentCaptor.forClass(Memory.class);
        verify(memoryMapper, times(1)).insert(inserted.capture());
        assertThat(inserted.getValue().getMvalue()).isEqualTo("叫我老王");
        verify(memoryMapper, times(1)).update(any(), any());
        verify(memoryLogService).append("b0", USER, MemoryOp.UPDATE,
                "2型糖尿病", "2型糖尿病，控制良好", MemoryActor.EXTRACT);
    }

    // ---------------- P2 输入与分派 ----------------

    @Test
    @DisplayName("P2 收到的清单：偏好在前、背景在后；旧清单与生产快照同一顺序；new/update/skip 分派正确")
    void p2ReceivesOrderedItemsAndDispatches() {
        Memory oldPref = existing("p0", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        Memory oldBackground = existing("b0", MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(oldPref, oldBackground));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "正常语速", "正常语速就行", "0.9")),
                List.of(background("慢病", "2型糖尿病，控制良好", "health", "2型糖尿病，控制良好", "0.9", null),
                        background("睡眠", "长期夜班", "other", "我一直上夜班", "0.9", null))));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.NEW, null),
                decision(2, MemoryDedupAction.UPDATE, 2),
                decision(3, MemoryDedupAction.SKIP, null)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DedupItem>> items = ArgumentCaptor.forClass(List.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ExistingMemory>> remembered = ArgumentCaptor.forClass(List.class);
        verify(memoryExtractor).dedup(items.capture(), remembered.capture());

        // 待判清单顺序固定：偏好在前、背景在后
        assertThat(items.getValue()).containsExactly(
                new DedupItem(MemoryType.PREFERENCE, "语速", "正常语速"),
                new DedupItem(MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病，控制良好"),
                new DedupItem(MemoryType.BACKGROUND_OTHER, "睡眠", "长期夜班"));
        // 旧清单就是患者更正之后取的那一份，顺序不变（target 序号按它算）
        assertThat(remembered.getValue()).containsExactly(
                new ExistingMemory(MemoryType.PREFERENCE, "回答方式", "讲慢一点"),
                new ExistingMemory(MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病"));

        // item1=new → 插入；item2=update target2 → 原地改旧背景；item3=skip → 零写入
        ArgumentCaptor<Memory> inserted = ArgumentCaptor.forClass(Memory.class);
        verify(memoryMapper, times(1)).insert(inserted.capture());
        assertThat(inserted.getValue().getMvalue()).isEqualTo("正常语速");
        verify(memoryLogService).append(inserted.getValue().getId(), USER, MemoryOp.ADD, null,
                "正常语速", MemoryActor.EXTRACT);

        verify(memoryLogService).append("b0", USER, MemoryOp.UPDATE,
                "2型糖尿病", "2型糖尿病，控制良好", MemoryActor.EXTRACT);
        verify(vectorIndexer).refreshBackgroundValue(eq(oldBackground), eq("2型糖尿病，控制良好"),
                any(LocalDateTime.class));
        // item3=skip：只在一条 insert 里，没有「长期夜班」的新行
        assertThat(inserted.getAllValues()).hasSize(1);
    }

    @Test
    @DisplayName("P2 返回空 decisions（可解析结果）：本批零写入、不置失败标记（单条跳过口径，不是整次失败）")
    void emptyDecisionsWriteNothingAndAreNotFailure() {
        Memory old = existing("p0", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "正常语速", "正常语速就行", "0.9")),
                List.of(background("慢病", "2型糖尿病", "health", "我有2型糖尿病", "0.9", null))));
        // 空数组是合法可解析输出：模型没给任何结论 → 每条按「单条跳过」处理，不补 new、不算整次失败
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of());

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).update(any(), any());
        verify(memoryLogService, never()).append(any(), any(), any(), any(), any(), any());
        verify(memorySettingService).clearExtractFailed(USER);
        verify(memorySettingService, never()).markExtractFailed(USER);
    }

    @Test
    @DisplayName("已过 valid_to 的旧背景不算生效：不进 P2 清单、不挡字面去重；同值新草稿按 new 插入")
    void expiredByValidToOldBackgroundIsNotEffective() {
        Memory expired = existing("b0", MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病", "0.8");
        // 到期不改 status：插入时 valid_to 在未来，之后自然过期，行仍是 active
        expired.setValidTo(LocalDate.now().minusDays(1));
        when(memoryMapper.selectList(any())).thenReturn(List.of(expired));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(), List.of(background("慢病", "2型糖尿病", "health", "我有2型糖尿病", "0.9", null))));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        // 已过 valid_to 的旧背景不进 remembered ⇒ 没有可比对象，不调 P2
        verify(memoryExtractor, never()).dedup(anyList(), anyList());
        // 同值新草稿不被字面去重误判成「已经记住」：按 new 插入
        ArgumentCaptor<Memory> inserted = ArgumentCaptor.forClass(Memory.class);
        verify(memoryMapper).insert(inserted.capture());
        assertThat(inserted.getValue().getMvalue()).isEqualTo("2型糖尿病");
        verify(memoryLogService).append("m1", USER, MemoryOp.ADD, null, "2型糖尿病", MemoryActor.EXTRACT);
    }

    @Test
    @DisplayName("单条结论非法（本批只回了 item1、item2 指向越界 target）：只跳过该条，合法条目照常落库")
    void invalidSingleDecisionSkipsOnlyThatItem() {
        Memory oldPref = existing("p0", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(oldPref));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "语速要慢", "你讲话不要太慢了", "0.9"),
                        pref("称呼", "叫我老王", "叫我老王就行", "0.9")), List.of()));
        // item1 的 target 越界（单条非法）；item2 是合法 new
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 9),
                decision(2, MemoryDedupAction.NEW, null)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).update(any(), any());
        verify(memoryLogService, never()).append(any(), any(), eq(MemoryOp.UPDATE), any(), any(), any());
        ArgumentCaptor<Memory> inserted = ArgumentCaptor.forClass(Memory.class);
        verify(memoryMapper, times(1)).insert(inserted.capture());
        assertThat(inserted.getValue().getMvalue()).isEqualTo("叫我老王");
    }

    @Test
    @DisplayName("同批两条指向同一旧行：第一条原地更新、第二条跳过（不新增）")
    void duplicateTargetInBatchOnlyFirstUpdates() {
        Memory oldPref = existing("p0", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(oldPref));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "甲说法", "我希望你讲慢一点", "0.9"),
                        pref("语速", "乙说法", "我希望你讲快一点", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 1),
                decision(2, MemoryDedupAction.UPDATE, 1)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, times(1)).update(any(), any());
        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryLogService, times(1)).append(eq("p0"), eq(USER), eq(MemoryOp.UPDATE),
                any(), any(), eq(MemoryActor.EXTRACT));
    }

    @Test
    @DisplayName("目标行在快照里已失效：跳过，不覆盖、不复活、不新增")
    void expiredTargetSkips() {
        Memory expired = existing("p0", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        expired.setStatus(MemoryStatus.EXPIRED);
        when(memoryMapper.selectList(any())).thenReturn(List.of(expired));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "语速要慢", "你讲话不要太慢了", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 1)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).update(any(), any());
        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryLogService, never()).append(any(), any(), any(), any(), any(), any());
    }

    // ---------------- P2 整次失败 ----------------

    @Test
    @DisplayName("P2 整次失败：本批偏好与背景零写入、档案候选照常落表、配额已消耗")
    void p2FailureWritesNothingButKeepsCandidatesAndQuota() {
        ProfileCandidateDraft candidate = new ProfileCandidateDraft(
                "allergy", "青霉素", null, "我青霉素过敏", new BigDecimal("0.95"));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("回答方式", "讲慢一点", "我希望你讲慢一点", "0.9")),
                List.of(background("慢病", "2型糖尿病", "health", "我有2型糖尿病", "0.9", null)),
                List.of(candidate)));
        when(memoryMapper.selectList(any())).thenReturn(
                List.of(existing("p0", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8")));
        when(memoryExtractor.dedup(anyList(), anyList()))
                .thenThrow(new IllegalStateException("判重输出不可解析：坏 JSON"));

        assertThatCode(() -> service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION)))
                .doesNotThrowAnyException();

        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).update(any(), any());
        verify(memoryLogService, never()).append(any(), any(), any(), any(), any(), any());
        verify(profileCandidateService).recordCandidates(USER, List.of(candidate));
        verify(sessionActivityPort).tryIncrementExtractCount(SESSION, 3);
    }

    @Test
    @DisplayName("P1 失败（模型/坏 JSON）：整轮零写入、不调 P2、候选也不落")
    void p1FailureWritesNothing() {
        when(memoryExtractor.extract(anyString()))
                .thenThrow(new IllegalStateException("记忆抽取输出不可解析：坏 JSON"));

        assertThatCode(() -> service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION)))
                .doesNotThrowAnyException();

        verify(memoryExtractor, never()).dedup(anyList(), anyList());
        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).update(any(), any());
        verifyNoInteractions(profileCandidateService);
        verify(sessionActivityPort).tryIncrementExtractCount(SESSION, 3);
    }

    // ---------------- 落库细节 ----------------

    @Test
    @DisplayName("偏好改口：原地改旧行（id 不变），审计 update（old→new），CAS 带旧值与快照更新时间")
    void updatePreferenceInPlace() {
        Memory old = existing("old1", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        old.setSourceQuote("我希望你讲慢一点");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "语速要慢", "你讲话不要太慢了", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 1)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Memory>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(memoryMapper).update(isNull(), captor.capture());
        assertThat(captor.getValue().getSqlSet()).contains("mvalue", "source_quote", "confidence", "observed_at");
        // CAS：目标 id + 归属 + 生效状态 + 快照旧值 + 快照 updated_at 全部匹配
        assertThat(captor.getValue().getSqlSegment()).contains("id", "user_id", "status", "mvalue", "updated_at");
        assertThat(captor.getValue().getParamNameValuePairs().values())
                .contains("语速要慢", "你讲话不要太慢了", "old1", USER, "讲慢一点")
                .doesNotContainNull();

        verify(memoryLogService).append("old1", USER, MemoryOp.UPDATE,
                "讲慢一点", "语速要慢", MemoryActor.EXTRACT);
        verify(memoryLogService, never()).append(any(), any(), eq(MemoryOp.ADD), any(), any(), any());
        // 偏好不向量化：改口不触发 retrieval_text 刷新，也不重算向量
        verify(vectorIndexer, never()).refreshBackgroundValue(any(), any(), any());
        verify(vectorIndexer, never()).index(any(Memory.class));
    }

    @Test
    @DisplayName("快照 updated_at 为空：CAS 用 isNull，不生成 = null")
    void casUsesIsNullWhenSnapshotUpdatedAtIsMissing() {
        Memory old = existing("old1", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        old.setUpdatedAt(null);
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "语速要慢", "你讲话不要太慢了", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 1)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Memory>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(memoryMapper).update(isNull(), captor.capture());
        assertThat(captor.getValue().getSqlSegment()).contains("updated_at", "IS NULL");
        assertThat(captor.getValue().getParamNameValuePairs().values()).doesNotContainNull();
    }

    @Test
    @DisplayName("CAS 未命中（值被手动改 / 并发改 / 已逻辑删除）：跳过，不新增、不写审计")
    void casMissSkipsPreferenceUpdate() {
        Memory old = existing("old1", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "语速要慢", "你讲话不要太慢了", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 1)));
        when(memoryMapper.update(any(), any())).thenReturn(0);

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryLogService, never()).append(any(), any(), eq(MemoryOp.UPDATE), any(), any(), any());
    }

    @Test
    @DisplayName("背景改口：原地改旧行，同一语句刷 retrieval_text、重算向量、再异步补扩写")
    void updateBackgroundInPlaceRefreshesVector() {
        Memory old = existing("b1", MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病", "0.8");
        old.setSourceQuote("我有2型糖尿病");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(), List.of(background("慢病", "2型糖尿病，控制良好", "health",
                        "2型糖尿病，控制良好", "0.9", null))));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 1)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Memory>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(memoryMapper).update(isNull(), captor.capture());
        assertThat(captor.getValue().getSqlSet()).contains("mkey", "mvalue", "source_quote",
                "confidence", "observed_at", "updated_at", "retrieval_text");
        assertThat(captor.getValue().getSqlSegment()).contains("id", "user_id", "status", "mvalue", "updated_at");

        verify(memoryLogService).append("b1", USER, MemoryOp.UPDATE,
                "2型糖尿病", "2型糖尿病，控制良好", MemoryActor.EXTRACT);
        verify(vectorIndexer).refreshBackgroundValue(eq(old), eq("2型糖尿病，控制良好"), any(LocalDateTime.class));
        verify(memoryEnricher).scheduleAfterExtract(eq(USER), eq("b1"), eq("慢病"),
                eq("2型糖尿病，控制良好"), eq("2型糖尿病，控制良好"), anyString());
        verify(vectorIndexer, never()).index(any(Memory.class));
    }

    @Test
    @DisplayName("CAS 未命中（背景）：跳过，不动向量、不写审计、不新增")
    void casMissSkipsBackgroundUpdate() {
        Memory old = existing("b1", MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(), List.of(background("慢病", "2型糖尿病，控制良好", "health",
                        "2型糖尿病，控制良好", "0.9", null))));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 1)));
        when(memoryMapper.update(any(), any())).thenReturn(0);

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(vectorIndexer, never()).refreshBackgroundValue(any(), any(), any());
        verify(memoryLogService, never()).append(any(), any(), eq(MemoryOp.UPDATE), any(), any(), any());
    }

    @Test
    @DisplayName("背景落库后异步补扩写：先写 mvalue，再按对话上下文调度 MemoryEnricher")
    void schedulesEnrichmentAfterBackgroundInsert() {
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(), List.of(background("慢病", "2型糖尿病", "health", "我有2型糖尿病", "0.95", null))));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        ArgumentCaptor<Memory> inserted = ArgumentCaptor.forClass(Memory.class);
        verify(memoryMapper).insert(inserted.capture());
        assertThat(inserted.getValue().getMvalue()).isEqualTo("2型糖尿病");
        assertThat(inserted.getValue().getRetrievalText()).isEqualTo("2型糖尿病");
        verify(vectorIndexer).index(inserted.getValue());
        verify(memoryEnricher).scheduleAfterExtract(eq(USER), anyString(), eq("慢病"), eq("2型糖尿病"),
                eq("我有2型糖尿病"), anyString());
    }

    @Test
    @DisplayName("偏好 action=skip：零写入、零审计（值没变却刷新观察时间会让它跳到列表最前）")
    void skipPreferenceWritesNothing() {
        Memory old = existing("old1", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("回答方式", "讲慢一点", "我希望你讲慢一点", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.SKIP, null)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).update(any(), any());
        verify(memoryLogService, never()).append(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("背景 action=skip：零写入、零审计、不动向量")
    void skipBackgroundWritesNothing() {
        Memory old = existing("b1", MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(), List.of(background("慢病", "2型糖尿病", "health", "我有2型糖尿病", "0.9", null))));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.SKIP, null)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).update(any(), any());
        verify(memoryLogService, never()).append(any(), any(), any(), any(), any(), any());
        verifyNoInteractions(vectorIndexer);
    }

    @Test
    @DisplayName("偏好 action=new：照既有路径插入并记 add 审计")
    void newPreferenceInserts() {
        Memory old = existing("old1", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("称呼", "叫我老王", "叫我老王就行", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.NEW, null)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        ArgumentCaptor<Memory> inserted = ArgumentCaptor.forClass(Memory.class);
        verify(memoryMapper).insert(inserted.capture());
        assertThat(inserted.getValue().getMvalue()).isEqualTo("叫我老王");
        verify(memoryLogService).append("m1", USER, MemoryOp.ADD, null, "叫我老王", MemoryActor.EXTRACT);
    }

    @Test
    @DisplayName("合法抽取落库：类型、原话、置信度、观察时间、retrievalText 与审计齐全")
    void persistsValidResultWithAudit() {
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("回答方式", "讲慢一点", "我希望你讲慢一点", "0.9")),
                List.of(background("慢病", "2型糖尿病", "health", "我有2型糖尿病", "0.95", null))));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        ArgumentCaptor<Memory> inserted = ArgumentCaptor.forClass(Memory.class);
        verify(memoryMapper, times(2)).insert(inserted.capture());
        Memory preference = inserted.getAllValues().get(0);
        assertThat(preference.getType()).isEqualTo(MemoryType.PREFERENCE);
        assertThat(preference.getMkey()).isEqualTo("回答方式");
        assertThat(preference.getMvalue()).isEqualTo("讲慢一点");
        assertThat(preference.getSourceQuote()).isEqualTo("我希望你讲慢一点");
        assertThat(preference.getConfidence()).isEqualByComparingTo("0.9");
        assertThat(preference.getRetrievalText()).isEqualTo("讲慢一点");
        assertThat(preference.getObservedAt()).isNotNull();
        assertThat(preference.getUserId()).isEqualTo(USER);

        Memory background = inserted.getAllValues().get(1);
        assertThat(background.getType()).isEqualTo(MemoryType.BACKGROUND_HEALTH);
        assertThat(background.getMvalue()).isEqualTo("2型糖尿病");

        verify(memoryLogService).append("m1", USER, MemoryOp.ADD, null, "讲慢一点", MemoryActor.EXTRACT);
        verify(memoryLogService).append("m2", USER, MemoryOp.ADD, null, "2型糖尿病", MemoryActor.EXTRACT);
        verify(vectorIndexer).index(background);
        verify(vectorIndexer, never()).index(preference);
    }

    @Test
    @DisplayName("背景 type=other 落 background_other；validTo 已过则状态直接置 expired")
    void backgroundTypeAndExpiry() {
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(),
                List.of(background("生活", "长期夜班", "other", "我一直上夜班", "0.9", null),
                        background("用药", "二甲双胍", "health", "我长期吃二甲双胍", "0.9",
                                LocalDate.now().minusDays(1)))));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        ArgumentCaptor<Memory> inserted = ArgumentCaptor.forClass(Memory.class);
        verify(memoryMapper, times(2)).insert(inserted.capture());
        assertThat(inserted.getAllValues().get(0).getType()).isEqualTo(MemoryType.BACKGROUND_OTHER);
        assertThat(inserted.getAllValues().get(0).getStatus()).isEqualTo(MemoryStatus.ACTIVE);
        assertThat(inserted.getAllValues().get(1).getStatus()).isEqualTo(MemoryStatus.EXPIRED);
    }

    @Test
    @DisplayName("偏好满额：合并只用于真正要新增的草稿，合并结果替换旧偏好")
    void preferenceFullTriggersMerge() {
        List<Memory> existing = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            existing.add(existing("old" + i, MemoryType.PREFERENCE, "偏好" + i, "值" + i, "0.8"));
        }
        when(memoryMapper.selectList(any())).thenReturn(existing);
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("回答方式", "讲慢一点", "我希望你讲慢一点", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.NEW, null)));
        when(memoryExtractor.merge(any(), any())).thenReturn(List.of(
                new MergedPreference("偏好0", "值0"),
                new MergedPreference("偏好1", "值1"),
                new MergedPreference("偏好2", "值2"),
                new MergedPreference("偏好3", "值3"),
                new MergedPreference("回答方式", "讲慢一点")));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PreferenceItem>> existingItem = ArgumentCaptor.forClass(List.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PreferenceItem>> incoming = ArgumentCaptor.forClass(List.class);
        verify(memoryExtractor).merge(existingItem.capture(), incoming.capture());
        assertThat(incoming.getValue()).extracting(PreferenceItem::value).containsExactly("讲慢一点");
        assertThat(incoming.getValue()).extracting(PreferenceItem::key).containsExactly("回答方式");
        assertThat(existingItem.getValue()).extracting(PreferenceItem::value)
                .containsExactly("值0", "值1", "值2", "值3", "值4");

        verify(memoryMapper, times(5)).insert(any(Memory.class));
        verify(memoryMapper, times(5)).deleteById(any(String.class));
        verify(memoryLogService, times(10)).append(any(), eq(USER), eq(MemoryOp.MERGE),
                any(), any(), eq(MemoryActor.EXTRACT));
    }

    @Test
    @DisplayName("合并失败：丢弃本批新偏好、保留旧偏好")
    void mergeFailureKeepsOldPreferences() {
        List<Memory> existing = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            existing.add(existing("old" + i, MemoryType.PREFERENCE, "偏好" + i, "值" + i, "0.8"));
        }
        when(memoryMapper.selectList(any())).thenReturn(existing);
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("回答方式", "讲慢一点", "我希望你讲慢一点", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.NEW, null)));
        when(memoryExtractor.merge(any(), any())).thenThrow(new IllegalStateException("合并输出不可解析"));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).deleteById(any(String.class));
        verify(memoryLogService, never()).append(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("稳定背景满额：保留旧背景、丢弃本批新增")
    void backgroundFullDiscardsIncoming() {
        List<Memory> existing = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            existing.add(existing("old" + i, MemoryType.BACKGROUND_HEALTH, "背景" + i, "值" + i, "0.8"));
        }
        when(memoryMapper.selectList(any())).thenReturn(existing);
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(), List.of(background("慢病", "糖尿病", "health", "我有糖尿病", "0.9", null))));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.NEW, null)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).deleteById(any(String.class));
    }

    @Test
    @DisplayName("背景满额时仍能改口：update 不增条数，不被满额逻辑误杀")
    void backgroundFullStillAllowsUpdate() {
        List<Memory> existing = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            existing.add(existing("old" + i, MemoryType.BACKGROUND_HEALTH, "背景" + i, "值" + i, "0.8"));
        }
        when(memoryMapper.selectList(any())).thenReturn(existing);
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(), List.of(background("慢病", "糖尿病，控制良好", "health",
                        "我糖尿病控制得不错", "0.9", null))));
        // remembered 顺序 = 10 条背景，target=3 指的是 old2
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 3)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryLogService).append("old2", USER, MemoryOp.UPDATE,
                "值2", "糖尿病，控制良好", MemoryActor.EXTRACT);
    }

    @Test
    @DisplayName("偏好更新成功但审计写失败：只记日志，不再插入一条（同一事实不能两行）")
    void preferenceAuditFailureDoesNotDuplicate() {
        Memory old = existing("old1", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "语速要慢", "你讲话不要太慢了", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 1)));
        doThrow(new RuntimeException("audit down"))
                .when(memoryLogService).append(any(), any(), any(), any(), any(), any());

        assertThatCode(() -> service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION)))
                .doesNotThrowAnyException();

        verify(memoryMapper, never()).insert(any(Memory.class));
    }

    @Test
    @DisplayName("档案候选只走候选表：不写 user_memory、不建向量、不影响 P2")
    void profileCandidatesNeverBecomeMemories() {
        ProfileCandidateDraft candidate = new ProfileCandidateDraft(
                "allergy", "青霉素", null, "我青霉素过敏", new BigDecimal("0.95"));
        when(memoryExtractor.extract(anyString())).thenReturn(
                new MemoryExtractionResult(List.of(), List.of(), List.of(candidate)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(profileCandidateService).recordCandidates(USER, List.of(candidate));
        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(vectorIndexer, never()).index(any());
        verify(memoryLogService, never()).append(any(), any(), any(), any(), any(), any());
    }

    // ---------------- 开关 / 配额 / 更正 / 预筛 ----------------

    @Test
    @DisplayName("开关只在开始时读一次：中途切到关闭也照常跑完 P1/P2")
    void switchReadOnceMidBatchChangeDoesNotInterrupt() {
        when(memorySettingService.isEnabled(USER)).thenReturn(true, false);
        Memory old = existing("p0", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("称呼", "叫我老王", "叫我老王就行", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.NEW, null)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService, times(1)).isEnabled(USER);
        verify(memoryExtractor).extract(anyString());
        verify(memoryExtractor).dedup(anyList(), anyList());
        verify(memoryMapper).insert(any(Memory.class));
    }

    @Test
    @DisplayName("开关关闭：不申领配额、不调 P1/P2（仍读对话以处理患者更正）")
    void switchOffSkipsExtraction() {
        when(memorySettingService.isEnabled(USER)).thenReturn(false);

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(sessionActivityPort).recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT);
        verify(sessionActivityPort, never()).tryIncrementExtractCount(any(), anyInt());
        verify(memoryExtractor, never()).extract(anyString());
        verify(memoryExtractor, never()).dedup(anyList(), anyList());
    }

    @Test
    @DisplayName("患者更正收回在 P1 之前执行，开关关闭也执行（不调模型、不占配额）")
    void retractsCorrectedBackgroundEvenWhenSwitchOff() {
        Memory row = new Memory();
        row.setId("m9");
        row.setUserId(USER);
        row.setType(MemoryType.BACKGROUND_HEALTH);
        row.setMkey("慢病");
        row.setMvalue("2型糖尿病");
        row.setStatus(MemoryStatus.ACTIVE);
        when(memoryMapper.selectList(any())).thenReturn(List.of(row));
        when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                .thenReturn(List.of(new DialogueTurn("user", "说错了我没有2型糖尿病", LocalDateTime.now())));
        when(memorySettingService.isEnabled(USER)).thenReturn(false);

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        assertThat(row.getStatus()).isEqualTo(MemoryStatus.EXPIRED);
        assertThat(row.getValidTo()).isEqualTo(LocalDate.now());
        verify(memoryMapper).updateById(row);
        verify(vectorIndexer).delete("m9");
        verify(memoryLogService).append("m9", USER, MemoryOp.DELETE,
                "2型糖尿病", null, MemoryActor.EXTRACT);
        verify(sessionActivityPort, never()).tryIncrementExtractCount(any(), anyInt());
        verify(memoryExtractor, never()).extract(anyString());
    }

    @Test
    @DisplayName("患者更正收回先于 P1：先置失效，再抽取（避免把刚放弃的说法摆给模型）")
    void retractionRunsBeforeExtraction() {
        Memory row = new Memory();
        row.setId("m9");
        row.setUserId(USER);
        row.setType(MemoryType.BACKGROUND_HEALTH);
        row.setMkey("慢病");
        row.setMvalue("2型糖尿病");
        row.setStatus(MemoryStatus.ACTIVE);
        when(memoryMapper.selectList(any())).thenReturn(List.of(row));
        when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                .thenReturn(List.of(new DialogueTurn("user", "说错了我没有2型糖尿病", LocalDateTime.now())));
        when(memoryExtractor.extract(anyString())).thenReturn(MemoryExtractionResult.empty());

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        InOrder order = inOrder(memoryMapper, memoryExtractor);
        order.verify(memoryMapper).updateById(row);
        order.verify(memoryExtractor).extract(anyString());
    }

    @Test
    @DisplayName("配额每次逻辑抽取只递增一次，失败也不退还")
    void quotaIncrementOnceEvenOnFailure() {
        when(memoryExtractor.extract(anyString()))
                .thenThrow(new IllegalStateException("记忆抽取模型调用失败：upstream 502"));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(sessionActivityPort, times(1)).tryIncrementExtractCount(SESSION, 3);
    }

    @Test
    @DisplayName("规则预筛未命中：不申领配额、不调模型")
    void prefilterMissSkipsModel() {
        when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                .thenReturn(List.of(new DialogueTurn("user", "你好", LocalDateTime.now())));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(sessionActivityPort, never()).tryIncrementExtractCount(any(), anyInt());
        verify(memoryExtractor, never()).extract(anyString());
    }

    @Test
    @DisplayName("每会话最多 3 次：原子递增返回 false 时直接返回，不再调模型")
    void sessionQuotaExhaustedSkipsModel() {
        when(sessionActivityPort.tryIncrementExtractCount(SESSION, 3)).thenReturn(false);

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryExtractor, never()).extract(anyString());
    }

    @Test
    @DisplayName("空闲兜底跳过规则预筛：最后一句是「你好」也照常抽取")
    void idleExtractionSkipsPrefilter() {
        when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                .thenReturn(List.of(new DialogueTurn("user", "你好", LocalDateTime.now())));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("回答方式", "讲慢一点", "我希望你讲慢一点", "0.9")), List.of()));

        service.extractIdleSession(new IdleSession(SESSION, USER));

        verify(memoryExtractor).extract(anyString());
        verify(memoryMapper).insert(any(Memory.class));
    }

    // ---------------- 失败标记（user.memory_extract_failed_at，经 MemorySettingService） ----------------

    @Test
    @DisplayName("P1 失败：置「上次记忆未更新」标记，不明确成功所以不清除")
    void p1FailureMarksExtractFailed() {
        when(memoryExtractor.extract(anyString()))
                .thenThrow(new IllegalStateException("记忆抽取输出不可解析：坏 JSON"));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService).markExtractFailed(USER);
        verify(memorySettingService, never()).clearExtractFailed(USER);
    }

    @Test
    @DisplayName("P2 整次失败：置失败标记（本批零写入，但候选已落表）")
    void p2FailureMarksExtractFailed() {
        when(memoryMapper.selectList(any())).thenReturn(
                List.of(existing("p0", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8")));
        // 新说法与旧偏好不同，字面预去重不会把它吃掉，确保真的进入 P2
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "正常语速", "正常语速就行", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList()))
                .thenThrow(new IllegalStateException("判重输出不可解析：坏 JSON"));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService).markExtractFailed(USER);
        verify(memorySettingService, never()).clearExtractFailed(USER);
    }

    @Test
    @DisplayName("抽取成功且空结果：清除失败标记")
    void emptyResultClearsFailedMark() {
        when(memoryExtractor.extract(anyString())).thenReturn(MemoryExtractionResult.empty());

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService).clearExtractFailed(USER);
        verify(memorySettingService, never()).markExtractFailed(USER);
    }

    @Test
    @DisplayName("抽取成功且只有档案候选：清除失败标记")
    void onlyCandidatesClearsFailedMark() {
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(), List.of(),
                List.of(new ProfileCandidateDraft("allergy", "青霉素", null, "我青霉素过敏",
                        new BigDecimal("0.95")))));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService).clearExtractFailed(USER);
        verify(memorySettingService, never()).markExtractFailed(USER);
    }

    @Test
    @DisplayName("抽取成功且旧记忆为空（全部按 new 落库）：清除失败标记")
    void successfulInsertionClearsFailedMark() {
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("回答方式", "讲慢一点", "我希望你讲慢一点", "0.9")), List.of()));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService).clearExtractFailed(USER);
        verify(memorySettingService, never()).markExtractFailed(USER);
    }

    @Test
    @DisplayName("单条结论非法：P2 本身成功，不算失败（清除、不置位）")
    void invalidSingleDecisionClearsWithoutMarking() {
        Memory oldPref = existing("p0", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(oldPref));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "语速要慢", "你讲话不要太慢了", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 9)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService).clearExtractFailed(USER);
        verify(memorySettingService, never()).markExtractFailed(USER);
    }

    @Test
    @DisplayName("CAS 未命中：P2 本身成功，不算失败（清除、不置位）")
    void casMissClearsWithoutMarking() {
        Memory old = existing("old1", MemoryType.PREFERENCE, "回答方式", "讲慢一点", "0.8");
        when(memoryMapper.selectList(any())).thenReturn(List.of(old));
        when(memoryExtractor.extract(anyString())).thenReturn(new MemoryExtractionResult(
                List.of(pref("语速", "语速要慢", "你讲话不要太慢了", "0.9")), List.of()));
        when(memoryExtractor.dedup(anyList(), anyList())).thenReturn(List.of(
                decision(1, MemoryDedupAction.UPDATE, 1)));
        when(memoryMapper.update(any(), any())).thenReturn(0);

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService).clearExtractFailed(USER);
        verify(memorySettingService, never()).markExtractFailed(USER);
    }

    @Test
    @DisplayName("开关关闭：未发生抽取，既不置位也不清除")
    void switchOffDoesNotTouchFailedMark() {
        when(memorySettingService.isEnabled(USER)).thenReturn(false);

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService, never()).markExtractFailed(any());
        verify(memorySettingService, never()).clearExtractFailed(any());
    }

    @Test
    @DisplayName("规则预筛未命中：未发生抽取，既不置位也不清除")
    void prefilterMissDoesNotTouchFailedMark() {
        when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                .thenReturn(List.of(new DialogueTurn("user", "你好", LocalDateTime.now())));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService, never()).markExtractFailed(any());
        verify(memorySettingService, never()).clearExtractFailed(any());
    }

    @Test
    @DisplayName("配额用尽：未发生抽取，既不置位也不清除")
    void quotaExhaustedDoesNotTouchFailedMark() {
        when(sessionActivityPort.tryIncrementExtractCount(SESSION, 3)).thenReturn(false);

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService, never()).markExtractFailed(any());
        verify(memorySettingService, never()).clearExtractFailed(any());
    }

    @Test
    @DisplayName("没有对话：未发生抽取，既不置位也不清除")
    void noDialogueDoesNotTouchFailedMark() {
        when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                .thenReturn(List.of());

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memorySettingService, never()).markExtractFailed(any());
        verify(memorySettingService, never()).clearExtractFailed(any());
    }

    @Test
    @DisplayName("失败标记读写本身出错：只 WARN，不上抛、不影响对话")
    void failedMarkReadWriteErrorNeverPropagates() {
        when(memoryExtractor.extract(anyString()))
                .thenThrow(new IllegalStateException("记忆抽取输出不可解析：坏 JSON"));
        doThrow(new RuntimeException("标记写入失败"))
                .when(memorySettingService).markExtractFailed(USER);

        assertThatCode(() -> service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION)))
                .doesNotThrowAnyException();
    }

    // ---------------- helpers ----------------

    private DedupDecision decision(int item, MemoryDedupAction action, Integer target) {
        return new DedupDecision(item, action, target);
    }

    private PreferenceDraft pref(String key, String value, String quote, String confidence) {
        return new PreferenceDraft(key, value, quote, new BigDecimal(confidence));
    }

    private BackgroundDraft background(String key, String value, String type, String quote,
                                       String confidence, LocalDate validTo) {
        return new BackgroundDraft(key, value, type, quote, new BigDecimal(confidence), validTo);
    }

    private Memory existing(String id, MemoryType type, String key, String value, String confidence) {
        Memory memory = new Memory();
        memory.setId(id);
        memory.setUserId(USER);
        memory.setType(type);
        memory.setMkey(key);
        memory.setMvalue(value);
        memory.setConfidence(new BigDecimal(confidence));
        memory.setObservedAt(LocalDateTime.now());
        // 快照 updated_at 是 CAS 的一环；真实行一定有值，空值分支另有专门用例
        memory.setUpdatedAt(LocalDateTime.now());
        memory.setStatus(MemoryStatus.ACTIVE);
        return memory;
    }
}
