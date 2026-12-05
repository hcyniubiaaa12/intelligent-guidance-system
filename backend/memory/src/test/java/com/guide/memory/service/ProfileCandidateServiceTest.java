package com.guide.memory.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.guide.auth.dto.HealthProfileDTO;
import com.guide.auth.enums.HealthTagType;
import com.guide.auth.service.HealthProfileService;
import com.guide.auth.service.SysConfigService;
import com.guide.auth.support.MedicationEntry;
import com.guide.auth.support.SurgeryEntry;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.memory.MpTableInfoTestSupport;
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
import com.guide.memory.service.ProfileCandidateService.ProfileSnapshot;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 档案候选的确认流：档案编号快照、add/remove 落库与去重、实时对账隐藏、接受（追加/精确移除）、拒绝与过期。
 */
class ProfileCandidateServiceTest {

    private static final String USER = "u1";

    private ProfileCandidateMapper candidateMapper;
    private HealthProfileService healthProfileService;
    private MemoryLogService memoryLogService;
    private SysConfigService sysConfigService;
    private ProfileCandidateService service;

    @BeforeAll
    static void initTableInfo() {
        MpTableInfoTestSupport.init(ProfileCandidate.class);
    }

    @BeforeEach
    void setUp() {
        candidateMapper = mock(ProfileCandidateMapper.class);
        healthProfileService = mock(HealthProfileService.class);
        memoryLogService = mock(MemoryLogService.class);
        sysConfigService = mock(SysConfigService.class);
        service = new ProfileCandidateService(candidateMapper, healthProfileService,
                memoryLogService, sysConfigService);

        when(healthProfileService.getProfile(USER)).thenReturn(emptyProfile());
        when(candidateMapper.selectList(any())).thenReturn(List.of());
        when(candidateMapper.update(isNull(), any())).thenReturn(1);
        when(sysConfigService.getInt(SysConfigService.KEY_MEMORY_CANDIDATE_EXPIRE_DAYS,
                SysConfigService.DEFAULT_MEMORY_CANDIDATE_EXPIRE_DAYS)).thenReturn(30);
    }

    // ---------- 档案编号快照 ----------

    @Test
    @DisplayName("编号快照：标签/结构化条目与 ≤20 字自由文本分词进入可编号清单，>20 字长句只读不编号")
    void buildProfileSnapshotSplitsShortTermsAndProtectsLongNotes() {
        HealthProfileDTO.ProfileVO profile = emptyProfile();
        profile.setAllergyTags(List.of("海鲜"));
        profile.setAllergyOther("芒果、花生、" + "对春秋季柳絮花粉接触后容易出现皮肤红疹瘙痒反应");
        profile.setMedicationEntries(List.of(
                new MedicationEntry("二甲双胍", "2024-01", null),
                new MedicationEntry("氯吡格雷", "2023-01", "2024-06")));
        profile.setSurgeryEntries(List.of(new SurgeryEntry("心脏手术", null)));
        when(healthProfileService.getProfile(USER)).thenReturn(profile);

        ProfileSnapshot snapshot = service.buildProfileSnapshot(USER);

        assertThat(snapshot.items()).hasSize(6);
        assertThat(snapshot.items().get(0).field()).isEqualTo(CandidateField.ALLERGY);
        assertThat(snapshot.items().get(0).value()).isEqualTo("海鲜");
        assertThat(snapshot.items().get(1).value()).isEqualTo("芒果");
        assertThat(snapshot.items().get(2).value()).isEqualTo("花生");
        assertThat(snapshot.items().get(3).value()).isEqualTo("二甲双胍");
        assertThat(snapshot.items().get(4).value()).isEqualTo("氯吡格雷");
        assertThat(snapshot.items().get(5).value()).isEqualTo("心脏手术");

        assertThat(snapshot.readonlyNotes())
                .containsExactly("[过敏] 对春秋季柳絮花粉接触后容易出现皮肤红疹瘙痒反应");

        String text = snapshot.formatForPrompt();
        assertThat(text).contains("1. [过敏] 海鲜")
                .contains("4. [用药] 二甲双胍（2024-01至今）")
                .contains("5. [用药] 氯吡格雷（2023-01至2024-06，已停药）")
                .contains("6. [手术] 心脏手术（时间未填）")
                .contains("补充备注（只读，不可编号移除）：");
    }

    // ---------- 落候选 ----------

    @Test
    @DisplayName("add 候选落库：op=add、relation 与 compareNote 正确写入")
    void savesAddCandidate() {
        service.saveReconciledCandidates(USER, List.of(
                new ProfileAdd(CandidateField.MEDICATION, "氨氯地平", CandidateRelation.SUPPLEMENT,
                        "2024-03", "档案仅记录降压药，此项更具体", "我开始吃氨氯地平", new BigDecimal("0.9"))),
                List.of());

        ArgumentCaptor<ProfileCandidate> captor = ArgumentCaptor.forClass(ProfileCandidate.class);
        verify(candidateMapper).insert(captor.capture());
        ProfileCandidate saved = captor.getValue();
        assertThat(saved.getUserId()).isEqualTo(USER);
        assertThat(saved.getField()).isEqualTo(CandidateField.MEDICATION);
        assertThat(saved.getOp()).isEqualTo(CandidateOp.ADD);
        assertThat(saved.getValue()).isEqualTo("氨氯地平");
        assertThat(saved.getOccurredOn()).isEqualTo("2024-03");
        assertThat(saved.getRelation()).isEqualTo(CandidateRelation.SUPPLEMENT);
        assertThat(saved.getCompareNote()).isEqualTo("档案仅记录降压药，此项更具体");
        assertThat(saved.getStatus()).isEqualTo(CandidateStatus.PENDING);
    }

    @Test
    @DisplayName("remove 候选落库：仅当目标确实在档案中时写入，固定标 conflict；目标不在档案跳过")
    void savesRemoveCandidateOnlyWhenFactExistsInProfile() {
        HealthProfileDTO.ProfileVO profile = emptyProfile();
        profile.setAllergyTags(List.of("海鲜"));
        when(healthProfileService.getProfile(USER)).thenReturn(profile);

        service.saveReconciledCandidates(USER, List.of(), List.of(
                new ProfileRemove(1, CandidateField.ALLERGY, "海鲜", "患者否认海鲜过敏", "我对海鲜不过敏", new BigDecimal("0.95")),
                new ProfileRemove(2, CandidateField.ALLERGY, "芒果", "档案无芒果", "我对芒果不过敏", new BigDecimal("0.95"))
        ));

        ArgumentCaptor<ProfileCandidate> captor = ArgumentCaptor.forClass(ProfileCandidate.class);
        verify(candidateMapper).insert(captor.capture());
        ProfileCandidate saved = captor.getValue();
        assertThat(saved.getOp()).isEqualTo(CandidateOp.REMOVE);
        assertThat(saved.getField()).isEqualTo(CandidateField.ALLERGY);
        assertThat(saved.getValue()).isEqualTo("海鲜");
        assertThat(saved.getRelation()).isEqualTo(CandidateRelation.CONFLICT);
        assertThat(saved.getCompareNote()).isEqualTo("患者否认海鲜过敏");
        assertThat(saved.getOccurredOn()).isNull();
    }

    @Test
    @DisplayName("同值已在档案完整覆盖 / 曾被同动作拒绝 / 已有同动作 pending：不重复插入")
    void skipsCoveredOrDuplicateProposals() {
        HealthProfileDTO.ProfileVO profile = emptyProfile();
        profile.setAllergyTags(List.of("青霉素"));
        when(healthProfileService.getProfile(USER)).thenReturn(profile);

        service.saveReconciledCandidates(USER, List.of(
                new ProfileAdd(CandidateField.ALLERGY, "青霉素", CandidateRelation.NEW,
                        null, null, "我对青霉素过敏", new BigDecimal("0.9"))),
                List.of());
        verify(candidateMapper, never()).insert(any(ProfileCandidate.class));

        when(healthProfileService.getProfile(USER)).thenReturn(emptyProfile());
        when(candidateMapper.selectList(any())).thenReturn(List.of(
                candidate("c-old", USER, CandidateField.ALLERGY, CandidateOp.ADD, "青霉素", CandidateStatus.REJECTED)));
        service.saveReconciledCandidates(USER, List.of(
                new ProfileAdd(CandidateField.ALLERGY, "青霉素", CandidateRelation.NEW,
                        null, null, "我对青霉素过敏", new BigDecimal("0.9"))),
                List.of());
        verify(candidateMapper, never()).insert(any(ProfileCandidate.class));
    }

    // ---------- 接受 / 拒绝 ----------

    @Test
    @DisplayName("接受 add 候选：支持先改再收，写档案并记 PROMOTE 审计")
    void acceptsAddCandidateWithEditedValue() {
        when(candidateMapper.selectById("c1")).thenReturn(
                candidate("c1", USER, CandidateField.ALLERGY, CandidateOp.ADD, "青霉素", CandidateStatus.PENDING));

        service.accept(USER, "c1", " 青霉素类 ");

        verify(healthProfileService).appendProfileFact(USER, HealthTagType.ALLERGY, "青霉素类", null);
        assertStatusUpdatedTo(CandidateStatus.ACCEPTED);
        verify(memoryLogService).append("c1", USER, MemoryOp.PROMOTE, "青霉素", "青霉素类", MemoryActor.USER);
    }

    @Test
    @DisplayName("接受 remove 候选：忽略外部传入的改写值，锁死库内精确原值调 removeProfileFact 并记 DELETE 审计")
    void acceptsRemoveCandidateLocksOriginalValue() {
        ProfileCandidate row = candidate("c-rm", USER, CandidateField.SURGERY, CandidateOp.REMOVE,
                "心脏手术", CandidateStatus.PENDING);
        when(candidateMapper.selectById("c-rm")).thenReturn(row);

        service.accept(USER, "c-rm", "心脏病手术");

        verify(healthProfileService).removeProfileFact(USER, HealthTagType.SURGERY, "心脏手术");
        verify(healthProfileService, never()).appendProfileFact(anyString(), any(), anyString(), any());
        assertStatusUpdatedTo(CandidateStatus.ACCEPTED);
        verify(memoryLogService).append("c-rm", USER, MemoryOp.DELETE, "心脏手术", null, MemoryActor.USER);
    }

    @Test
    @DisplayName("改后的值为空 / 超 60 字：拒绝，不写档案、不改状态")
    void rejectsInvalidEditedValue() {
        when(candidateMapper.selectById("c1")).thenReturn(
                candidate("c1", USER, CandidateField.ALLERGY, CandidateOp.ADD, "青霉素", CandidateStatus.PENDING));

        assertThatThrownBy(() -> service.accept(USER, "c1", "   "))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode());
        assertThatThrownBy(() -> service.accept(USER, "c1", "青".repeat(61)))
                .isInstanceOf(BizException.class);
        verify(healthProfileService, never()).appendProfileFact(anyString(), any(), anyString(), any());
        verify(candidateMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("拒绝 / 越权 / 非 pending：正确守门")
    void rejectsForeignOrNonPendingCandidate() {
        when(candidateMapper.selectById("c1")).thenReturn(
                candidate("c1", USER, CandidateField.ALLERGY, CandidateOp.REMOVE, "海鲜", CandidateStatus.PENDING));
        service.reject(USER, "c1");
        verify(healthProfileService, never()).removeProfileFact(anyString(), any(), anyString());
        assertStatusUpdatedTo(CandidateStatus.REJECTED);

        when(candidateMapper.selectById("mine")).thenReturn(
                candidate("mine", "u2", CandidateField.ALLERGY, CandidateOp.ADD, "青霉素", CandidateStatus.PENDING));
        assertThatThrownBy(() -> service.accept(USER, "mine", null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.MEMORY_CANDIDATE_NOT_FOUND.getCode());
    }

    // ---------- 列表与实时对账 ----------

    @Test
    @DisplayName("列表实时对账：remove 卡片置顶并下发 op=remove；已被患者手动删除的 remove 卡片自动隐藏")
    void listReconcilesAddAndRemoveAgainstLatestProfile() {
        HealthProfileDTO.ProfileVO profile = emptyProfile();
        profile.setAllergyTags(new ArrayList<>(List.of("海鲜", "青霉素")));
        profile.setMedicationEntries(new ArrayList<>(List.of(
                new MedicationEntry("二甲双胍", null, null))));
        when(healthProfileService.getProfile(USER)).thenReturn(profile);

        ProfileCandidate activeRemove = candidate("rm-seafood", USER, CandidateField.ALLERGY, CandidateOp.REMOVE,
                "海鲜", CandidateStatus.PENDING, LocalDateTime.of(2026, 11, 10, 9, 0));
        activeRemove.setRelation(CandidateRelation.CONFLICT);
        activeRemove.setCompareNote("患者明确否认海鲜过敏");

        // 患者已经手动把花生删掉了，这条 remove 应当实时隐藏
        ProfileCandidate staleRemove = candidate("rm-peanut", USER, CandidateField.ALLERGY, CandidateOp.REMOVE,
                "花生", CandidateStatus.PENDING, LocalDateTime.of(2026, 11, 13, 9, 0));

        // 患者已经手动加过青霉素，这条 add 应当实时隐藏
        ProfileCandidate coveredAdd = candidate("add-penicillin", USER, CandidateField.ALLERGY, CandidateOp.ADD,
                "青霉素", CandidateStatus.PENDING, LocalDateTime.of(2026, 11, 12, 9, 0));

        ProfileCandidate supplementAdd = candidate("supp-med", USER, CandidateField.MEDICATION, CandidateOp.ADD,
                "二甲双胍", CandidateStatus.PENDING, LocalDateTime.of(2026, 11, 11, 9, 0));
        supplementAdd.setOccurredOn("2024-03");
        supplementAdd.setRelation(CandidateRelation.SUPPLEMENT);
        supplementAdd.setCompareNote("档案缺开始月份");

        when(candidateMapper.selectList(any())).thenReturn(List.of(
                staleRemove, coveredAdd, supplementAdd, activeRemove));

        List<MemoryDTO.CandidateItemVO> items = service.list(USER);

        assertThat(items).extracting(MemoryDTO.CandidateItemVO::getId)
                .containsExactly("rm-seafood", "supp-med");
        assertThat(items.get(0).getOp()).isEqualTo("remove");
        assertThat(items.get(0).getOpLabel()).isEqualTo("建议移除");
        assertThat(items.get(0).isConflict()).isTrue();
        assertThat(items.get(0).getRelation()).isEqualTo("conflict");
        assertThat(items.get(1).getOp()).isEqualTo("add");
        assertThat(items.get(1).getOpLabel()).isEqualTo("新增");
        assertThat(items.get(1).getRelation()).isEqualTo("supplement");
    }

    // ---------- 过期 ----------

    @Test
    @DisplayName("30 天未处理：把 pending 超期项标 expired，返回影响行数")
    void expiresPendingOlderThanConfiguredDays() {
        when(candidateMapper.update(isNull(), any())).thenReturn(2);
        LocalDateTime now = LocalDateTime.of(2026, 11, 14, 12, 0);

        int expired = service.expireOverdue(now);

        assertThat(expired).isEqualTo(2);
        LambdaUpdateWrapper<ProfileCandidate> wrapper = capturedCandidateUpdate();
        assertThat(wrapper.getParamNameValuePairs().values())
                .contains(CandidateStatus.EXPIRED, now.minusDays(30));
    }

    // ---------- 夹具 ----------

    private void assertStatusUpdatedTo(CandidateStatus expected) {
        LambdaUpdateWrapper<ProfileCandidate> wrapper = capturedCandidateUpdate();
        assertThat(wrapper.getSqlSet()).contains("status");
        assertThat(wrapper.getParamNameValuePairs().values()).contains(expected);
    }

    @SuppressWarnings("unchecked")
    private LambdaUpdateWrapper<ProfileCandidate> capturedCandidateUpdate() {
        ArgumentCaptor<Wrapper<ProfileCandidate>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(candidateMapper).update(isNull(), captor.capture());
        LambdaUpdateWrapper<ProfileCandidate> wrapper =
                (LambdaUpdateWrapper<ProfileCandidate>) captor.getValue();
        wrapper.getSqlSet();
        wrapper.getSqlSegment();
        return wrapper;
    }

    private ProfileCandidate candidate(String id, String userId, CandidateField field, CandidateOp op,
                                       String value, CandidateStatus status) {
        return candidate(id, userId, field, op, value, status, LocalDateTime.now());
    }

    private ProfileCandidate candidate(String id, String userId, CandidateField field, CandidateOp op,
                                       String value, CandidateStatus status, LocalDateTime createdAt) {
        ProfileCandidate row = new ProfileCandidate();
        row.setId(id);
        row.setUserId(userId);
        row.setField(field);
        row.setOp(op);
        row.setValue(value);
        row.setSourceQuote("我对青霉素过敏");
        row.setStatus(status);
        row.setCreatedAt(createdAt);
        row.setDeleted(0);
        return row;
    }

    private HealthProfileDTO.ProfileVO emptyProfile() {
        HealthProfileDTO.ProfileVO vo = new HealthProfileDTO.ProfileVO();
        vo.setAllergyTags(new ArrayList<>());
        vo.setMedicationEntries(new ArrayList<>());
        vo.setSurgeryEntries(new ArrayList<>());
        return vo;
    }
}
