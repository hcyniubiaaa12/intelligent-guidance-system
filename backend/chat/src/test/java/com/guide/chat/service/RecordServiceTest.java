package com.guide.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.chat.dto.ChatDTO;
import com.guide.chat.dto.RecordDTO;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatSession;
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.enums.MessageRole;
import com.guide.chat.enums.RegisterSource;
import com.guide.chat.enums.SessionStatus;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatSessionMapper;
import com.guide.chat.mapper.GuideRecordMapper;
import com.guide.common.config.PromptProperties;
import com.guide.common.exception.BizException;
import com.guide.kb.entity.Dept;
import com.guide.kb.service.DeptService;
import com.guide.rag.spi.ChunkTextProvider;
import com.guide.rag.support.AnswerParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.mockito.ArgumentCaptor;

/**
 * 就诊记录回放单测：按天分组与排序、用户问题编号、结论卡从快照重建、越权防护。
 *
 * <p>只读服务，没有 lambda 更新语句，所以不需要 MyBatis-Plus 的 TableInfo 初始化。
 * ObjectMapper 与 AnswerParser 都用真的——note 是从 evidence.model_output_raw 里解析出来的，
 * 那正是要测的逻辑，mock 掉就等于没测。
 */
class RecordServiceTest {

    private static final String ME = "u001";
    private static final String OTHER = "u999";

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private GuideRecordMapper recordMapper;
    private DeptService deptService;
    private ChunkTextProvider chunkTextProvider;
    private RecordService service;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        recordMapper = mock(GuideRecordMapper.class);
        deptService = mock(DeptService.class);
        ObjectMapper objectMapper = new ObjectMapper();
        chunkTextProvider = mock(ChunkTextProvider.class);
        service = new RecordService(sessionMapper, messageMapper, recordMapper, deptService,
                new AnswerParser(objectMapper), chunkTextProvider, objectMapper);

        // 科室名解析：两个用到的科室
        when(deptService.getById("d-neuro")).thenReturn(dept("d-neuro", "神经内科", "门诊楼 4 层 A 区"));
        when(deptService.getById("d-digest")).thenReturn(dept("d-digest", "消化内科", "门诊楼 3 层 A 区"));
    }

    @Test
    @DisplayName("新系统提示按角色回放，旧警告仅精确识别 AI 的整句固定话术，不改原消息或患者书签")
    void noticeReplayPreservesUserAndAssistantRoles() {
        PromptProperties prompts = new PromptProperties();
        prompts.getChat().setWarnReply("请注意用语。");
        ObjectMapper mapper = new ObjectMapper();
        RecordService records = new RecordService(sessionMapper, messageMapper, recordMapper, deptService,
                new AnswerParser(mapper), chunkTextProvider, mapper, null, null, prompts);
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(10, 9, 0), SessionStatus.ONGOING, 0));
        ChatMessage old = message("s1", MessageRole.AI, "请注意用语。", at(10, 9, 1));
        when(messageMapper.selectList(any())).thenReturn(List.of(
                message("s1", MessageRole.USER, "请注意用语。", at(10, 9, 0)), old,
                message("s1", MessageRole.NOTICE, "其他版本的提醒", at(10, 9, 2)),
                message("s1", MessageRole.AI, "请注意用语。请描述症状。", at(10, 9, 3))));

        RecordDTO.SessionDetailVO detail = records.sessionDetail(ME, "s1");
        assertEquals(List.of("user", "notice", "notice", "ai"),
                detail.messages().stream().map(RecordDTO.MessageItem::role).toList());
        assertEquals(1, detail.questions().size());
        assertEquals(MessageRole.AI, old.getRole());
    }

    @Test
    @DisplayName("没有会话：空列表，计数都是 0")
    void empty() {
        when(sessionMapper.selectList(any())).thenReturn(List.of());

        RecordDTO.SessionListVO vo = service.listSessions(ME);

        assertTrue(vo.days().isEmpty());
        assertEquals(0, vo.totalSessions());
        assertEquals(0, vo.totalBooked());
    }

    @Test
    @DisplayName("按天分组：天最新在前、天内会话也最新在前")
    void groupByDayNewestFirst() {
        // 刻意乱序传入，验证服务自己排序，而不是依赖查询顺序
        ChatSession older = session("s-old", ME, at(19, 17, 0), SessionStatus.CLOSED, 1);
        ChatSession newer = session("s-new", ME, at(20, 9, 0), SessionStatus.CLOSED, 1);
        ChatSession middle = session("s-mid", ME, at(19, 18, 0), SessionStatus.ONGOING, 0);
        when(sessionMapper.selectList(any())).thenReturn(List.of(older, newer, middle));

        RecordDTO.SessionListVO vo = service.listSessions(ME);

        assertEquals(List.of("2026-09-20", "2026-09-19"),
                vo.days().stream().map(RecordDTO.DayGroup::date).toList());
        assertEquals(1, vo.days().get(0).total());
        assertEquals(2, vo.days().get(1).total());
        assertEquals(List.of("s-mid", "s-old"),
                vo.days().get(1).sessions().stream().map(RecordDTO.SessionItem::id).toList());
    }

    @Test
    @DisplayName("会话条目：首句主诉取第一条用户消息、问题数只算 role=user、挂号标记取 actual_dept_id")
    void itemFields() {
        ChatSession session = session("s1", ME, at(19, 17, 0), SessionStatus.CLOSED, 2);
        when(sessionMapper.selectList(any())).thenReturn(List.of(session));
        when(messageMapper.selectList(any())).thenReturn(List.of(
                message("s1", MessageRole.USER, "头痛得厉害", at(19, 17, 0)),
                message("s1", MessageRole.QUESTION, "请补充一下：哪个部位？", at(19, 17, 1)),
                message("s1", MessageRole.USER, "整个后脑勺", at(19, 17, 2)),
                message("s1", MessageRole.AI, "建议先到神经内科。", at(19, 17, 3))));

        GuideRecord record = new GuideRecord();
        record.setId("r1");
        record.setSessionId("s1");
        record.setRecDeptId("d-neuro");
        record.setConfidence(0.85);
        record.setRecTop3("[{\"deptId\":\"d-neuro\",\"dept\":\"神经内科\",\"confidence\":0.85}]");
        record.setLowConfidence(0);
        record.setActualDeptId("d-neuro");
        when(recordMapper.selectList(any())).thenReturn(List.of(record));

        RecordDTO.SessionItem item = service.listSessions(ME).days().get(0).sessions().get(0);

        assertEquals("头痛得厉害", item.firstComplaint());
        assertEquals(2, item.questionCount(), "追问是 AI 发的，不算用户问题");
        assertEquals("神经内科", item.recDept());
        assertEquals(85, item.confidence());
        assertTrue(item.booked());
        assertEquals("神经内科", item.actualDept());
        assertEquals(at(19, 17, 3), item.endedAt(), "结束时间取最后一条消息");
        assertEquals("closed", item.status());
        assertEquals(2, item.askRound());
        assertEquals(1, service.listSessions(ME).totalBooked());
    }

    @Test
    @DisplayName("一个会话多条导诊记录：只认最后落库那条（历史不回改）")
    void latestRecordWins() {
        ChatSession session = session("s1", ME, at(19, 17, 0), SessionStatus.CLOSED, 2);
        when(sessionMapper.selectList(any())).thenReturn(List.of(session));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        GuideRecord first = new GuideRecord();
        first.setSessionId("s1");
        first.setRecDeptId("d-digest");
        first.setConfidence(0.62);
        first.setCreatedAt(at(19, 17, 1));

        GuideRecord second = new GuideRecord();
        second.setSessionId("s1");
        second.setRecDeptId("d-neuro");
        second.setConfidence(0.85);
        second.setCreatedAt(at(19, 17, 9));

        when(recordMapper.selectList(any())).thenReturn(List.of(first, second)); // 查询已按时间升序

        RecordDTO.SessionItem item = service.listSessions(ME).days().get(0).sessions().get(0);
        assertEquals("神经内科", item.recDept());
        assertEquals(85, item.confidence());
    }

    @Test
    @DisplayName("详情：别人的会话按「不存在」处理，不区分有没有这个 id")
    void detailRejectsOtherUser() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", OTHER, at(19, 17, 0), SessionStatus.CLOSED, 0));

        assertThrows(BizException.class, () -> service.sessionDetail(ME, "s1"));
        when(sessionMapper.selectById("nope")).thenReturn(null);
        assertThrows(BizException.class, () -> service.sessionDetail(ME, "nope"));
    }

    // ---------------------------------------------------------------- 归档（收纳区）

    @Test
    @DisplayName("归档分流：归档的会话从 days 挪进 archivedDays，主区计数不含它")
    void archivedSplitFromMainList() {
        ChatSession active = session("s1", ME, at(20, 9, 0), SessionStatus.CLOSED, 1);
        ChatSession foldedNew = session("s2", ME, at(20, 10, 0), SessionStatus.CLOSED, 1);
        foldedNew.setArchived(1);
        ChatSession foldedOld = session("s3", ME, at(18, 8, 0), SessionStatus.CLOSED, 1);
        foldedOld.setArchived(1);
        when(sessionMapper.selectList(any())).thenReturn(List.of(active, foldedNew, foldedOld));

        RecordDTO.SessionListVO vo = service.listSessions(ME);

        // 归档区**同样按天分组**（口径=会话开始那天 startedAt），天最新在前
        assertEquals(List.of("2026-09-20", "2026-09-18"),
                vo.archivedDays().stream().map(RecordDTO.DayGroup::date).toList());
        assertEquals(List.of("s2"),
                vo.archivedDays().get(0).sessions().stream().map(RecordDTO.SessionItem::id).toList());
        assertTrue(vo.archivedDays().stream().flatMap(d -> d.sessions().stream())
                .allMatch(RecordDTO.SessionItem::archived));
        List<String> mainIds = vo.days().stream().flatMap(d -> d.sessions().stream())
                .map(RecordDTO.SessionItem::id).toList();
        assertEquals(List.of("s1"), mainIds, "归档的不能还留在主区");
        assertTrue(vo.days().stream().flatMap(d -> d.sessions().stream())
                .noneMatch(RecordDTO.SessionItem::archived));
        assertEquals(1, vo.totalSessions(), "主区计数不含归档条目");
    }

    @Test
    @DisplayName("归档自己的会话：写入 archived=1")
    void archivesOwnSession() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(20, 9, 0), SessionStatus.CLOSED, 0));

        service.setArchived(ME, "s1", true);

        ArgumentCaptor<ChatSession> captor = ArgumentCaptor.forClass(ChatSession.class);
        verify(sessionMapper).updateById(captor.capture());
        assertEquals(1, captor.getValue().getArchived());
    }

    @Test
    @DisplayName("归档幂等：已经是目标状态就不再写一次（不无谓刷新 updated_at）")
    void archiveIsIdempotent() {
        ChatSession session = session("s1", ME, at(20, 9, 0), SessionStatus.CLOSED, 0);
        session.setArchived(1);
        when(sessionMapper.selectById("s1")).thenReturn(session);

        service.setArchived(ME, "s1", true);
        service.setArchived(ME, "s1", false);

        // 第一次是"从 0 到 1"的重复请求、第二次才真正落库——只允许写一次
        verify(sessionMapper, times(1)).updateById(any());
    }

    @Test
    @DisplayName("归档别人的会话：按「不存在」处理（不泄露存在性）")
    void cannotArchiveOthersSession() {
        when(sessionMapper.selectById("s9")).thenReturn(session("s9", OTHER, at(20, 9, 0), SessionStatus.CLOSED, 0));

        assertThrows(BizException.class, () -> service.setArchived(ME, "s9", true));
        verify(sessionMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("详情：用户问题按时间从 1 编号，编号只挂在 role=user 上；追问不带编号")
    void questionAnchors() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(19, 17, 0), SessionStatus.CLOSED, 1));
        when(messageMapper.selectList(any())).thenReturn(List.of(
                message("s1", MessageRole.USER, "头痛得厉害", at(19, 17, 0)),
                message("s1", MessageRole.QUESTION, "哪个部位？", at(19, 17, 1)),
                message("s1", MessageRole.USER, "整个后脑勺", at(19, 17, 2))));
        when(recordMapper.selectList(any())).thenReturn(List.of());

        RecordDTO.SessionDetailVO vo = service.sessionDetail(ME, "s1");

        assertEquals(2, vo.questions().size());
        assertEquals(1, vo.questions().get(0).no());
        assertEquals("头痛得厉害", vo.questions().get(0).content());
        assertEquals(2, vo.questions().get(1).no());
        assertEquals(3, vo.messages().size());
        assertNull(vo.messages().get(1).questionNo(), "追问是 AI 发的，没有书签编号");
        assertEquals(2, vo.messages().get(2).questionNo());
        assertTrue(vo.cards().isEmpty(), "没出结论的会话没有结论卡");
    }

    @Test
    @DisplayName("结论卡：从 rec_top3 与 evidence 两份快照重建，note 从模型原始输出取回")
    void cardRebuiltFromSnapshots() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(19, 17, 0), SessionStatus.CLOSED, 1));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        GuideRecord record = new GuideRecord();
        record.setId("r1");
        record.setSessionId("s1");
        record.setRecDeptId("d-neuro");
        record.setConfidence(0.85);
        record.setLowConfidence(0);
        record.setActualDeptId("d-neuro");
        record.setRecTop3("[{\"dept\":\"神经内科\",\"confidence\":0.85},"
                + "{\"dept\":\"骨科\",\"confidence\":0.09},"
                + "{\"dept\":\"心血管内科\",\"confidence\":null}]");
        record.setEvidence("{\"retrieved\":[{\"rank\":1,\"title\":\"头痛的分诊与危险信号\"},"
                + "{\"rank\":2,\"title\":\"颈肩腰腿痛的分诊要点\"}],"
                + "\"model_output_raw\":\"建议先到神经内科。\\n---RESULT---\\n"
                + "{\\\"dept\\\":\\\"神经内科\\\",\\\"confidence\\\":0.85,\\\"note\\\":\\\"后枕部胀痛伴低头加重\\\"}\"}");
        when(recordMapper.selectList(any())).thenReturn(List.of(record));

        RecordDTO.CardVO card = service.sessionDetail(ME, "s1").cards().get(0);

        assertEquals("d-neuro", card.deptId(), "顶层 deptId 直取 rec_dept_id（挂号页定位推荐科室用）");
        assertEquals("神经内科", card.dept());
        assertEquals(3, card.top3().size());
        assertEquals(85, card.top3().get(0).pct());
        assertNull(card.top3().get(2).pct(), "模型没给合法置信度 → pct 为 null，前端显示「—」而不是 0%");
        // 快照里没有 model_cited（老记录/模型没标引用）→ 退回列出全部召回，
        // 不让「判断依据」整块空掉
        assertEquals(2, card.cites().size());
        assertEquals("头痛的分诊与危险信号", card.cites().get(0).title());
        assertEquals(1, card.cites().get(0).no());
        assertEquals("后枕部胀痛伴低头加重", card.note());
        assertTrue(card.booked());
        assertEquals("门诊楼 4 层 A 区", card.actualDeptLocation());
    }

    @Test
    @DisplayName("判断依据只列模型引用的注：没引用的不列，老快照缺原文时回 MySQL 取")
    void cardListsOnlyCitedNotesWithContent() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(19, 18, 0), SessionStatus.CLOSED, 0));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        GuideRecord record = new GuideRecord();
        record.setId("r2");
        record.setSessionId("s1");
        record.setRecDeptId("d-neuro");
        record.setConfidence(0.9);
        record.setLowConfidence(0);
        // 注3 召回了但模型没用上 → 不该出现在判断依据里；
        // 注2 是 2026-09-26 之前的老快照（没有 content）→ 回 MySQL 取。
        // 用文本块写：这段 JSON 里嵌套引号太多，字符串拼接错一处就变成"解析得了但取不到字段"的哑弹
        record.setEvidence("""
                {"retrieved":[
                  {"rank":1,"chunk_id":"c1","title":"头痛的分诊与危险信号","content":"头痛伴发热、颈项强直需急诊"},
                  {"rank":2,"chunk_id":"c2","title":"颈肩腰腿痛的分诊要点"},
                  {"rank":3,"chunk_id":"c3","title":"头晕与眩晕的鉴别","content":"眩晕的鉴别"}],
                 "model_cited":[1,2],
                 "model_output_raw":"---RESULT---\\n{\\"dept\\":\\"神经内科\\",\\"confidence\\":0.9}"}
                """);
        when(recordMapper.selectList(any())).thenReturn(List.of(record));
        when(chunkTextProvider.loadTexts(List.of("c2")))
                .thenReturn(Map.of("c2", new ChunkTextProvider.ChunkText("颈肩腰腿痛的分诊要点", "颈部僵硬伴手指麻木者首诊骨科")));

        List<ChatDTO.Cite> cites = service.sessionDetail(ME, "s1").cards().get(0).cites();

        assertEquals(2, cites.size(), "注3 模型没引用，不该列进判断依据");
        assertEquals(1, cites.get(0).no());
        assertEquals("头痛伴发热、颈项强直需急诊", cites.get(0).content());
        assertEquals(2, cites.get(1).no());
        assertEquals("颈部僵硬伴手指麻木者首诊骨科", cites.get(1).content(), "老快照没存原文，回 MySQL 回填");
        verify(chunkTextProvider).loadTexts(List.of("c2"));
    }

    @Test
    @DisplayName("快照解析不了也不炸：卡片其余字段照常返回，note 为空")
    void cardToleratesBadSnapshot() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(19, 17, 0), SessionStatus.CLOSED, 0));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        GuideRecord record = new GuideRecord();
        record.setSessionId("s1");
        record.setRecDeptId("d-neuro");
        record.setRecTop3("这不是 JSON");
        record.setEvidence("{也不是");
        when(recordMapper.selectList(any())).thenReturn(List.of(record));

        RecordDTO.CardVO card = service.sessionDetail(ME, "s1").cards().get(0);

        assertEquals("d-neuro", card.deptId(), "快照坏了也不影响科室 id：它取自独立的 rec_dept_id 列");
        assertEquals("神经内科", card.dept());
        assertTrue(card.top3().isEmpty());
        assertTrue(card.cites().isEmpty());
        assertNull(card.note());
        assertFalse(card.booked());
    }

    @Test
    @DisplayName("回放结论卡：「已参考档案」文本读自证据快照的 profile 节点，不回查当前档案")
    void cardProfileRefReadsSnapshot() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(19, 17, 0), SessionStatus.CLOSED, 1));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        GuideRecord record = new GuideRecord();
        record.setId("r1");
        record.setSessionId("s1");
        record.setRecDeptId("d-neuro");
        record.setConfidence(0.85);
        record.setLowConfidence(0);
        // 快照里存的是「当时那一份」档案：患者后来改成别的，这里也不会变
        record.setEvidence("""
                {"retrieved":[],
                 "profile":{"text":"男、45-59岁、2型糖尿病","query":"男、45-59岁、2型糖尿病",
                            "content":{"gender":"male","ageRange":"45-59","historyTags":["2型糖尿病"]}}}
                """);
        when(recordMapper.selectList(any())).thenReturn(List.of(record));

        RecordDTO.CardVO card = service.sessionDetail(ME, "s1").cards().get(0);

        assertEquals("男、45-59岁、2型糖尿病", card.profileText());
    }

    @Test
    @DisplayName("老记录无档案节点 / 无档案记录节点为空：回放不崩、档案行为空（兼容回归）")
    void cardToleratesMissingOrNullProfileNode() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(19, 17, 0), SessionStatus.CLOSED, 0));

        GuideRecord noNode = new GuideRecord();
        noNode.setSessionId("s1");
        noNode.setRecDeptId("d-neuro");
        noNode.setEvidence("{\"retrieved\":[]}"); // 单据 04 之前的老快照：没有 profile 节点
        when(recordMapper.selectList(any())).thenReturn(List.of(noNode));
        assertNull(service.sessionDetail(ME, "s1").cards().get(0).profileText(), "缺节点 → 空，不炸");

        GuideRecord nullNode = new GuideRecord();
        nullNode.setSessionId("s1");
        nullNode.setRecDeptId("d-neuro");
        nullNode.setEvidence("{\"retrieved\":[],\"profile\":null}"); // 无档案记录：节点为 null
        when(recordMapper.selectList(any())).thenReturn(List.of(nullNode));
        assertNull(service.sessionDetail(ME, "s1").cards().get(0).profileText(), "null 节点 → 空，不炸");
    }

    @Test
    @DisplayName("回放结论卡：alerts 读证据快照，含 memoryId；不回查当前记忆")
    void cardAlertsReadFromSnapshot() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(19, 17, 0), SessionStatus.CLOSED, 0));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        GuideRecord record = new GuideRecord();
        record.setId("r1");
        record.setSessionId("s1");
        record.setRecDeptId("d-neuro");
        record.setConfidence(0.85);
        record.setLowConfidence(0);
        record.setEvidence("""
                {"retrieved":[],
                 "memory":{"text":"【长期记忆】2型糖尿病","query":"胸闷","threshold":0.7,
                           "hits":[{"id":"m1","type":"background_health","key":"慢病","value":"2型糖尿病","score":0.86}]},
                 "alerts":[
                   {"level":"hard","text":"与您的过敏史「青霉素类」相关","anchor":"field:allergy","source":"rule","memoryId":null},
                   {"level":"advisory","text":"与您提到的「2型糖尿病」相关","anchor":"memory:m1","source":"memory","memoryId":"m1"}
                 ]}
                """);
        when(recordMapper.selectList(any())).thenReturn(List.of(record));

        List<ChatDTO.AlertVO> alerts = service.sessionDetail(ME, "s1").cards().get(0).alerts();

        assertEquals(2, alerts.size());
        assertEquals("hard", alerts.get(0).level());
        assertEquals("rule", alerts.get(0).source());
        assertNull(alerts.get(0).memoryId(), "档案硬警报没有记忆出处");
        assertEquals("advisory", alerts.get(1).level());
        assertEquals("memory", alerts.get(1).source());
        assertEquals("m1", alerts.get(1).memoryId());
        assertEquals("memory:m1", alerts.get(1).anchor());
        assertEquals("与您提到的「2型糖尿病」相关", alerts.get(1).text());
    }

    @Test
    @DisplayName("老记录没有 alerts / memory 节点：回放给空列表，不炸")
    void cardToleratesMissingAlertsAndMemoryNodes() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(19, 17, 0), SessionStatus.CLOSED, 0));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        GuideRecord record = new GuideRecord();
        record.setId("r1");
        record.setSessionId("s1");
        record.setRecDeptId("d-neuro");
        record.setConfidence(0.85);
        record.setLowConfidence(0);
        // 工单 10/11 之前的老快照：既没有 alerts 也没有 memory
        record.setEvidence("{\"retrieved\":[]}");
        when(recordMapper.selectList(any())).thenReturn(List.of(record));

        RecordDTO.CardVO card = service.sessionDetail(ME, "s1").cards().get(0);

        assertTrue(card.alerts().isEmpty(), "缺节点 → 空列表，不炸");
    }

    @Test
    @DisplayName("一条会话出多张卡：回放两张都在、各插在自己那一轮之后（工单 05 ③）")
    void multipleCardsAreReplayedInPosition() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(20, 9, 0), SessionStatus.CLOSED, 2));
        // 两轮对话：第一轮出卡①、患者补一句 → 第二轮出卡②（挂号挂在②上）。
        // id 用数字串，且按真实插库顺序排：患者消息 → 导诊记录 → AI 回复（saveConclusion 在 saveMessage(AI) 之前）
        ChatMessage q1 = message("s1", MessageRole.USER, "腰疼两天了", at(20, 9, 0));
        q1.setId("1000");
        ChatMessage a1 = message("s1", MessageRole.AI, "建议骨科", at(20, 9, 1));
        a1.setId("1002");
        ChatMessage q2 = message("s1", MessageRole.USER, "还伴着尿频尿急", at(20, 9, 2));
        q2.setId("1003");
        ChatMessage a2 = message("s1", MessageRole.AI, "建议泌尿外科", at(20, 9, 3));
        a2.setId("1005");
        when(messageMapper.selectList(any())).thenReturn(List.of(q1, a1, q2, a2));

        GuideRecord card1 = record("1001", "d-digest", null);
        GuideRecord card2 = record("1004", "d-neuro", "d-neuro");
        when(recordMapper.selectList(any())).thenReturn(List.of(card1, card2));

        RecordDTO.SessionDetailVO vo = service.sessionDetail(ME, "s1");

        assertEquals(2, vo.cards().size(), "一条会话的两张卡都要还回去，不能只给最新那张");
        // 卡①：下一条患者消息是 q2（下标 2）⇒ 插在 a1（下标 1）之后——跟着它自己那一轮走
        assertEquals(1, vo.cards().get(0).afterMessageIndex());
        // 卡②：没有更晚的患者消息 ⇒ 落在最后一条消息之后
        assertEquals(3, vo.cards().get(1).afterMessageIndex());
        // 每张卡的挂号态跟着自己的记录走：挂的是②，①不带就诊信息
        assertFalse(vo.cards().get(0).booked());
        assertTrue(vo.cards().get(1).booked());
        // deptId 同样每张卡取自己那条记录的 rec_dept_id（不是会话里最新的那张）
        assertEquals("d-digest", vo.cards().get(0).deptId());
        assertEquals("d-neuro", vo.cards().get(1).deptId());
    }

    @Test
    @DisplayName("「已挂号 / 挂到哪个科」取**已挂号的那条记录**，不是最新那张（工单 05 ③）")
    void bookedFollowsTheBookedRecordNotTheLatest() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(20, 9, 0), SessionStatus.CLOSED, 1));
        when(messageMapper.selectList(any())).thenReturn(List.of(
                message("s1", MessageRole.USER, "头疼", at(20, 9, 0))));

        GuideRecord earlier = record("2001", "d-digest", null);      // 先出、没挂
        GuideRecord booked = record("2002", "d-neuro", "d-neuro");   // 中间出、挂了这张
        GuideRecord later = record("2003", "d-digest", null);        // 最后出、也没挂
        when(recordMapper.selectList(any())).thenReturn(List.of(earlier, booked, later));

        RecordDTO.SessionItem item = service.sessionDetail(ME, "s1").session();

        assertTrue(item.booked(), "会话里有人挂过号 ⇒ 已挂号");
        assertEquals("神经内科", item.actualDept(), "挂到的是那条记录，不是最新那张（最新是消化内科）");
        // 「结论」仍按最新一张展示：患者最近看到的那张
        assertEquals("消化内科", item.recDept());
    }

    @Test
    @DisplayName("会话没有任何挂号：已挂号为 false、不查实际科室（不产生假事实）")
    void noBookingMeansNotBooked() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(20, 9, 0), SessionStatus.ONGOING, 1));
        when(messageMapper.selectList(any())).thenReturn(List.of(
                message("s1", MessageRole.USER, "头疼", at(20, 9, 0))));
        when(recordMapper.selectList(any())).thenReturn(List.of(record("r1", "d-neuro", null)));

        RecordDTO.SessionItem item = service.sessionDetail(ME, "s1").session();

        assertFalse(item.booked());
        assertNull(item.actualDept());
        assertEquals("神经内科", item.recDept(), "没挂号不影响结论行：仍按最新一张展示");
    }

    @Test
    @DisplayName("按 recordId 查挂号状态：已挂号给出科室与位置（工单 04 的后退进挂号页用）")
    void registerStatusReturnsBooking() {
        GuideRecord booked = record("2002", "d-neuro", "d-neuro");
        when(recordMapper.selectById("2002")).thenReturn(booked);
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(20, 9, 0), SessionStatus.CLOSED, 1));

        RecordDTO.RegisterStatusVO vo = service.registerStatus(ME, "2002");

        assertTrue(vo.booked());
        assertEquals("神经内科", vo.actualDept());
        assertEquals("门诊楼 4 层 A 区", vo.actualDeptLocation());
    }

    @Test
    @DisplayName("按 recordId 查挂号状态：没挂号 ⇒ booked=false，不编科室")
    void registerStatusWithoutBooking() {
        when(recordMapper.selectById("2001")).thenReturn(record("2001", "d-neuro", null));
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(20, 9, 0), SessionStatus.ONGOING, 1));

        RecordDTO.RegisterStatusVO vo = service.registerStatus(ME, "2001");

        assertFalse(vo.booked());
        assertNull(vo.actualDept());
        assertNull(vo.actualDeptLocation());
    }

    @Test
    @DisplayName("查别人的记录挂号状态：按「不存在」处理（不泄露存在性）")
    void registerStatusOfOthersIsNotFound() {
        when(recordMapper.selectById("2002")).thenReturn(record("2002", "d-neuro", "d-neuro"));
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", OTHER, at(20, 9, 0), SessionStatus.CLOSED, 1));

        assertThrows(BizException.class, () -> service.registerStatus(ME, "2002"));
    }

    @Test
    @DisplayName("同一会话已由另一张卡挂号关闭时，查旧卡挂号状态直接回显已挂科室")
    void registerStatusReturnsBookedDeptWhenSiblingCardBooked() {
        GuideRecord oldCard = record("2001", "d-digest", null);
        GuideRecord bookedCard = record("2002", "d-neuro", "d-neuro");
        when(recordMapper.selectById("2001")).thenReturn(oldCard);
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(20, 9, 0), SessionStatus.CLOSED, 1));
        when(recordMapper.selectList(any())).thenReturn(List.of(oldCard, bookedCard));

        RecordDTO.RegisterStatusVO vo = service.registerStatus(ME, "2001");

        assertTrue(vo.booked());
        assertEquals("d-neuro", vo.actualDeptId());
        assertEquals("神经内科", vo.actualDept());
        assertEquals("门诊楼 4 层 A 区", vo.actualDeptLocation());
        assertFalse(vo.modifiable(), "旧卡自身不是代挂记录，不可从旧卡链接直接触发改科");
        assertEquals("d-digest", vo.recDeptId());
        assertEquals("s1", vo.sessionId());
    }

    @Test
    @DisplayName("结论卡回放：registerSource 透出小写编码，modifiable 仅在 AGENT 时为 true")
    void cardExposesRegisterSourceAndModifiable() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(20, 9, 0), SessionStatus.CLOSED, 0));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        GuideRecord unbooked = record("3001", "d-neuro", null);
        GuideRecord manual = record("3002", "d-neuro", "d-neuro");
        manual.setRegisterSource(RegisterSource.MANUAL);
        GuideRecord agent = record("3003", "d-neuro", "d-neuro");
        agent.setRegisterSource(RegisterSource.AGENT);
        GuideRecord agentModified = record("3004", "d-neuro", "d-digest");
        agentModified.setRegisterSource(RegisterSource.AGENT_MODIFIED);
        when(recordMapper.selectList(any())).thenReturn(List.of(unbooked, manual, agent, agentModified));

        List<RecordDTO.CardVO> cards = service.sessionDetail(ME, "s1").cards();

        assertNull(cards.get(0).registerSource());
        assertFalse(cards.get(0).modifiable());

        assertEquals("manual", cards.get(1).registerSource());
        assertFalse(cards.get(1).modifiable());

        assertEquals("agent", cards.get(2).registerSource());
        assertTrue(cards.get(2).modifiable());

        assertEquals("agent_modified", cards.get(3).registerSource());
        assertFalse(cards.get(3).modifiable());
    }

    @Test
    @DisplayName("查挂号状态：透出 actualDeptId / registerSource / modifiable / recDeptId / recTop3 / sessionId")
    void registerStatusExposesSourceModifiableAndRecTop3() {
        String top3Json = "[{\"deptId\":\"d-neuro\",\"dept\":\"神经内科\",\"confidence\":0.84},"
                + "{\"deptId\":\"d-digest\",\"dept\":\"消化内科\",\"confidence\":0.12}]";

        GuideRecord agentRecord = record("4001", "d-neuro", "d-neuro");
        agentRecord.setRegisterSource(RegisterSource.AGENT);
        agentRecord.setRecTop3(top3Json);
        when(recordMapper.selectById("4001")).thenReturn(agentRecord);
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(20, 9, 0), SessionStatus.CLOSED, 0));

        RecordDTO.RegisterStatusVO agentVo = service.registerStatus(ME, "4001");
        assertTrue(agentVo.booked());
        assertEquals("d-neuro", agentVo.actualDeptId());
        assertEquals("agent", agentVo.registerSource());
        assertTrue(agentVo.modifiable());
        assertEquals("d-neuro", agentVo.recDeptId());
        assertEquals("s1", agentVo.sessionId());
        assertEquals(2, agentVo.recTop3().size());
        assertEquals("d-neuro", agentVo.recTop3().get(0).deptId());
        assertEquals(84, agentVo.recTop3().get(0).pct());

        GuideRecord manualRecord = record("4002", "d-neuro", "d-neuro");
        manualRecord.setRegisterSource(RegisterSource.MANUAL);
        manualRecord.setRecTop3(top3Json);
        when(recordMapper.selectById("4002")).thenReturn(manualRecord);

        RecordDTO.RegisterStatusVO manualVo = service.registerStatus(ME, "4002");
        assertEquals("manual", manualVo.registerSource());
        assertFalse(manualVo.modifiable());

        GuideRecord modifiedRecord = record("4003", "d-neuro", "d-digest");
        modifiedRecord.setRegisterSource(RegisterSource.AGENT_MODIFIED);
        modifiedRecord.setRecTop3(top3Json);
        when(recordMapper.selectById("4003")).thenReturn(modifiedRecord);

        RecordDTO.RegisterStatusVO modifiedVo = service.registerStatus(ME, "4003");
        assertEquals("d-digest", modifiedVo.actualDeptId());
        assertEquals("agent_modified", modifiedVo.registerSource());
        assertFalse(modifiedVo.modifiable());

        GuideRecord unbookedRecord = record("4004", "d-neuro", null);
        unbookedRecord.setRecTop3(top3Json);
        when(recordMapper.selectById("4004")).thenReturn(unbookedRecord);
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(20, 9, 0), SessionStatus.ONGOING, 0));

        RecordDTO.RegisterStatusVO unbookedVo = service.registerStatus(ME, "4004");
        assertFalse(unbookedVo.booked());
        assertNull(unbookedVo.actualDeptId());
        assertNull(unbookedVo.registerSource());
        assertFalse(unbookedVo.modifiable());
        assertEquals("d-neuro", unbookedVo.recDeptId());
        assertEquals(2, unbookedVo.recTop3().size());
        assertEquals("s1", unbookedVo.sessionId());
    }

    @Test
    @DisplayName("同一会话由另一张卡代挂（AGENT）后，查旧卡挂号状态仍不可修改（仅原代挂记录可改）")
    void registerStatusForUnbookedSiblingOfAgentCardIsNotModifiable() {
        GuideRecord oldCard = record("5001", "d-digest", null);
        GuideRecord agentBooked = record("5002", "d-neuro", "d-neuro");
        agentBooked.setRegisterSource(RegisterSource.AGENT);
        when(recordMapper.selectById("5001")).thenReturn(oldCard);
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(20, 9, 0), SessionStatus.CLOSED, 1));
        when(recordMapper.selectList(any())).thenReturn(List.of(oldCard, agentBooked));

        RecordDTO.RegisterStatusVO vo = service.registerStatus(ME, "5001");

        assertTrue(vo.booked());
        assertEquals("d-neuro", vo.actualDeptId());
        assertEquals("agent", vo.registerSource());
        assertFalse(vo.modifiable(), "请求的是未挂号的旧卡 5001，不是代挂卡 5002，modifiable 必须为 false");
    }

    @Test
    @DisplayName("会话回放从 chat_tool_trace 重建近期就诊速览卡，同轮去重并落在对应助手消息之后")
    void sessionDetailRebuildsVisitCardsFromRecentVisitsTraces() {
        com.guide.chat.mapper.ChatToolTraceMapper traceMapper = mock(com.guide.chat.mapper.ChatToolTraceMapper.class);
        ObjectMapper objectMapper = new ObjectMapper();
        RecordService withTraces = new RecordService(sessionMapper, messageMapper, recordMapper, deptService,
                new AnswerParser(objectMapper), chunkTextProvider, objectMapper, traceMapper);

        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(10, 9, 0), SessionStatus.ONGOING, 0));
        ChatMessage u1 = message("s1", MessageRole.USER, "我之前挂过什么科", at(10, 9, 0));
        u1.setId("100");
        ChatMessage a1 = message("s1", MessageRole.INFO, "您最近在消化内科挂过号。", at(10, 9, 1));
        a1.setId("101");
        ChatMessage u2 = message("s1", MessageRole.USER, "这次还是胃胀", at(10, 9, 2));
        u2.setId("102");
        when(messageMapper.selectList(any())).thenReturn(List.of(u1, a1, u2));
        when(recordMapper.selectList(any())).thenReturn(List.of());

        com.guide.chat.entity.ChatToolTrace t1 = new com.guide.chat.entity.ChatToolTrace();
        t1.setId("200");
        t1.setSessionId("s1");
        t1.setMessageId("100");
        t1.setToolName("recent_visits");
        t1.setStatus(com.guide.chat.enums.ToolTraceStatus.OK);
        t1.setResult("{\"count\":1,\"visits\":[{\"sessionId\":\"s-old\",\"time\":\"2026-09-01 08:30\","
                + "\"recommendedDept\":\"消化内科\",\"actualDept\":\"消化内科\",\"followedRecommendation\":true}]}");
        when(traceMapper.selectList(any())).thenReturn(List.of(t1));

        RecordDTO.SessionDetailVO detail = withTraces.sessionDetail(ME, "s1");

        assertEquals(1, detail.visitCards().size());
        RecordDTO.VisitCardVO card = detail.visitCards().get(0);
        assertEquals(1, card.afterMessageIndex(), "卡片应落在第 1 轮助手消息（下标 1）之后、第 2 轮用户消息之前");
        assertEquals(1, card.visits().size());
        assertEquals("s-old", card.visits().get(0).sessionId());
        assertEquals("消化内科", card.visits().get(0).actualDept());
        assertTrue(card.visits().get(0).followedRecommendation());
    }

    @Test
    @DisplayName("会话回放：代挂成功卡以 guide_record 为事实源，用 register_dept 轨迹锚定位置并过滤硬警报")
    void sessionDetailBuildsBookingCardAnchoredByRegisterTrace() {
        com.guide.chat.mapper.ChatToolTraceMapper traceMapper = mock(com.guide.chat.mapper.ChatToolTraceMapper.class);
        ObjectMapper objectMapper = new ObjectMapper();
        RecordService withTraces = new RecordService(sessionMapper, messageMapper, recordMapper, deptService,
                new AnswerParser(objectMapper), chunkTextProvider, objectMapper, traceMapper);

        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(10, 9, 0), SessionStatus.CLOSED, 0));
        ChatMessage u1 = message("s1", MessageRole.USER, "头痛两天了", at(10, 9, 0));
        u1.setId("100");
        ChatMessage a1 = message("s1", MessageRole.AI, "建议就诊神经内科。", at(10, 9, 1));
        a1.setId("102");
        ChatMessage u2 = message("s1", MessageRole.USER, "帮我挂号", at(10, 9, 2));
        u2.setId("103");
        ChatMessage a2 = message("s1", MessageRole.INFO, "已为您挂号神经内科。", at(10, 9, 3));
        a2.setId("104");
        when(messageMapper.selectList(any())).thenReturn(List.of(u1, a1, u2, a2));

        GuideRecord booked = record("101", "d-neuro", "d-neuro");
        booked.setRegisterSource(RegisterSource.AGENT);
        booked.setEvidence("""
                {"retrieved":[],
                 "alerts":[
                   {"level":"hard","text":"与您的过敏史「青霉素类」相关","anchor":"field:allergy","source":"rule","memoryId":null},
                   {"level":"advisory","text":"与您提到的「2型糖尿病」相关","anchor":"memory:m1","source":"memory","memoryId":"m1"}
                 ]}
                """);
        when(recordMapper.selectList(any())).thenReturn(List.of(booked));

        com.guide.chat.entity.ChatToolTrace trace = new com.guide.chat.entity.ChatToolTrace();
        trace.setId("200");
        trace.setSessionId("s1");
        trace.setMessageId("103");
        trace.setToolName("register_dept");
        trace.setStatus(com.guide.chat.enums.ToolTraceStatus.OK);
        trace.setResult("{\"ok\":true,\"recordId\":\"101\",\"deptId\":\"d-neuro\",\"deptName\":\"神经内科\"}");
        when(traceMapper.selectList(any())).thenReturn(List.of(trace));

        RecordDTO.SessionDetailVO detail = withTraces.sessionDetail(ME, "s1");

        assertEquals(1, detail.bookingCards().size());
        RecordDTO.BookingCardVO bc = detail.bookingCards().get(0);
        assertEquals("101", bc.recordId());
        assertEquals(3, bc.afterMessageIndex(), "应落在代挂轮助手回复（下标 3）之后");
        assertEquals("d-neuro", bc.deptId());
        assertEquals("神经内科", bc.deptName());
        assertEquals("门诊楼 4 层 A 区", bc.location());
        assertEquals("agent", bc.registerSource());
        assertTrue(bc.modifiable());
        assertTrue(bc.isTop1());
        assertEquals(1, bc.alerts().size(), "代挂卡只透出硬警报（level=hard），忽略 advisory");
        assertEquals("hard", bc.alerts().get(0).level());
        assertEquals("与您的过敏史「青霉素类」相关", bc.alerts().get(0).text());
    }

    @Test
    @DisplayName("会话回放：代挂改科（agent_modified）后回放反映最新科室与锁定态，不以旧轨迹为准")
    void sessionDetailBookingCardReflectsLiveModifiedDeptNotStaleTrace() {
        com.guide.chat.mapper.ChatToolTraceMapper traceMapper = mock(com.guide.chat.mapper.ChatToolTraceMapper.class);
        ObjectMapper objectMapper = new ObjectMapper();
        RecordService withTraces = new RecordService(sessionMapper, messageMapper, recordMapper, deptService,
                new AnswerParser(objectMapper), chunkTextProvider, objectMapper, traceMapper);

        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(10, 9, 0), SessionStatus.CLOSED, 0));
        ChatMessage u1 = message("s1", MessageRole.USER, "头痛两天了", at(10, 9, 0));
        u1.setId("100");
        ChatMessage a1 = message("s1", MessageRole.AI, "建议就诊神经内科。", at(10, 9, 1));
        a1.setId("102");
        ChatMessage u2 = message("s1", MessageRole.USER, "帮我挂号", at(10, 9, 2));
        u2.setId("103");
        ChatMessage a2 = message("s1", MessageRole.INFO, "已为您挂号神经内科。", at(10, 9, 3));
        a2.setId("104");
        when(messageMapper.selectList(any())).thenReturn(List.of(u1, a1, u2, a2));

        // guide_record 已被患者改成消化内科并锁定为 agent_modified
        GuideRecord modified = record("101", "d-neuro", "d-digest");
        modified.setRegisterSource(RegisterSource.AGENT_MODIFIED);
        when(recordMapper.selectList(any())).thenReturn(List.of(modified));

        // 轨迹里仍然是当时挂神经内科的旧结果
        com.guide.chat.entity.ChatToolTrace trace = new com.guide.chat.entity.ChatToolTrace();
        trace.setId("200");
        trace.setSessionId("s1");
        trace.setMessageId("103");
        trace.setToolName("register_dept");
        trace.setStatus(com.guide.chat.enums.ToolTraceStatus.OK);
        trace.setResult("{\"ok\":true,\"recordId\":\"101\",\"deptId\":\"d-neuro\",\"deptName\":\"神经内科\"}");
        when(traceMapper.selectList(any())).thenReturn(List.of(trace));

        RecordDTO.SessionDetailVO detail = withTraces.sessionDetail(ME, "s1");

        assertEquals(1, detail.bookingCards().size());
        RecordDTO.BookingCardVO bc = detail.bookingCards().get(0);
        assertEquals("d-digest", bc.deptId(), "事实源是 guide_record，应返回改科后的消化内科");
        assertEquals("消化内科", bc.deptName());
        assertEquals("门诊楼 3 层 A 区", bc.location());
        assertEquals("agent_modified", bc.registerSource());
        assertFalse(bc.modifiable(), "改科后已锁定，modifiable 必须为 false");
        assertFalse(bc.isTop1(), "实际科室不再等于原 Top1 推荐科室");
    }

    @Test
    @DisplayName("会话回放：register_dept 轨迹缺失时（如轨迹写失败），代挂卡仍重建并回落到会话末条消息")
    void sessionDetailBookingCardFallsBackWhenTraceMissing() {
        com.guide.chat.mapper.ChatToolTraceMapper traceMapper = mock(com.guide.chat.mapper.ChatToolTraceMapper.class);
        ObjectMapper objectMapper = new ObjectMapper();
        RecordService withTraces = new RecordService(sessionMapper, messageMapper, recordMapper, deptService,
                new AnswerParser(objectMapper), chunkTextProvider, objectMapper, traceMapper);

        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(10, 9, 0), SessionStatus.CLOSED, 0));
        ChatMessage u1 = message("s1", MessageRole.USER, "头痛", at(10, 9, 0));
        u1.setId("100");
        ChatMessage a1 = message("s1", MessageRole.AI, "建议神经内科", at(10, 9, 1));
        a1.setId("102");
        ChatMessage u2 = message("s1", MessageRole.USER, "帮我挂号", at(10, 9, 2));
        u2.setId("103");
        ChatMessage a2 = message("s1", MessageRole.INFO, "已为您挂号神经内科", at(10, 9, 3));
        a2.setId("104");
        when(messageMapper.selectList(any())).thenReturn(List.of(u1, a1, u2, a2));

        GuideRecord agent = record("101", "d-neuro", "d-neuro");
        agent.setRegisterSource(RegisterSource.AGENT);
        when(recordMapper.selectList(any())).thenReturn(List.of(agent));
        when(traceMapper.selectList(any())).thenReturn(List.of());

        RecordDTO.SessionDetailVO detail = withTraces.sessionDetail(ME, "s1");

        assertEquals(1, detail.bookingCards().size());
        assertEquals(3, detail.bookingCards().get(0).afterMessageIndex(), "缺轨迹时回落到最后一条消息下标");
        assertEquals("神经内科", detail.bookingCards().get(0).deptName());
        assertTrue(detail.bookingCards().get(0).modifiable());
    }

    @Test
    @DisplayName("会话回放：患者手动挂号（manual）不生成代挂成功卡")
    void sessionDetailExcludesManualBookingFromBookingCards() {
        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(10, 9, 0), SessionStatus.CLOSED, 0));
        ChatMessage u1 = message("s1", MessageRole.USER, "头痛", at(10, 9, 0));
        u1.setId("100");
        ChatMessage a1 = message("s1", MessageRole.AI, "建议神经内科", at(10, 9, 1));
        a1.setId("102");
        when(messageMapper.selectList(any())).thenReturn(List.of(u1, a1));

        GuideRecord manual = record("101", "d-neuro", "d-neuro");
        manual.setRegisterSource(RegisterSource.MANUAL);
        when(recordMapper.selectList(any())).thenReturn(List.of(manual));

        RecordDTO.SessionDetailVO detail = service.sessionDetail(ME, "s1");

        assertTrue(detail.bookingCards().isEmpty(), "manual 手动挂号不应生成代挂成功卡");
    }

    @Test
    @DisplayName("会话回放：进行中会话存在 paused 断点时返回 activeCheckpoint，支撑刷新与切会话恢复")
    void sessionDetailReturnsActiveCheckpointForOngoingPausedSession() {
        com.guide.chat.mapper.ChatCheckpointMapper cpMapper = mock(com.guide.chat.mapper.ChatCheckpointMapper.class);
        ObjectMapper objectMapper = new ObjectMapper();
        RecordService withCp = new RecordService(sessionMapper, messageMapper, recordMapper, deptService,
                new AnswerParser(objectMapper), chunkTextProvider, objectMapper, null, cpMapper, new PromptProperties());

        when(sessionMapper.selectById("s1")).thenReturn(session("s1", ME, at(10, 9, 0), SessionStatus.ONGOING, 0));
        ChatMessage u1 = message("s1", MessageRole.USER, "胸闷三天", at(10, 9, 0));
        u1.setId("100");
        when(messageMapper.selectList(any())).thenReturn(List.of(u1));
        when(recordMapper.selectList(any())).thenReturn(List.of());

        com.guide.chat.entity.ChatCheckpoint cp = new com.guide.chat.entity.ChatCheckpoint();
        cp.setId("cp-9");
        cp.setSessionId("s1");
        cp.setUserId(ME);
        cp.setStatus(com.guide.chat.enums.CheckpointStatus.PAUSED);
        cp.setStage(com.guide.chat.enums.CheckpointStage.STREAMING_OUTPUT);
        cp.setPartialReply("建议先完善心电图");
        when(cpMapper.selectOne(any())).thenReturn(cp);

        RecordDTO.SessionDetailVO detail = withCp.sessionDetail(ME, "s1");

        assertEquals(new RecordDTO.ActiveCheckpointVO("cp-9", "streaming_output", "建议先完善心电图"),
                detail.activeCheckpoint());
    }

    @Test
    @DisplayName("会话回放：已关闭会话或无 paused 断点时不返回 activeCheckpoint")
    void sessionDetailHidesCheckpointWhenClosedOrNotPaused() {
        com.guide.chat.mapper.ChatCheckpointMapper cpMapper = mock(com.guide.chat.mapper.ChatCheckpointMapper.class);
        ObjectMapper objectMapper = new ObjectMapper();
        RecordService withCp = new RecordService(sessionMapper, messageMapper, recordMapper, deptService,
                new AnswerParser(objectMapper), chunkTextProvider, objectMapper, null, cpMapper, new PromptProperties());

        when(sessionMapper.selectById("s-closed")).thenReturn(session("s-closed", ME, at(10, 9, 0), SessionStatus.CLOSED, 0));
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(recordMapper.selectList(any())).thenReturn(List.of());
        com.guide.chat.entity.ChatCheckpoint cp = new com.guide.chat.entity.ChatCheckpoint();
        cp.setId("cp-10");
        cp.setStatus(com.guide.chat.enums.CheckpointStatus.PAUSED);
        cp.setStage(com.guide.chat.enums.CheckpointStage.BEFORE_LLM);
        when(cpMapper.selectOne(any())).thenReturn(cp);

        RecordDTO.SessionDetailVO closedDetail = withCp.sessionDetail(ME, "s-closed");
        assertNull(closedDetail.activeCheckpoint(), "已关闭会话绝不能再暴露可续跑断点");

        when(sessionMapper.selectById("s-ongoing")).thenReturn(session("s-ongoing", ME, at(10, 9, 0), SessionStatus.ONGOING, 0));
        when(cpMapper.selectOne(any())).thenReturn(null);
        RecordDTO.SessionDetailVO noCpDetail = withCp.sessionDetail(ME, "s-ongoing");
        assertNull(noCpDetail.activeCheckpoint());
    }

    // ---------------------------------------------------------------- 夹具

    private Dept dept(String id, String name, String location) {
        Dept dept = new Dept();
        dept.setId(id);
        dept.setName(name);
        dept.setLocation(location);
        dept.setEnabled(1);
        return dept;
    }

    private ChatSession session(String id, String userId, LocalDateTime createdAt, SessionStatus status, int askRound) {
        ChatSession session = new ChatSession();
        session.setId(id);
        session.setUserId(userId);
        session.setStatus(status);
        session.setAskRound(askRound);
        session.setHasResult(status == SessionStatus.CLOSED ? 1 : 0);
        session.setCreatedAt(createdAt);
        return session;
    }

    private ChatMessage message(String sessionId, MessageRole role, String content, LocalDateTime at) {
        ChatMessage message = new ChatMessage();
        message.setSessionId(sessionId);
        message.setRole(role);
        message.setContent(content);
        message.setCreatedAt(at);
        return message;
    }

    /** 一条导诊记录；{@code actualDeptId} 为空即这条卡没挂号 */
    private GuideRecord record(String id, String recDeptId, String actualDeptId) {
        GuideRecord record = new GuideRecord();
        record.setId(id);
        record.setSessionId("s1");
        record.setRecDeptId(recDeptId);
        record.setActualDeptId(actualDeptId);
        record.setLowConfidence(0);
        return record;
    }

    /** 2026-09-{day} {h}:{m} —— 用固定年份，断言里好对 */
    private LocalDateTime at(int day, int hour, int minute) {
        return LocalDateTime.of(2026, 9, day, hour, minute);
    }
}
