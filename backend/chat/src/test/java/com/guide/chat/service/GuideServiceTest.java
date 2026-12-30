package com.guide.chat.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.auth.service.SysConfigService;
import com.guide.auth.support.HealthProfileAssembler;
import com.guide.auth.support.MedicationEntry;
import com.guide.auth.support.SurgeryEntry;
import com.guide.chat.dto.ChatDTO;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.enums.RegisterSource;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.mapper.ChatSessionMapper;
import com.guide.chat.mapper.GuideRecordMapper;
import com.guide.chat.support.RecommendableDepts;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.common.model.ChunkHit;
import com.guide.common.model.MemoryHit;
import com.guide.kb.entity.Dept;
import com.guide.kb.service.DeptService;
import com.guide.rag.dto.RagAnswer;
import com.guide.rag.dto.RagContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 证据快照 profile 节点（单据 04）写侧单测。
 *
 * <p>断言对象是**落库的 evidence JSON**：profile 节点要能还原"系统当时看到了什么"——
 * 待注入文本（模型看到的）+ 检索用串（检索用到的）+ 结构化档案（患者当时填的）三者齐全。
 *
 * <p>核心验收是「档案可变、导诊记录不可改」：快照在结论落库当刻定稿，写的就是**当时那一份**。
 * 两次导诊用不同档案，各自快照互不影响——第二份档案不会污染第一条记录（这正是"改档案回改历史"
 * 要防的事）。无档案 ⇒ 节点为 null，快照除多一个空节点外与今天逐字节一致。
 */
class GuideServiceTest {

    private GuideRecordMapper guideRecordMapper;
    private ChatSessionMapper sessionMapper;
    private DeptService deptService;
    private RecommendableDepts recommendableDepts;
    private GuideService service;

    @BeforeEach
    void setUp() {
        guideRecordMapper = mock(GuideRecordMapper.class);
        sessionMapper = mock(ChatSessionMapper.class);
        deptService = mock(DeptService.class);
        recommendableDepts = mock(RecommendableDepts.class);
        SysConfigService sysConfigService = mock(SysConfigService.class);

        Dept dept = dept("d-cardio", "心血管内科");
        when(recommendableDepts.list()).thenReturn(List.of(dept));
        when(deptService.listEnabled()).thenReturn(List.of(dept));
        when(sysConfigService.getDouble(anyString(), anyDouble())).thenReturn(0.5);

        service = new GuideService(guideRecordMapper, sessionMapper, deptService,
                recommendableDepts, sysConfigService, new ObjectMapper());
    }

    @Test
    @DisplayName("profile 节点：待注入文本 + 结构化档案内容；档案退出检索后不再写检索用串")
    void writesProfileNodeWithoutRecallQuery() {
        HealthProfileAssembler.Profile structure = new HealthProfileAssembler.Profile(
                "male", 1980, "45-59",
                List.of("2型糖尿病"), null,
                List.of(new MedicationEntry("二甲双胍", "2024-03", null)), null,
                List.of("青霉素类"), "对海鲜过敏",
                List.of(new SurgeryEntry("阑尾切除术", "2024-05")), null);
        GuideService.ProfileSnapshot snapshot = new GuideService.ProfileSnapshot(
                "男、1980 年出生、过敏：青霉素类、对海鲜过敏、近期用药：二甲双胍（2024-03 至今）", structure);

        service.saveConclusion(session("s1"), answer(), context(), "raw-output", snapshot);

        JsonNode profile = capturedEvidence(1).path("profile");
        assertThat(profile.isObject()).isTrue();
        assertThat(profile.path("text").asText())
                .isEqualTo("男、1980 年出生、过敏：青霉素类、对海鲜过敏、近期用药：二甲双胍（2024-03 至今）");
        // 新快照不再写 profile.query：档案已退出检索，留一个检索用串只会诱导后人把它重新接回去。
        // 老快照里的 query 仍可安全读取（RecordService 只读 text，见 RecordServiceTest）。
        assertThat(profile.has("query")).isFalse();

        JsonNode content = profile.path("content");
        assertThat(content.path("gender").asText()).isEqualTo("male");
        assertThat(content.path("birthYear").asInt()).isEqualTo(1980);
        assertThat(content.path("ageRange").asText()).isEqualTo("45-59");
        assertThat(content.path("historyTags").get(0).asText()).isEqualTo("2型糖尿病");
        assertThat(content.path("allergyTags").get(0).asText()).isEqualTo("青霉素类");
        assertThat(content.path("allergyOther").asText()).isEqualTo("对海鲜过敏");
        assertThat(content.path("historyOther").isNull()).isTrue();
        // 用药/手术写对象数组（含时间）：审核回放要看得出"当时说的是近期还是已停/既往"
        JsonNode medication = content.path("medicationTags").get(0);
        assertThat(medication.path("value").asText()).isEqualTo("二甲双胍");
        assertThat(medication.path("startedOn").asText()).isEqualTo("2024-03");
        assertThat(medication.path("endedOn").isNull()).isTrue();
        JsonNode surgery = content.path("surgeryTags").get(0);
        assertThat(surgery.path("value").asText()).isEqualTo("阑尾切除术");
        assertThat(surgery.path("occurredOn").asText()).isEqualTo("2024-05");
    }

    @Test
    @DisplayName("agent_trace 节点：只写工具摘要（seq/tool/status/latencyMs/traceId），不复制大结果")
    void writesAgentTraceNode() {
        List<GuideService.AgentTraceNode> traces = List.of(
                new GuideService.AgentTraceNode(1, "rag_search", "ok", 820, "t1"),
                new GuideService.AgentTraceNode(2, "recent_visits", "error", 12, "t2"));

        service.saveConclusion(session("s1"), answer(), context(), "raw-output",
                new GuideService.ProfileSnapshot(null, null), traces);

        JsonNode agentTrace = capturedEvidence(1).path("agent_trace");
        assertThat(agentTrace.isArray()).isTrue();
        assertThat(agentTrace).hasSize(2);
        assertThat(agentTrace.get(0).path("seq").asInt()).isEqualTo(1);
        assertThat(agentTrace.get(0).path("tool").asText()).isEqualTo("rag_search");
        assertThat(agentTrace.get(0).path("status").asText()).isEqualTo("ok");
        assertThat(agentTrace.get(0).path("latencyMs").asInt()).isEqualTo(820);
        assertThat(agentTrace.get(0).path("traceId").asText()).isEqualTo("t1");
        // 快照只存摘要：完整结果在 chat_tool_trace，不在 evidence 里复制
        assertThat(agentTrace.get(0).has("result")).isFalse();
    }

    @Test
    @DisplayName("agent 结论轮没调工具：agent_trace 写空数组（与旧链路的「没有该节点」可区分）")
    void emptyAgentTraceStillWritesNode() {
        service.saveConclusion(session("s1"), answer(), context(), "raw-output",
                new GuideService.ProfileSnapshot(null, null), List.of());

        JsonNode agentTrace = capturedEvidence(1).path("agent_trace");
        assertThat(agentTrace.isArray()).isTrue();
        assertThat(agentTrace).isEmpty();
    }

    @Test
    @DisplayName("旧链路（5 参）不写 agent_trace 节点：证据快照与今天逐字节一致")
    void legacyEvidenceHasNoAgentTrace() {
        service.saveConclusion(session("s1"), answer(), context(), "raw-output",
                new GuideService.ProfileSnapshot(null, null));

        assertThat(capturedEvidence(1).has("agent_trace")).isFalse();
    }

    @Test
    @DisplayName("无档案：profile 节点为 null（回归——快照除多一个空节点外与今天一致）")
    void emptyProfileYieldsNullNode() {
        service.saveConclusion(session("s1"), answer(), context(), "raw-output",
                new GuideService.ProfileSnapshot(null, null));

        JsonNode evidence = capturedEvidence(1);
        assertThat(evidence.has("profile")).isTrue();
        assertThat(evidence.path("profile").isNull()).isTrue();
    }

    @Test
    @DisplayName("档案快照是「当时那一份」：两次导诊用不同档案，各留各的（改档案不回改历史）")
    void eachRecordKeepsItsOwnProfile() {
        service.saveConclusion(session("s1"), answer(), context(), "raw-1",
                new GuideService.ProfileSnapshot("糖尿病史", structure("2型糖尿病")));
        service.saveConclusion(session("s2"), answer(), context(), "raw-2",
                new GuideService.ProfileSnapshot("高血压史", structure("高血压")));

        List<JsonNode> evidences = capturedEvidences(2);
        assertThat(evidences.get(0).path("profile").path("text").asText()).isEqualTo("糖尿病史");
        assertThat(evidences.get(1).path("profile").path("text").asText()).isEqualTo("高血压史");
        // 第二条改用别的档案后，第一条快照纹丝不动——这正是本单据要防的"回改历史"
        assertThat(evidences.get(0).path("profile").path("content").path("historyTags").get(0).asText())
                .isEqualTo("2型糖尿病");
        assertThat(evidences.get(1).path("profile").path("content").path("historyTags").get(0).asText())
                .isEqualTo("高血压");
    }

    @Test
    @DisplayName("推荐校验只接受可推荐科室：模型输出的零切片科室被过滤，可推荐科室保留")
    void zeroChunkDeptIsFiltered() {
        RagAnswer answer = new RagAnswer(RagAnswer.Verdict.RECOMMEND, "建议先到心血管内科。",
                List.of(new RagAnswer.DeptCandidate("老年医学科", 0.7),
                        new RagAnswer.DeptCandidate("心血管内科", 0.6)),
                "老年多病共存", List.of(), 0.7, true);

        service.saveConclusion(session("s1"), answer, context(), "raw-output",
                new GuideService.ProfileSnapshot(null, null));

        GuideRecord record = capturedRecord(1);
        assertThat(record.getRecDeptId()).isEqualTo("d-cardio");
        assertThat(record.getRecTop3()).doesNotContain("老年医学科").contains("心血管内科");
    }

    @Test
    @DisplayName("Top3 被滤光（全为零切片科室）⇒ 走既有兜底路径：回落检索片段所属科室、低置信度")
    void allFilteredFallsBackToChunkDept() {
        RagAnswer answer = new RagAnswer(RagAnswer.Verdict.RECOMMEND, "建议先到老年医学科。",
                List.of(new RagAnswer.DeptCandidate("老年医学科", 0.7)),
                "老年多病共存", List.of(), 0.7, true);
        when(deptService.getById("d-cardio")).thenReturn(dept("d-cardio", "心血管内科"));

        service.saveConclusion(session("s1"), answer, contextWithCardioChunk(), "raw-output",
                new GuideService.ProfileSnapshot(null, null));

        GuideRecord record = capturedRecord(1);
        assertThat(record.getRecDeptId()).isEqualTo("d-cardio");
        assertThat(record.getConfidence()).isNull();        // 兜底科室无置信度
        assertThat(record.getLowConfidence()).isEqualTo(1); // 分流进盲区榜
    }

    @Test
    @DisplayName("没有已完成文档的科室即使启用且曾被检索到，也不能在低置信度兜底中重新入选")
    void fallbackCannotBypassRecommendableDepts() {
        when(recommendableDepts.list()).thenReturn(List.of());
        when(deptService.getById("d-cardio")).thenReturn(dept("d-cardio", "心血管内科"));

        for (RagContext evidence : List.of(contextWithCardioChunk(), context())) {
            assertThatThrownBy(() -> service.saveConclusion(session("s1"), answer(), evidence, "raw",
                    new GuideService.ProfileSnapshot(null, null)))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.getCode()).isEqualTo(ErrorCode.RAG_EMPTY.getCode()));
        }
        verify(guideRecordMapper, never()).insert(any(GuideRecord.class));
    }

    @Test
    void lateConclusionCannotWriteAfterBooking() {
        when(sessionMapper.lockOngoingRound("s1")).thenReturn(null);
        assertThatThrownBy(() -> service.saveConclusion(session("s1"), answer(), context(), "raw",
                new GuideService.ProfileSnapshot(null, null)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.SESSION_CLOSED.getCode());
        verify(guideRecordMapper, never()).insert(any(GuideRecord.class));
        verify(sessionMapper, never()).markConclusion(any());
    }

    @Test
    @DisplayName("出卡即归零追问预算：ask_round 语义重定义为「距最近一张结论卡已追问几轮」（工单 05 ②）")
    void conclusionResetsAskRound() {
        ChatSession asked = session("s1");
        asked.setAskRound(3); // 常见路径：预算用满才拿到结论

        service.saveConclusion(asked, answer(), context(), "raw-output",
                new GuideService.ProfileSnapshot(null, null));

        verify(sessionMapper).lockOngoingRound("s1");
        verify(sessionMapper).markConclusion("s1");
        verify(sessionMapper, never()).updateById(any(ChatSession.class));
        assertThat(asked.getHasResult()).isEqualTo(1);
        assertThat(asked.getAskRound()).isZero();
    }

    // —— 档案硬警报（工单 10）——

    @Test
    @DisplayName("规则警报随 result 下发，并原样写进证据快照 alerts 节点")
    void ruleAlertIsPublishedAndSnapshotted() {
        GuideService.ProfileSnapshot snapshot = new GuideService.ProfileSnapshot(
                "男、过敏：青霉素类", profileWithAllergy("青霉素类"));

        GuideService.Conclusion conclusion = service.saveConclusion(session("s1"), answer(),
                contextWith("青霉素皮试阳性者禁用阿莫西林。"), "raw-output", snapshot);

        List<ChatDTO.AlertVO> alerts = conclusion.payload().alerts();
        assertThat(alerts).hasSize(1);
        ChatDTO.AlertVO alert = alerts.get(0);
        assertThat(alert.level()).isEqualTo("hard");
        assertThat(alert.source()).isEqualTo("rule");
        assertThat(alert.anchor()).isEqualTo("field:allergy");
        assertThat(alert.text()).contains("过敏史").contains("青霉素类").contains("青霉素");

        JsonNode snapshotAlerts = capturedEvidence(1).path("alerts");
        assertThat(snapshotAlerts.isArray()).as("快照必须有 alerts 节点（空也写空数组）").isTrue();
        assertThat(snapshotAlerts.get(0).path("text").asText()).isEqualTo(alert.text());
        assertThat(snapshotAlerts.get(0).path("level").asText()).isEqualTo("hard");
        assertThat(snapshotAlerts.get(0).path("anchor").asText()).isEqualTo("field:allergy");
    }

    @Test
    @DisplayName("无冲突：结果体与快照都不出警报，前端不渲染空警示条")
    void noConflictYieldsEmptyAlerts() {
        GuideService.Conclusion conclusion = service.saveConclusion(session("s1"), answer(),
                contextWith("上腹部疼痛可考虑胃炎。"), "raw-output",
                new GuideService.ProfileSnapshot("过敏：青霉素类", profileWithAllergy("青霉素类")));

        assertThat(conclusion.payload().alerts()).isEmpty();
        JsonNode snapshotAlerts = capturedEvidence(1).path("alerts");
        assertThat(snapshotAlerts.isArray()).isTrue();
        assertThat(snapshotAlerts).isEmpty();
    }

    @Test
    @DisplayName("模型警报注号越界：丢弃（解析层看不到召回条数，范围校验在 chat 层）")
    void modelAlertWithOutOfRangeCiteIsDropped() {
        RagAnswer answer = answerWithAlerts(new RagAnswer.Alert("片段提示与过敏史冲突", 9, null));

        GuideService.Conclusion conclusion = service.saveConclusion(session("s1"), answer,
                contextWith("上腹部疼痛可考虑胃炎。"), "raw-output",
                new GuideService.ProfileSnapshot(null, null));

        assertThat(conclusion.payload().alerts()).isEmpty();
    }

    @Test
    @DisplayName("模型警报带档案字段锚点：保留并转成 field 锚点，来源标 model")
    void modelAlertWithFieldAnchorIsKept() {
        RagAnswer answer = answerWithAlerts(
                new RagAnswer.Alert("片段提到的手术与您的近期手术相关", null, "surgery"));

        GuideService.Conclusion conclusion = service.saveConclusion(session("s1"), answer,
                contextWith("上腹部疼痛可考虑胃炎。"), "raw-output",
                new GuideService.ProfileSnapshot(null, null));

        assertThat(conclusion.payload().alerts()).hasSize(1);
        ChatDTO.AlertVO alert = conclusion.payload().alerts().get(0);
        assertThat(alert.level()).isEqualTo("hard");
        assertThat(alert.source()).isEqualTo("model");
        assertThat(alert.anchor()).isEqualTo("field:surgery");
        assertThat(alert.text()).contains("近期手术");
    }

    @Test
    @DisplayName("合并：规则警报优先；模型与规则同文案去重；模型补充排后；总上限 3 条")
    void ruleAlertsFirstDedupedAndCapped() {
        HealthProfileAssembler.Profile profile = new HealthProfileAssembler.Profile(
                null, null, null, List.of(), null, List.of(), null,
                List.of("青霉素类", "磺胺类"), null, List.of(), null);
        RagAnswer answer = answerWithAlerts(
                // 与规则第 1 条逐字相同 ⇒ 必须去重，不能出现两条一样的警报
                new RagAnswer.Alert("与您的过敏史「青霉素类」相关：知识片段提到青霉素，请务必向医生说明过敏史。", 1, null),
                new RagAnswer.Alert("模型补充：片段还提到磺胺类", null, "allergy"));

        GuideService.Conclusion conclusion = service.saveConclusion(session("s1"), answer,
                contextWith("青霉素、磺胺都在这一段里。"), "raw-output",
                new GuideService.ProfileSnapshot("过敏：青霉素类、磺胺类", profile));

        List<ChatDTO.AlertVO> alerts = conclusion.payload().alerts();
        assertThat(alerts).hasSize(3);
        assertThat(alerts).extracting(ChatDTO.AlertVO::source)
                .as("两条规则在前，模型补充在后")
                .containsExactly("rule", "rule", "model");
        assertThat(alerts.get(0).text()).contains("青霉素类");
        assertThat(alerts.get(1).text()).contains("磺胺类");
        assertThat(alerts.get(2).text()).contains("模型补充");
    }

    // —— 稳定背景相关提醒（工单 11）——

    @Test
    @DisplayName("背景命中产出一条「相关」提醒：advisory、带 memoryId 与 memory 锚点，不写禁忌")
    void memoryHitYieldsAdvisory() {
        MemoryHit memory = new MemoryHit("m1", "background_health", "慢病", "2型糖尿病", 0.86, "我有糖尿病", null);

        GuideService.Conclusion conclusion = service.saveConclusion(session("s1"), answer(),
                contextWithMemory("\n\n【长期记忆】\n- 患者长期背景：2型糖尿病", "胸口闷", 0.70, memory),
                "raw-output", new GuideService.ProfileSnapshot(null, null));

        List<ChatDTO.AlertVO> alerts = conclusion.payload().alerts();
        assertThat(alerts).hasSize(1);
        ChatDTO.AlertVO alert = alerts.get(0);
        assertThat(alert.level()).isEqualTo("advisory");
        assertThat(alert.source()).isEqualTo("memory");
        assertThat(alert.memoryId()).isEqualTo("m1");
        assertThat(alert.anchor()).isEqualTo("memory:m1");
        assertThat(alert.text()).contains("相关").contains("2型糖尿病");
        // 只报「相关」：一句背景不是医学结论，绝不能写成禁忌
        assertThat(alert.text()).doesNotContain("禁忌").doesNotContain("不能");

        JsonNode snapshotAlert = capturedEvidence(1).path("alerts").get(0);
        assertThat(snapshotAlert.path("memoryId").asText()).isEqualTo("m1");
        assertThat(snapshotAlert.path("anchor").asText()).isEqualTo("memory:m1");
    }

    @Test
    @DisplayName("指不回具体记忆条目的提醒丢弃：id 为空/空白都不成提醒")
    void memoryHitWithoutIdIsDropped() {
        MemoryHit noId = new MemoryHit(null, "background_health", "慢病", "2型糖尿病", 0.9, null, null);
        MemoryHit blankId = new MemoryHit("  ", "background_health", "慢病", "高血压", 0.8, null, null);

        GuideService.Conclusion conclusion = service.saveConclusion(session("s1"), answer(),
                contextWithMemory("\n\n【长期记忆】\n- 患者长期背景：2型糖尿病", "胸口闷", 0.70,
                        noId, blankId),
                "raw-output", new GuideService.ProfileSnapshot(null, null));

        assertThat(conclusion.payload().alerts()).isEmpty();
    }

    @Test
    @DisplayName("硬警报优先占名额：规则 3 条已满时，记忆提醒整体丢弃")
    void hardAlertsTakePrecedenceOverAdvisories() {
        HealthProfileAssembler.Profile profile = new HealthProfileAssembler.Profile(
                null, null, null, List.of(), null, List.of(), null,
                List.of("青霉素类", "磺胺类", "头孢类"), null, List.of(), null);
        MemoryHit memory = new MemoryHit("m1", "background_health", "慢病", "2型糖尿病", 0.86, null, null);

        GuideService.Conclusion conclusion = service.saveConclusion(session("s1"), answer(),
                contextWithMemory("\n\n【长期记忆】\n- 患者长期背景：2型糖尿病", "胸口闷", 0.70,
                        "青霉素、磺胺、头孢都在这一段里。", memory),
                "raw-output", new GuideService.ProfileSnapshot("过敏：青霉素类、磺胺类、头孢类", profile));

        List<ChatDTO.AlertVO> alerts = conclusion.payload().alerts();
        assertThat(alerts).hasSize(3);
        assertThat(alerts).extracting(ChatDTO.AlertVO::source).containsOnly("rule");
    }

    @Test
    @DisplayName("合并顺序：规则 → 记忆提醒 → 模型补充；合计 3 条，满了模型也丢")
    void advisoriesSitBetweenRuleAndModelAlerts() {
        RagAnswer answer = answerWithAlerts(
                new RagAnswer.Alert("模型补充：片段提到磺胺类", null, "allergy"));
        MemoryHit memory = new MemoryHit("m1", "background_health", "慢病", "2型糖尿病", 0.86, null, null);

        GuideService.Conclusion conclusion = service.saveConclusion(session("s1"), answer,
                contextWithMemory("\n\n【长期记忆】\n- 患者长期背景：2型糖尿病", "胸口闷", 0.70,
                        "青霉素皮试阳性者禁用阿莫西林。", memory),
                "raw-output", new GuideService.ProfileSnapshot("过敏：青霉素类", profileWithAllergy("青霉素类")));

        List<ChatDTO.AlertVO> alerts = conclusion.payload().alerts();
        assertThat(alerts).hasSize(3);
        assertThat(alerts).extracting(ChatDTO.AlertVO::source)
                .containsExactly("rule", "memory", "model");
        assertThat(alerts.get(1).memoryId()).isEqualTo("m1");
        assertThat(alerts.get(1).level()).isEqualTo("advisory");
        assertThat(alerts.get(2).level()).isEqualTo("hard");
    }

    @Test
    @DisplayName("证据快照 memory 节点：注入文本 + 命中条目 + 查询串 + 阈值，只写不读")
    void memoryNodeRecordsInjectedTextAndHits() {
        MemoryHit memory = new MemoryHit("m1", "background_health", "慢病", "2型糖尿病", 0.86,
                "我有糖尿病", null);
        RagContext context = contextWithMemory("\n\n【长期记忆】\n- 患者长期背景：2型糖尿病",
                "胸口闷 心慌", 0.72, memory);

        service.saveConclusion(session("s1"), answer(), context, "raw-output",
                new GuideService.ProfileSnapshot(null, null));

        JsonNode memoryNode = capturedEvidence(1).path("memory");
        assertThat(memoryNode.isObject()).isTrue();
        assertThat(memoryNode.path("text").asText())
                .isEqualTo("\n\n【长期记忆】\n- 患者长期背景：2型糖尿病");
        assertThat(memoryNode.path("query").asText()).isEqualTo("胸口闷 心慌");
        assertThat(memoryNode.path("threshold").asDouble()).isEqualTo(0.72);
        JsonNode hit = memoryNode.path("hits").get(0);
        assertThat(hit.path("id").asText()).isEqualTo("m1");
        assertThat(hit.path("type").asText()).isEqualTo("background_health");
        assertThat(hit.path("key").asText()).isEqualTo("慢病");
        assertThat(hit.path("value").asText()).isEqualTo("2型糖尿病");
        assertThat(hit.path("score").asDouble()).isEqualTo(0.86);
    }

    @Test
    @DisplayName("无背景命中（含开关关闭 / 无端口）：memory 节点写 null，不写空对象")
    void noMemoryHitsYieldsNullMemoryNode() {
        service.saveConclusion(session("s1"), answer(), context(), "raw-output",
                new GuideService.ProfileSnapshot(null, null));

        JsonNode memoryNode = capturedEvidence(1).path("memory");
        assertThat(memoryNode.isNull()).as("空节点是 null，不是一个 {} 占位").isTrue();
    }

    @Test
    @DisplayName("agent 截断证据硬警报兜底：被 7k 预算裁掉的尾部片段含过敏药时仍触发硬警报，且 retrieved 不变")
    void alertChunksCoversTruncatedTailWithoutChangingEvidenceRetrieved() {
        GuideService.ProfileSnapshot snapshot = new GuideService.ProfileSnapshot(
                "过敏：青霉素类", profileWithAllergy("青霉素类"));
        RagContext truncatedContext = contextWith("活动后胸闷建议优先排查心血管来源……（后续证据因上下文预算已裁剪）");
        List<ChunkHit> untrimmedChunks = List.of(
                new ChunkHit("c1", "d-cardio", "胸痛鉴别", "活动后胸闷建议优先排查心血管来源。", 0.9),
                new ChunkHit("c2", "d-cardio", "用药提示", "合并感染时注意青霉素过敏史。", 0.8));

        GuideService.Conclusion conclusion = service.saveConclusion(session("s1"), answer(),
                truncatedContext, "raw-output", snapshot, List.of(), untrimmedChunks);

        assertThat(conclusion.payload().alerts()).hasSize(1);
        assertThat(conclusion.payload().alerts().get(0).text()).contains("青霉素");
        JsonNode evidence = capturedEvidence(1);
        assertThat(evidence.path("retrieved")).hasSize(1);
        assertThat(evidence.path("alerts")).hasSize(1);
    }

    @Test
    @DisplayName("挂号确认：原子关会话 + 原子写记录（含 register_source=manual），并发布挂号成功事件")
    void confirmRegisterUsesAtomicUpdates() {
        GuideRecord record = new GuideRecord();
        record.setId("r1");
        record.setSessionId("s1");
        record.setRecDeptId("d-cardio");
        record.setRecTop3("[{\"deptId\":\"d-cardio\",\"dept\":\"心血管内科\",\"confidence\":0.82}]");
        ChatSession ongoing = session("s1");
        Dept dept = dept("d-cardio", "心血管内科");
        dept.setLocation("门诊楼 2 层");

        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(sessionMapper.selectById("s1")).thenReturn(ongoing);
        when(deptService.getById("d-cardio")).thenReturn(dept);
        when(sessionMapper.tryCloseOngoing("s1")).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r1", "d-cardio", 1, 1, "manual")).thenReturn(1);

        ChatDTO.RegisterReq req = new ChatDTO.RegisterReq();
        req.setRecordId("r1");
        req.setDeptId("d-cardio");
        ChatDTO.RegisterVO vo = service.confirmRegister("u1", req);

        assertThat(vo.sessionId()).isEqualTo("s1");
        assertThat(vo.deptName()).isEqualTo("心血管内科");
        assertThat(vo.location()).isEqualTo("门诊楼 2 层");
        assertThat(record.getRegisterSource()).isEqualTo(RegisterSource.MANUAL);
        verify(sessionMapper).tryCloseOngoing("s1");
        verify(guideRecordMapper).tryConfirmRegister("r1", "d-cardio", 1, 1, "manual");
    }

    @Test
    @DisplayName("挂号确认：同一会话已由另一张卡挂号关闭时，拒绝为旧卡重复挂号")
    void confirmRegisterRejectsClosedSession() {
        GuideRecord oldCard = new GuideRecord();
        oldCard.setId("r-old");
        oldCard.setSessionId("s1");
        oldCard.setRecDeptId("d-cardio");
        ChatSession closed = session("s1");
        closed.setStatus(SessionStatus.CLOSED);

        when(guideRecordMapper.selectById("r-old")).thenReturn(oldCard);
        when(sessionMapper.selectById("s1")).thenReturn(closed);

        ChatDTO.RegisterReq req = new ChatDTO.RegisterReq();
        req.setRecordId("r-old");
        req.setDeptId("d-cardio");

        assertThatThrownBy(() -> service.confirmRegister("u1", req))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.RECORD_ALREADY_REGISTERED.getCode());
        verify(sessionMapper, never()).tryCloseOngoing(anyString());
        verify(guideRecordMapper, never()).tryConfirmRegister(
                anyString(), anyString(), anyInt(), anyInt(), anyString());
    }

    @Test
    @DisplayName("挂号确认：并发双击导致原子关会话返回 0 时，拒绝重复挂号且不写记录")
    void confirmRegisterRejectsConcurrentDoubleSubmit() {
        GuideRecord record = new GuideRecord();
        record.setId("r1");
        record.setSessionId("s1");
        record.setRecDeptId("d-cardio");
        ChatSession ongoing = session("s1");

        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(sessionMapper.selectById("s1")).thenReturn(ongoing);
        when(deptService.getById("d-cardio")).thenReturn(dept("d-cardio", "心血管内科"));
        when(sessionMapper.tryCloseOngoing("s1")).thenReturn(0);

        ChatDTO.RegisterReq req = new ChatDTO.RegisterReq();
        req.setRecordId("r1");
        req.setDeptId("d-cardio");

        assertThatThrownBy(() -> service.confirmRegister("u1", req))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.RECORD_ALREADY_REGISTERED.getCode());
        verify(guideRecordMapper, never()).tryConfirmRegister(
                anyString(), anyString(), anyInt(), anyInt(), anyString());
    }

    @Test
    @DisplayName("RegisterSource.fromCode：空安全且大小写不敏感")
    void registerSourceFromCodeIsNullSafeAndCaseInsensitive() {
        assertThat(RegisterSource.fromCode(null)).isNull();
        assertThat(RegisterSource.fromCode("  ")).isNull();
        assertThat(RegisterSource.fromCode("unknown")).isNull();
        assertThat(RegisterSource.fromCode("manual")).isEqualTo(RegisterSource.MANUAL);
        assertThat(RegisterSource.fromCode("AGENT")).isEqualTo(RegisterSource.AGENT);
        assertThat(RegisterSource.fromCode("Agent_Modified")).isEqualTo(RegisterSource.AGENT_MODIFIED);
    }

    @Test
    @DisplayName("代挂改科：允许在已关闭会话下修改 1 次，重算 top1/top3 并 CAS 锁定为 agent_modified")
    void modifyRegisterUpdatesDeptRecalculatesHitsAndLocksOnClosedSession() {
        GuideRecord record = new GuideRecord();
        record.setId("r1");
        record.setSessionId("s1");
        record.setRecDeptId("d-cardio");
        record.setRecTop3("[{\"deptId\":\"d-cardio\",\"dept\":\"心血管内科\",\"confidence\":0.82},"
                + "{\"deptId\":\"d-resp\",\"dept\":\"呼吸内科\",\"confidence\":0.12}]");
        record.setActualDeptId("d-cardio");
        record.setRegisterSource(RegisterSource.AGENT);
        record.setTop1Hit(1);
        record.setTop3Hit(1);

        ChatSession closed = session("s1");
        closed.setStatus(SessionStatus.CLOSED);

        Dept target = dept("d-resp", "呼吸内科");
        target.setLocation("门诊楼 3 层");

        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(sessionMapper.selectById("s1")).thenReturn(closed);
        when(deptService.getById("d-resp")).thenReturn(target);
        when(guideRecordMapper.tryModifyAgentRegister("r1", "d-resp", 0, 1)).thenReturn(1);

        ChatDTO.RegisterReq req = new ChatDTO.RegisterReq();
        req.setRecordId("r1");
        req.setDeptId("d-resp");

        ChatDTO.RegisterVO vo = service.modifyRegister("u1", req);

        assertThat(vo.sessionId()).isEqualTo("s1");
        assertThat(vo.deptId()).isEqualTo("d-resp");
        assertThat(vo.deptName()).isEqualTo("呼吸内科");
        assertThat(vo.location()).isEqualTo("门诊楼 3 层");
        assertThat(vo.registerSource()).isEqualTo("agent_modified");
        assertThat(vo.modifiable()).isFalse();
        assertThat(record.getActualDeptId()).isEqualTo("d-resp");
        assertThat(record.getRegisterSource()).isEqualTo(RegisterSource.AGENT_MODIFIED);
        assertThat(record.getTop1Hit()).isEqualTo(0);
        assertThat(record.getTop3Hit()).isEqualTo(1);
        verify(guideRecordMapper).tryModifyAgentRegister("r1", "d-resp", 0, 1);
        verify(sessionMapper, never()).tryCloseOngoing(anyString());
    }

    @Test
    @DisplayName("代挂改科：从备选 Top2 改为 Top1 时重算 top1_hit=1、top3_hit=1")
    void modifyRegisterToTop1SetsBothHitsToOne() {
        GuideRecord record = agentBookedRecord("d-resp", 0, 1);
        ChatSession closed = closedSession("s1");
        Dept top1 = dept("d-cardio", "心血管内科");
        top1.setLocation("门诊楼 2 层");

        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(sessionMapper.selectById("s1")).thenReturn(closed);
        when(deptService.getById("d-cardio")).thenReturn(top1);
        when(guideRecordMapper.tryModifyAgentRegister("r1", "d-cardio", 1, 1)).thenReturn(1);

        ChatDTO.RegisterVO vo = service.modifyRegister("u1", registerReq("r1", "d-cardio"));

        assertThat(vo.deptId()).isEqualTo("d-cardio");
        assertThat(vo.registerSource()).isEqualTo("agent_modified");
        assertThat(vo.modifiable()).isFalse();
        assertThat(record.getTop1Hit()).isEqualTo(1);
        assertThat(record.getTop3Hit()).isEqualTo(1);
        verify(guideRecordMapper).tryModifyAgentRegister("r1", "d-cardio", 1, 1);
    }

    @Test
    @DisplayName("代挂改科：改为 Top3 之外科室时重算 top1_hit=0、top3_hit=0")
    void modifyRegisterOutsideTop3SetsBothHitsToZero() {
        GuideRecord record = agentBookedRecord("d-cardio", 1, 1);
        record.setLowConfidence(0);
        ChatSession closed = closedSession("s1");
        Dept outOfTop3 = dept("d-gi", "消化内科");
        outOfTop3.setLocation("门诊楼 4 层");

        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(sessionMapper.selectById("s1")).thenReturn(closed);
        when(deptService.getById("d-gi")).thenReturn(outOfTop3);
        when(guideRecordMapper.tryModifyAgentRegister("r1", "d-gi", 0, 0)).thenReturn(1);

        ChatDTO.RegisterVO vo = service.modifyRegister("u1", registerReq("r1", "d-gi"));

        assertThat(vo.deptId()).isEqualTo("d-gi");
        assertThat(vo.registerSource()).isEqualTo("agent_modified");
        assertThat(vo.modifiable()).isFalse();
        assertThat(record.getTop1Hit()).isEqualTo(0);
        assertThat(record.getTop3Hit()).isEqualTo(0);
        verify(guideRecordMapper).tryModifyAgentRegister("r1", "d-gi", 0, 0);
    }

    @Test
    @DisplayName("代挂改科：手动挂号（manual）不可修改")
    void modifyRegisterRejectsManualBooking() {
        GuideRecord record = agentBookedRecord("d-cardio", 1, 1);
        record.setRegisterSource(RegisterSource.MANUAL);
        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(sessionMapper.selectById("s1")).thenReturn(closedSession("s1"));

        assertThatThrownBy(() -> service.modifyRegister("u1", registerReq("r1", "d-resp")))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("手动挂号不可修改");
        verify(guideRecordMapper, never()).tryModifyAgentRegister(anyString(), anyString(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("代挂改科：已改过一次（agent_modified）永久锁定，不可再次修改")
    void modifyRegisterRejectsAlreadyModifiedBooking() {
        GuideRecord record = agentBookedRecord("d-resp", 0, 1);
        record.setRegisterSource(RegisterSource.AGENT_MODIFIED);
        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(sessionMapper.selectById("s1")).thenReturn(closedSession("s1"));

        assertThatThrownBy(() -> service.modifyRegister("u1", registerReq("r1", "d-gi")))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("修改 1 次");
        verify(guideRecordMapper, never()).tryModifyAgentRegister(anyString(), anyString(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("代挂改科：未挂号记录（registerSource=null）拒绝修改")
    void modifyRegisterRejectsUnbookedRecord() {
        GuideRecord record = new GuideRecord();
        record.setId("r1");
        record.setSessionId("s1");
        record.setRecDeptId("d-cardio");
        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(sessionMapper.selectById("s1")).thenReturn(session("s1"));

        assertThatThrownBy(() -> service.modifyRegister("u1", registerReq("r1", "d-resp")))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("尚未完成挂号");
        verify(guideRecordMapper, never()).tryModifyAgentRegister(anyString(), anyString(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("代挂改科：目标科室与当前已挂科室相同时拒绝，避免浪费唯一一次修改权")
    void modifyRegisterRejectsSameDept() {
        GuideRecord record = agentBookedRecord("d-cardio", 1, 1);
        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(sessionMapper.selectById("s1")).thenReturn(closedSession("s1"));

        assertThatThrownBy(() -> service.modifyRegister("u1", registerReq("r1", "d-cardio")))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("当前已挂该科室");
        verify(guideRecordMapper, never()).tryModifyAgentRegister(anyString(), anyString(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("代挂改科：目标科室不存在或已停用时拒绝")
    void modifyRegisterRejectsMissingOrDisabledDept() {
        GuideRecord record = agentBookedRecord("d-cardio", 1, 1);
        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(sessionMapper.selectById("s1")).thenReturn(closedSession("s1"));

        when(deptService.getById("d-missing")).thenReturn(null);
        assertThatThrownBy(() -> service.modifyRegister("u1", registerReq("r1", "d-missing")))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.DEPT_NOT_FOUND.getCode());

        Dept disabled = dept("d-disabled", "停用科室");
        disabled.setEnabled(0);
        when(deptService.getById("d-disabled")).thenReturn(disabled);
        assertThatThrownBy(() -> service.modifyRegister("u1", registerReq("r1", "d-disabled")))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.DEPT_DISABLED.getCode());
        verify(guideRecordMapper, never()).tryModifyAgentRegister(anyString(), anyString(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("代挂改科：记录不存在或非本人会话一律报 RECORD_NOT_FOUND（防枚举）")
    void modifyRegisterRejectsUnauthorizedOrMissingRecordAsNotFound() {
        when(guideRecordMapper.selectById("r-missing")).thenReturn(null);
        assertThatThrownBy(() -> service.modifyRegister("u1", registerReq("r-missing", "d-resp")))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.RECORD_NOT_FOUND.getCode());

        GuideRecord others = agentBookedRecord("d-cardio", 1, 1);
        ChatSession otherSession = closedSession("s1");
        otherSession.setUserId("u-other");
        when(guideRecordMapper.selectById("r1")).thenReturn(others);
        when(sessionMapper.selectById("s1")).thenReturn(otherSession);

        assertThatThrownBy(() -> service.modifyRegister("u1", registerReq("r1", "d-resp")))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.RECORD_NOT_FOUND.getCode());
        verify(guideRecordMapper, never()).tryModifyAgentRegister(anyString(), anyString(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("代挂改科：并发双击导致 CAS 更新返回 0 时拒绝并返回明确锁定提示")
    void modifyRegisterRejectsWhenCasReturnsZero() {
        GuideRecord record = agentBookedRecord("d-cardio", 1, 1);
        when(guideRecordMapper.selectById("r1")).thenReturn(record);
        when(sessionMapper.selectById("s1")).thenReturn(closedSession("s1"));
        when(deptService.getById("d-resp")).thenReturn(dept("d-resp", "呼吸内科"));
        when(guideRecordMapper.tryModifyAgentRegister("r1", "d-resp", 0, 1)).thenReturn(0);

        assertThatThrownBy(() -> service.modifyRegister("u1", registerReq("r1", "d-resp")))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo(ErrorCode.RECORD_ALREADY_REGISTERED.getCode());
    }

    private GuideRecord agentBookedRecord(String actualDeptId, int top1Hit, int top3Hit) {
        GuideRecord record = new GuideRecord();
        record.setId("r1");
        record.setSessionId("s1");
        record.setRecDeptId("d-cardio");
        record.setRecTop3("[{\"deptId\":\"d-cardio\",\"dept\":\"心血管内科\",\"confidence\":0.82},"
                + "{\"deptId\":\"d-resp\",\"dept\":\"呼吸内科\",\"confidence\":0.12}]");
        record.setActualDeptId(actualDeptId);
        record.setRegisterSource(RegisterSource.AGENT);
        record.setTop1Hit(top1Hit);
        record.setTop3Hit(top3Hit);
        return record;
    }

    private ChatSession closedSession(String id) {
        ChatSession s = session(id);
        s.setStatus(SessionStatus.CLOSED);
        return s;
    }

    private ChatDTO.RegisterReq registerReq(String recordId, String deptId) {
        ChatDTO.RegisterReq req = new ChatDTO.RegisterReq();
        req.setRecordId(recordId);
        req.setDeptId(deptId);
        return req;
    }

    @Test
    @DisplayName("对话代挂默认 Top1：原子关会话 + 写 agent 来源 + top1_hit=1/top3_hit=1 + 发事件 + 仅透出 hard 警报")
    void confirmAgentRegisterDefaultsToTop1AndExtractsHardAlerts() {
        ChatSession ongoing = session("s1");
        GuideRecord latest = top3Record("r-latest", "s1", 0);
        latest.setEvidence("{\"alerts\":["
                + "{\"level\":\"hard\",\"text\":\"青霉素过敏冲突\",\"anchor\":\"cite:1\",\"source\":\"rule\"},"
                + "{\"level\":\"advisory\",\"text\":\"与您提到的「糖尿病」相关\",\"anchor\":\"memory:m1\",\"source\":\"memory\"}"
                + "]}");
        Dept cardio = dept("d-cardio", "心血管内科");
        cardio.setLocation("门诊楼 2 层");

        when(sessionMapper.lockForAgentRegister("s1", "u1")).thenReturn(ongoing);
        when(guideRecordMapper.findLatestBySessionId("s1")).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(sessionMapper.tryCloseOngoing("s1")).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-latest", "d-cardio", 1, 1, "agent")).thenReturn(1);

        GuideService.AgentRegisterResult result = service.confirmAgentRegister("u1", "s1", null);

        assertThat(result.ok()).isTrue();
        assertThat(result.recordId()).isEqualTo("r-latest");
        assertThat(result.deptId()).isEqualTo("d-cardio");
        assertThat(result.deptName()).isEqualTo("心血管内科");
        assertThat(result.location()).isEqualTo("门诊楼 2 层");
        assertThat(result.registerSource()).isEqualTo("agent");
        assertThat(result.modifiable()).isTrue();
        assertThat(result.isTop1()).isTrue();
        assertThat(result.alerts()).containsExactly("青霉素过敏冲突");
        verify(sessionMapper).tryCloseOngoing("s1");
        verify(guideRecordMapper).tryConfirmRegister("r-latest", "d-cardio", 1, 1, "agent");
    }

    @Test
    @DisplayName("对话代挂指定备选 Top2/Top3：精确匹配科室名，写 top1_hit=0 / top3_hit=1 / isTop1=false")
    void confirmAgentRegisterSupportsSpecifiedTop2OrTop3Dept() {
        ChatSession ongoing = session("s1");
        GuideRecord latest = top3Record("r-latest", "s1", 0);
        Dept resp = dept("d-resp", "呼吸内科");
        resp.setLocation("门诊楼 3 层");

        when(sessionMapper.lockForAgentRegister("s1", "u1")).thenReturn(ongoing);
        when(guideRecordMapper.findLatestBySessionId("s1")).thenReturn(latest);
        when(deptService.getById("d-resp")).thenReturn(resp);
        when(sessionMapper.tryCloseOngoing("s1")).thenReturn(1);
        when(guideRecordMapper.tryConfirmRegister("r-latest", "d-resp", 0, 1, "agent")).thenReturn(1);

        GuideService.AgentRegisterResult result = service.confirmAgentRegister("u1", "s1", " 呼吸内科 ");

        assertThat(result.ok()).isTrue();
        assertThat(result.deptId()).isEqualTo("d-resp");
        assertThat(result.deptName()).isEqualTo("呼吸内科");
        assertThat(result.isTop1()).isFalse();
        assertThat(result.registerSource()).isEqualTo("agent");
        assertThat(result.modifiable()).isTrue();
        verify(guideRecordMapper).tryConfirmRegister("r-latest", "d-resp", 0, 1, "agent");
    }

    @Test
    @DisplayName("对话代挂硬拒绝：无结论卡 / 低置信度 / 超出 Top3 / 科室停用 / 会话已关闭或越权")
    void confirmAgentRegisterHardRejectsInvalidStates() {
        // 1. 越权或会话不存在
        when(sessionMapper.lockForAgentRegister("s-other", "u2")).thenReturn(null);
        GuideService.AgentRegisterResult wrongUser = service.confirmAgentRegister("u2", "s-other", null);
        assertThat(wrongUser.ok()).isFalse();
        assertThat(wrongUser.errorCode()).isEqualTo("SESSION_NOT_FOUND");

        // 2. 会话已关闭
        ChatSession closed = session("s-closed");
        closed.setStatus(SessionStatus.CLOSED);
        when(sessionMapper.lockForAgentRegister("s-closed", "u1")).thenReturn(closed);
        GuideService.AgentRegisterResult closedRes = service.confirmAgentRegister("u1", "s-closed", null);
        assertThat(closedRes.ok()).isFalse();
        assertThat(closedRes.errorCode()).isEqualTo("SESSION_CLOSED");

        // 3. 无结论卡
        when(sessionMapper.lockForAgentRegister("s1", "u1")).thenReturn(session("s1"));
        when(guideRecordMapper.findLatestBySessionId("s1")).thenReturn(null);
        GuideService.AgentRegisterResult noCard = service.confirmAgentRegister("u1", "s1", null);
        assertThat(noCard.ok()).isFalse();
        assertThat(noCard.errorCode()).isEqualTo("NO_CONCLUSION_CARD");

        // 4. 低置信度
        when(guideRecordMapper.findLatestBySessionId("s1")).thenReturn(top3Record("r-low", "s1", 1));
        GuideService.AgentRegisterResult lowConf = service.confirmAgentRegister("u1", "s1", null);
        assertThat(lowConf.ok()).isFalse();
        assertThat(lowConf.errorCode()).isEqualTo("LOW_CONFIDENCE");

        // 5. 指定 Top3 之外的科室（附带 Top3 清单）
        when(guideRecordMapper.findLatestBySessionId("s1")).thenReturn(top3Record("r-ok", "s1", 0));
        GuideService.AgentRegisterResult outOfTop3 = service.confirmAgentRegister("u1", "s1", "骨科");
        assertThat(outOfTop3.ok()).isFalse();
        assertThat(outOfTop3.errorCode()).isEqualTo("OUT_OF_TOP3");
        assertThat(outOfTop3.top3()).containsExactly("心血管内科", "呼吸内科", "消化内科");

        // 6. 目标科室已停用
        Dept disabled = dept("d-cardio", "心血管内科");
        disabled.setEnabled(0);
        when(deptService.getById("d-cardio")).thenReturn(disabled);
        GuideService.AgentRegisterResult disabledRes = service.confirmAgentRegister("u1", "s1", null);
        assertThat(disabledRes.ok()).isFalse();
        assertThat(disabledRes.errorCode()).isEqualTo("DEPT_DISABLED");

        verify(sessionMapper, never()).tryCloseOngoing(anyString());
        verify(guideRecordMapper, never()).tryConfirmRegister(
                anyString(), anyString(), anyInt(), anyInt(), anyString());
    }

    @Test
    @DisplayName("对话代挂并发幂等：关会话 CAS 返回 0 且回查为 agent 代挂时，返回幂等成功结果且不重复写库")
    void confirmAgentRegisterReturnsIdempotentSuccessWhenAlreadyBookedByAgent() {
        ChatSession ongoing = session("s1");
        GuideRecord latest = top3Record("r-latest", "s1", 0);
        GuideRecord booked = top3Record("r-latest", "s1", 0);
        booked.setActualDeptId("d-cardio");
        booked.setRegisterSource(RegisterSource.AGENT);
        booked.setTop1Hit(1);
        booked.setTop3Hit(1);
        booked.setEvidence("{\"alerts\":["
                + "{\"level\":\"hard\",\"text\":\"青霉素过敏冲突\",\"anchor\":\"cite:1\",\"source\":\"rule\"}"
                + "]}");
        Dept cardio = dept("d-cardio", "心血管内科");
        cardio.setLocation("门诊楼 2 层");

        when(sessionMapper.lockForAgentRegister("s1", "u1")).thenReturn(ongoing);
        when(guideRecordMapper.findLatestBySessionId("s1")).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(sessionMapper.tryCloseOngoing("s1")).thenReturn(0);
        when(guideRecordMapper.findBookedBySessionId("s1")).thenReturn(booked);

        GuideService.AgentRegisterResult result = service.confirmAgentRegister("u1", "s1", null);

        assertThat(result.ok()).isTrue();
        assertThat(result.alreadyBooked()).isTrue();
        assertThat(result.recordId()).isEqualTo("r-latest");
        assertThat(result.deptId()).isEqualTo("d-cardio");
        assertThat(result.deptName()).isEqualTo("心血管内科");
        assertThat(result.location()).isEqualTo("门诊楼 2 层");
        assertThat(result.registerSource()).isEqualTo("agent");
        assertThat(result.modifiable()).isTrue();
        assertThat(result.isTop1()).isTrue();
        assertThat(result.alerts()).containsExactly("青霉素过敏冲突");
        verify(guideRecordMapper, never()).tryConfirmRegister(
                anyString(), anyString(), anyInt(), anyInt(), anyString());
    }

    @Test
    @DisplayName("对话代挂并发输给手动挂号：CAS 返回 0 且回查为 manual 时，返回 ALREADY_REGISTERED_MANUALLY 及已挂科室信息")
    void confirmAgentRegisterReturnsAlreadyRegisteredManuallyWhenConcurrentRaceLostToManual() {
        ChatSession ongoing = session("s1");
        GuideRecord latest = top3Record("r-latest", "s1", 0);
        GuideRecord manualBooked = top3Record("r-latest", "s1", 0);
        manualBooked.setActualDeptId("d-resp");
        manualBooked.setRegisterSource(RegisterSource.MANUAL);
        Dept cardio = dept("d-cardio", "心血管内科");
        Dept resp = dept("d-resp", "呼吸内科");
        resp.setLocation("门诊楼 3 层");

        when(sessionMapper.lockForAgentRegister("s1", "u1")).thenReturn(ongoing);
        when(guideRecordMapper.findLatestBySessionId("s1")).thenReturn(latest);
        when(deptService.getById("d-cardio")).thenReturn(cardio);
        when(deptService.getById("d-resp")).thenReturn(resp);
        when(sessionMapper.tryCloseOngoing("s1")).thenReturn(0);
        when(guideRecordMapper.findBookedBySessionId("s1")).thenReturn(manualBooked);

        GuideService.AgentRegisterResult result = service.confirmAgentRegister("u1", "s1", null);

        assertThat(result.ok()).isFalse();
        assertThat(result.errorCode()).isEqualTo("ALREADY_REGISTERED_MANUALLY");
        assertThat(result.deptId()).isEqualTo("d-resp");
        assertThat(result.deptName()).isEqualTo("呼吸内科");
        assertThat(result.location()).isEqualTo("门诊楼 3 层");
        assertThat(result.message()).contains("呼吸内科");
        verify(guideRecordMapper, never()).tryConfirmRegister(
                anyString(), anyString(), anyInt(), anyInt(), anyString());
    }

    @Test
    @DisplayName("对话代挂会话已关闭回查：已自挂或代挂已改返回 ALREADY_REGISTERED_MANUALLY，已代挂返回幂等成功")
    void confirmAgentRegisterClosedSessionRequeriesBookedRecord() {
        ChatSession closed = closedSession("s-closed-manual");
        GuideRecord modifiedBooked = top3Record("r-mod", "s-closed-manual", 0);
        modifiedBooked.setActualDeptId("d-gi");
        modifiedBooked.setRegisterSource(RegisterSource.AGENT_MODIFIED);
        Dept gi = dept("d-gi", "消化内科");
        gi.setLocation("门诊楼 4 层");

        when(sessionMapper.lockForAgentRegister("s-closed-manual", "u1")).thenReturn(closed);
        when(guideRecordMapper.findBookedBySessionId("s-closed-manual")).thenReturn(modifiedBooked);
        when(deptService.getById("d-gi")).thenReturn(gi);

        GuideService.AgentRegisterResult result = service.confirmAgentRegister("u1", "s-closed-manual", null);

        assertThat(result.ok()).isFalse();
        assertThat(result.errorCode()).isEqualTo("ALREADY_REGISTERED_MANUALLY");
        assertThat(result.deptName()).isEqualTo("消化内科");
        assertThat(result.location()).isEqualTo("门诊楼 4 层");
        verify(sessionMapper, never()).tryCloseOngoing("s-closed-manual");
    }

    private GuideRecord top3Record(String id, String sessionId, int lowConfidence) {
        GuideRecord record = new GuideRecord();
        record.setId(id);
        record.setSessionId(sessionId);
        record.setRecDeptId("d-cardio");
        record.setLowConfidence(lowConfidence);
        record.setRecTop3("["
                + "{\"deptId\":\"d-cardio\",\"dept\":\"心血管内科\",\"confidence\":0.82},"
                + "{\"deptId\":\"d-resp\",\"dept\":\"呼吸内科\",\"confidence\":0.11},"
                + "{\"deptId\":\"d-gi\",\"dept\":\"消化内科\",\"confidence\":0.05}"
                + "]");
        return record;
    }

    // ---------------------------------------------------------------- 夹具

    private RagContext contextWithMemory(String memoryText, String memoryQuery, double threshold,
                                         MemoryHit... hits) {
        return contextWithMemory(memoryText, memoryQuery, threshold, null, hits);
    }

    private RagContext contextWithMemory(String memoryText, String memoryQuery, double threshold,
                                         String chunkContent, MemoryHit... hits) {
        List<ChunkHit> chunks = chunkContent == null ? List.of()
                : List.of(new ChunkHit("c1", "d-cardio", "胸痛鉴别", chunkContent, 0.9));
        return new RagContext("胸口闷", "胸口闷", chunks, chunks.size(), 0,
                List.of(hits), memoryText, memoryQuery, threshold);
    }

    private HealthProfileAssembler.Profile profileWithAllergy(String... allergyTags) {
        return new HealthProfileAssembler.Profile(
                null, null, null, List.of(), null,
                List.of(), null,
                List.of(allergyTags), null,
                List.of(), null);
    }

    private RagAnswer answerWithAlerts(RagAnswer.Alert... alerts) {
        return new RagAnswer(RagAnswer.Verdict.RECOMMEND, "建议先到心血管内科。",
                List.of(new RagAnswer.DeptCandidate("心血管内科", 0.82)),
                "结合既往史优先排查心血管来源", List.of(), 0.82, true, List.of(alerts));
    }

    private RagContext contextWith(String content) {
        return new RagContext("胸口闷", "胸口闷",
                List.of(new ChunkHit("c1", "d-cardio", "胸痛鉴别", content, 0.9)), 1, 1);
    }

    private HealthProfileAssembler.Profile structure(String historyTag) {
        return new HealthProfileAssembler.Profile(
                null, null, null,
                List.of(historyTag), null,
                List.of(), null,
                List.of(), null,
                List.of(), null);
    }

    private Dept dept(String id, String name) {
        Dept dept = new Dept();
        dept.setId(id);
        dept.setName(name);
        dept.setEnabled(1);
        return dept;
    }

    private GuideRecord capturedRecord(int inserts) {
        ArgumentCaptor<GuideRecord> captor = ArgumentCaptor.forClass(GuideRecord.class);
        verify(guideRecordMapper, times(inserts)).insert(captor.capture());
        return captor.getAllValues().get(inserts - 1);
    }

    private ChatSession session(String id) {
        ChatSession session = new ChatSession();
        session.setId(id);
        session.setUserId("u1");
        session.setStatus(SessionStatus.ONGOING);
        session.setAskRound(0);
        session.setHasResult(0);
        return session;
    }

    private RagAnswer answer() {
        return new RagAnswer(RagAnswer.Verdict.RECOMMEND, "建议先到心血管内科。",
                List.of(new RagAnswer.DeptCandidate("心血管内科", 0.82)),
                "结合既往史优先排查心血管来源", List.of(), 0.82, true);
    }

    private RagContext context() {
        return new RagContext("胸口闷", "胸口闷", List.of(), 0, 0);
    }

    /** 召回片段挂在心血管内科下：兜底选科据此回落 */
    private RagContext contextWithCardioChunk() {
        return new RagContext("胸口闷", "胸口闷",
                List.of(new ChunkHit("c1", "d-cardio", "胸痛鉴别", "活动后胸闷需排查心脏来源", 0.9)), 1, 1);
    }

    private JsonNode capturedEvidence(int inserts) {
        return capturedEvidences(inserts).get(inserts - 1);
    }

    private List<JsonNode> capturedEvidences(int inserts) {
        ArgumentCaptor<GuideRecord> captor = ArgumentCaptor.forClass(GuideRecord.class);
        verify(guideRecordMapper, times(inserts)).insert(captor.capture());
        return captor.getAllValues().stream().map(this::parse).toList();
    }

    private JsonNode parse(GuideRecord record) {
        try {
            return new ObjectMapper().readTree(record.getEvidence());
        } catch (Exception e) {
            throw new AssertionError("证据快照不是合法 JSON：" + record.getEvidence(), e);
        }
    }
}
