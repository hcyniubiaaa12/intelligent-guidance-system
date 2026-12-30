package com.guide.memory.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.guide.auth.service.MemorySettingService;
import com.guide.auth.service.SysConfigService;
import com.guide.common.event.TurnCompletedEvent;
import com.guide.common.port.SessionActivityPort;
import com.guide.common.port.SessionActivityPort.DialogueTurn;
import com.guide.common.port.SessionActivityPort.IdleSession;
import com.guide.memory.MpTableInfoTestSupport;
import com.guide.memory.dto.MemoryReconcileResult;
import com.guide.memory.dto.MemoryReconcileResult.MemoryAdd;
import com.guide.memory.dto.MemoryReconcileResult.MemoryExpire;
import com.guide.memory.dto.MemoryReconcileResult.MemoryUpdate;
import com.guide.memory.dto.MemoryReconcileResult.ProfileAdd;
import com.guide.memory.dto.MemoryReconcileResult.ProfileRemove;
import com.guide.memory.entity.Memory;
import com.guide.memory.enums.CandidateField;
import com.guide.memory.enums.CandidateRelation;
import com.guide.memory.enums.MemoryActor;
import com.guide.memory.enums.MemoryOp;
import com.guide.memory.enums.MemoryStatus;
import com.guide.memory.enums.MemoryType;
import com.guide.memory.mapper.MemoryMapper;
import com.guide.memory.service.MemoryExtractor.MergedPreference;
import com.guide.memory.service.ProfileCandidateService.ProfileFactItem;
import com.guide.memory.service.ProfileCandidateService.ProfileSnapshot;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单次状态对账编排（service 层）：开关、规则预筛、配额、单次对账、CAS 落库、向量增删、全批零写入与失败标记。
 */
class MemoryExtractionServiceTest {

    private static final String USER = "u1";
    private static final String SESSION = "s1";
    private static final BigDecimal HIGH = new BigDecimal("0.9");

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
        when(memoryMapper.update(any(), any())).thenReturn(1);
        when(memoryMapper.selectList(any())).thenReturn(List.of());
        when(profileCandidateService.buildProfileSnapshot(USER)).thenReturn(ProfileSnapshot.empty());
        when(memoryExtractor.reconcile(anyString(), anyList(), any()))
                .thenReturn(MemoryReconcileResult.empty());
    }

    @Test
    @DisplayName("单次对账同时驱动偏好/背景 add/update/expire 与档案候选 add/remove，并清除失败标记")
    void singlePassReconcileDrivesAllOpsAndClearsFailureFlag() {
        Memory oldPref = row("m-pref", MemoryType.PREFERENCE, "回答方式", "简洁一点");
        Memory oldBgUpdate = row("m-bg-upd", MemoryType.BACKGROUND_HEALTH, "慢病", "高血糖");
        Memory oldBgExpire = row("m-bg-exp", MemoryType.BACKGROUND_HEALTH, "旧病", "哮喘");
        when(memoryMapper.selectList(any())).thenReturn(
                List.of(oldBgUpdate, oldBgExpire), // retractCorrectedBackgrounds
                List.of(oldPref, oldBgUpdate, oldBgExpire)); // rememberedRows

        ProfileSnapshot snapshot = new ProfileSnapshot(
                List.of(new ProfileFactItem(CandidateField.ALLERGY, "海鲜", "[过敏] 海鲜")),
                List.of());
        when(profileCandidateService.buildProfileSnapshot(USER)).thenReturn(snapshot);

        ProfileAdd profileAdd = new ProfileAdd(CandidateField.ALLERGY, "花生", CandidateRelation.NEW,
                null, null, "我对花生过敏", HIGH);
        ProfileRemove profileRemove = new ProfileRemove(1, CandidateField.ALLERGY, "海鲜",
                "患者否认海鲜过敏", "海鲜不过敏", HIGH);
        when(memoryExtractor.reconcile(anyString(), anyList(), eq(snapshot))).thenReturn(
                new MemoryReconcileResult(
                        List.of(
                                new MemoryAdd(MemoryType.PREFERENCE, "称呼", "叫我老王", "叫我老王", HIGH, null),
                                new MemoryAdd(MemoryType.BACKGROUND_OTHER, "作息", "长期夜班", "一直上夜班", HIGH, null)),
                        List.of(
                                new MemoryUpdate(1, "回答方式", "讲慢一点", "讲慢一点", HIGH),
                                new MemoryUpdate(2, "慢病", "2型糖尿病", "我有2型糖尿病", HIGH)),
                        List.of(new MemoryExpire(3, "我没有哮喘", HIGH)),
                        List.of(profileAdd),
                        List.of(profileRemove)));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryExtractor, times(1)).reconcile(anyString(), anyList(), eq(snapshot));
        ArgumentCaptor<Memory> added = ArgumentCaptor.forClass(Memory.class);
        verify(memoryMapper, times(2)).insert(added.capture());
        assertThat(added.getAllValues()).filteredOn(row -> row.getType() == MemoryType.PREFERENCE)
                .singleElement().satisfies(row -> assertThat(row.getRetrievalText()).isNull());
        assertThat(added.getAllValues()).filteredOn(row -> row.getType() == MemoryType.BACKGROUND_OTHER)
                .singleElement().satisfies(row -> assertThat(row.getRetrievalText()).isEqualTo("长期夜班"));
        verify(memoryMapper, times(3)).update(isNull(), any());
        verify(vectorIndexer).delete("m-bg-exp");
        verify(vectorIndexer).refreshBackgroundValue(eq(oldBgUpdate), eq("2型糖尿病"), any());
        verify(vectorIndexer).index(any(Memory.class));
        verify(memoryEnricher, times(2)).scheduleAfterExtract(eq(USER), anyString(), anyString(), anyString(),
                anyString(), anyString());
        verify(memoryLogService).append("m-bg-exp", USER, MemoryOp.DELETE, "哮喘", null, MemoryActor.EXTRACT);
        verify(memoryLogService).append("m-pref", USER, MemoryOp.UPDATE, "简洁一点", "讲慢一点", MemoryActor.EXTRACT);
        verify(memoryLogService).append("m-bg-upd", USER, MemoryOp.UPDATE, "高血糖", "2型糖尿病", MemoryActor.EXTRACT);
        verify(profileCandidateService).saveReconciledCandidates(USER, List.of(profileAdd), List.of(profileRemove));
        verify(memorySettingService).clearExtractFailed(USER);
        verify(memorySettingService, never()).markExtractFailed(anyString());
    }

    @Test
    @DisplayName("对账异常：全批零写入（记忆与候选均不写）、置位失败标记、不退还配额")
    void reconcileFailureTriggersZeroWriteAndMarksFailed() {
        when(memoryExtractor.reconcile(anyString(), anyList(), any()))
                .thenThrow(new IllegalStateException("timeout"));

        assertThatCode(() -> service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION)))
                .doesNotThrowAnyException();

        verify(sessionActivityPort).tryIncrementExtractCount(SESSION, 3);
        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).update(any(), any());
        verify(profileCandidateService, never()).saveReconciledCandidates(anyString(), anyList(), anyList());
        verify(memorySettingService).markExtractFailed(USER);
        verify(memorySettingService, never()).clearExtractFailed(anyString());
    }

    @Test
    @DisplayName("空结果对账：不写库且清除上次失败标记")
    void emptyReconcileClearsFailedFlag() {
        when(memoryExtractor.reconcile(anyString(), anyList(), any()))
                .thenReturn(MemoryReconcileResult.empty());

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(profileCandidateService, never()).saveReconciledCandidates(anyString(), anyList(), anyList());
        verify(memorySettingService).clearExtractFailed(USER);
    }

    @Test
    @DisplayName("新预筛词放行（无「我」字的否认/停药短句也能触发）；无关闲聊拦截且不动失败标记；空闲兜底跳过预筛")
    void prefilterReleasesStopAndDenialPhrasesWithoutPronoun() {
        for (String phrase : List.of("海鲜不过敏", "二甲双胍停了", "阿司匹林停药了", "最近不吃布洛芬", "没做手术", "填错了")) {
            org.mockito.Mockito.reset(memoryExtractor, sessionActivityPort);
            when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                    .thenReturn(List.of(new DialogueTurn("user", phrase, LocalDateTime.now())));
            when(sessionActivityPort.tryIncrementExtractCount(SESSION, 3)).thenReturn(true);
            when(memoryExtractor.reconcile(anyString(), anyList(), any()))
                    .thenReturn(MemoryReconcileResult.empty());

            service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));
            verify(memoryExtractor).reconcile(anyString(), anyList(), any());
        }

        org.mockito.Mockito.reset(memoryExtractor, sessionActivityPort, memorySettingService);
        when(memorySettingService.isEnabled(USER)).thenReturn(true);
        when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                .thenReturn(List.of(new DialogueTurn("user", "谢谢医生，再见", LocalDateTime.now())));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));
        verifyNoInteractions(memoryExtractor);
        verify(memorySettingService, never()).markExtractFailed(anyString());
        verify(memorySettingService, never()).clearExtractFailed(anyString());

        // 空闲兜底跳过预筛，仍需取得这条消息的兜底资格
        var idle = new IdleSession(SESSION, USER, "m1", LocalDateTime.now().minusMinutes(30));
        when(sessionActivityPort.tryClaimIdleExtract(idle, 3)).thenReturn(true, false);
        when(memoryExtractor.reconcile(anyString(), anyList(), any()))
                .thenReturn(MemoryReconcileResult.empty());
        service.extractIdleSession(idle);
        service.extractIdleSession(idle);
        verify(memoryExtractor, times(1)).reconcile(anyString(), anyList(), any());
        verify(sessionActivityPort, never()).tryIncrementExtractCount(SESSION, 3);
    }

    @Test
    @DisplayName("关闭自动记忆：不调模型也不动失败标记，但规则级背景更正收回仍执行")
    void switchOffSkipsModelButStillRetractsCorrectedBackground() {
        Memory bg = row("m-bg", MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病");
        when(memorySettingService.isEnabled(USER)).thenReturn(false);
        when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                .thenReturn(List.of(new DialogueTurn("user", "说错了，我没有2型糖尿病", LocalDateTime.now())));
        when(memoryMapper.selectList(any())).thenReturn(List.of(bg));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verifyNoInteractions(memoryExtractor);
        verify(memoryMapper).update(isNull(), any());
        verify(memoryMapper, never()).updateById(bg);
        assertThat(bg.getStatus()).isEqualTo(MemoryStatus.EXPIRED);
        verify(vectorIndexer).delete("m-bg");
        verify(memoryLogService).append("m-bg", USER, MemoryOp.DELETE, "2型糖尿病", null, MemoryActor.EXTRACT);
        verify(memorySettingService, never()).markExtractFailed(anyString());
        verify(memorySettingService, never()).clearExtractFailed(anyString());
    }

    @Test
    @DisplayName("扫描后已有新发言或暂停，失去申领资格的空闲任务不能撤销记忆")
    void staleIdleScanCannotRetractTheNewTurnsBackground() {
        var idle = new IdleSession(SESSION, USER, "old", LocalDateTime.now().minusMinutes(30));
        Memory bg = row("m-bg", MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病");
        when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                .thenReturn(List.of(new DialogueTurn("user", "说错了，我没有2型糖尿病", LocalDateTime.now())));
        when(memoryMapper.selectList(any())).thenReturn(List.of(bg));
        when(sessionActivityPort.tryClaimIdleExtract(idle, 3)).thenReturn(false);

        service.extractIdleSession(idle);

        assertThat(bg.getStatus()).isEqualTo(MemoryStatus.ACTIVE);
        verify(memoryMapper, never()).update(isNull(), any());
        verifyNoInteractions(memoryExtractor, memoryLogService, vectorIndexer);
    }

    @Test
    void correctionCannotDeleteNewerBackground() {
        Memory bg = row("m-bg", MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病");
        when(memorySettingService.isEnabled(USER)).thenReturn(false);
        when(sessionActivityPort.recentDialogue(SESSION, MemoryExtractionService.DIALOGUE_LIMIT))
                .thenReturn(List.of(new DialogueTurn("user", "说错了，我没有2型糖尿病", LocalDateTime.now())));
        when(memoryMapper.selectList(any())).thenReturn(List.of(bg));
        when(memoryMapper.update(isNull(), any())).thenReturn(0);
        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));
        verify(memoryMapper).update(isNull(), any());
        verifyNoInteractions(memoryLogService, vectorIndexer, memoryExtractor);
        assertThat(bg.getStatus()).isEqualTo(MemoryStatus.ACTIVE);
    }

    @Test
    @DisplayName("配额用尽：不调模型、不动失败标记")
    void quotaExhaustedSkipsReconcile() {
        when(sessionActivityPort.tryIncrementExtractCount(SESSION, 3)).thenReturn(false);

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verifyNoInteractions(memoryExtractor);
        verify(memorySettingService, never()).markExtractFailed(anyString());
        verify(memorySettingService, never()).clearExtractFailed(anyString());
    }

    @Test
    @DisplayName("update 与 expire 的 CAS 并发冲突：影响 0 行时跳过，不新增、不动向量、不写审计")
    void casMissSkipsUpdateAndExpire() {
        Memory pref = row("m1", MemoryType.PREFERENCE, "回答", "简洁");
        Memory bg = row("m2", MemoryType.BACKGROUND_HEALTH, "慢病", "高血压");
        when(memoryMapper.selectList(any())).thenReturn(List.of(bg), List.of(pref, bg));
        when(memoryMapper.update(isNull(), any())).thenReturn(0);
        when(memoryExtractor.reconcile(anyString(), anyList(), any())).thenReturn(
                new MemoryReconcileResult(
                        List.of(),
                        List.of(new MemoryUpdate(1, "回答", "详细", "详细点", HIGH)),
                        List.of(new MemoryExpire(2, "没有高血压", HIGH)),
                        List.of(),
                        List.of()));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryMapper, never()).insert(any(Memory.class));
        verifyNoInteractions(vectorIndexer);
        verifyNoInteractions(memoryLogService);
    }

    @Test
    @DisplayName("偏好满额合并：调用 memoryExtractor.merge；合并失败时保留旧偏好不删不插")
    void preferenceFullTriggersMergeAndPreservesOnFailure() {
        List<Memory> existing = List.of(
                row("p1", MemoryType.PREFERENCE, "k1", "v1"),
                row("p2", MemoryType.PREFERENCE, "k2", "v2"));
        when(sysConfigService.getInt(SysConfigService.KEY_MEMORY_PREFERENCE_MAX,
                SysConfigService.DEFAULT_MEMORY_PREFERENCE_MAX)).thenReturn(2);
        when(memoryMapper.selectList(any())).thenReturn(List.of(), existing);
        when(memoryExtractor.reconcile(anyString(), anyList(), any())).thenReturn(
                new MemoryReconcileResult(
                        List.of(new MemoryAdd(MemoryType.PREFERENCE, "k3", "v3", "希望v3", HIGH, null)),
                        List.of(), List.of(), List.of(), List.of()));
        when(memoryExtractor.merge(anyList(), anyList()))
                .thenReturn(List.of(new MergedPreference("k1", "v1"), new MergedPreference("k3", "v3")));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));

        verify(memoryExtractor).merge(anyList(), anyList());
        verify(memoryMapper, times(2)).insert(any(Memory.class));
        verify(memoryMapper).deleteById("p1");
        verify(memoryMapper).deleteById("p2");

        // 合并失败：旧偏好保留
        org.mockito.Mockito.reset(memoryMapper, memoryExtractor);
        when(memoryMapper.selectList(any())).thenReturn(List.of(), existing);
        when(memoryExtractor.reconcile(anyString(), anyList(), any())).thenReturn(
                new MemoryReconcileResult(
                        List.of(new MemoryAdd(MemoryType.PREFERENCE, "k3", "v3", "希望v3", HIGH, null)),
                        List.of(), List.of(), List.of(), List.of()));
        doThrow(new IllegalStateException("merge failed")).when(memoryExtractor).merge(anyList(), anyList());

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));
        verify(memoryMapper, never()).insert(any(Memory.class));
        verify(memoryMapper, never()).deleteById(anyString());
    }

    @Test
    @DisplayName("稳定背景满额：丢弃新增；但同批字面重复被过滤、expire 释放名额后可继续写入")
    void backgroundMaxAndLiteralDedup() {
        Memory bg1 = row("b1", MemoryType.BACKGROUND_HEALTH, "慢病", "糖尿病");
        Memory bg2 = row("b2", MemoryType.BACKGROUND_HEALTH, "慢病", "高血压");
        when(sysConfigService.getInt(SysConfigService.KEY_MEMORY_BACKGROUND_MAX,
                SysConfigService.DEFAULT_MEMORY_BACKGROUND_MAX)).thenReturn(2);
        when(memoryMapper.selectList(any())).thenReturn(List.of(bg1, bg2), List.of(bg1, bg2));
        when(memoryExtractor.reconcile(anyString(), anyList(), any())).thenReturn(
                new MemoryReconcileResult(
                        List.of(new MemoryAdd(MemoryType.BACKGROUND_HEALTH, "慢病", "痛风", "我有痛风", HIGH, null)),
                        List.of(), List.of(), List.of(), List.of()));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));
        verify(memoryMapper, never()).insert(any(Memory.class));

        // 同批如果先 expire 掉一条，名额释放后允许新增
        Memory bg1Fresh = row("b1", MemoryType.BACKGROUND_HEALTH, "慢病", "糖尿病");
        Memory bg2Fresh = row("b2", MemoryType.BACKGROUND_HEALTH, "慢病", "高血压");
        when(memoryMapper.selectList(any())).thenReturn(List.of(bg1Fresh, bg2Fresh), List.of(bg1Fresh, bg2Fresh));
        when(memoryExtractor.reconcile(anyString(), anyList(), any())).thenReturn(
                new MemoryReconcileResult(
                        List.of(new MemoryAdd(MemoryType.BACKGROUND_HEALTH, "慢病", "痛风", "我有痛风", HIGH, null)),
                        List.of(),
                        List.of(new MemoryExpire(1, "没有糖尿病", HIGH)),
                        List.of(), List.of()));

        service.onTurnCompleted(new TurnCompletedEvent(USER, SESSION));
        verify(memoryMapper, times(1)).insert(any(Memory.class));
    }

    private Memory row(String id, MemoryType type, String key, String value) {
        Memory row = new Memory();
        row.setId(id);
        row.setUserId(USER);
        row.setType(type);
        row.setMkey(key);
        row.setMvalue(value);
        row.setStatus(MemoryStatus.ACTIVE);
        row.setObservedAt(LocalDateTime.of(2026, 11, 1, 10, 0));
        row.setUpdatedAt(LocalDateTime.of(2026, 11, 1, 10, 0));
        return row;
    }
}
