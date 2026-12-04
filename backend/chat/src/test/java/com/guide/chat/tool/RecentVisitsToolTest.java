package com.guide.chat.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.mapper.GuideRecordMapper;
import com.guide.kb.entity.Dept;
import com.guide.kb.service.DeptService;
import com.guide.llm.client.ToolDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * recent_visits 工具的外部契约（缝一的工具侧补充）。
 *
 * <p>只断言工具可观察的行为：给模型的工具定义、按当前用户查询、返回字段与顺序、
 * 空结果与参数越界的分流。用户标识来自 {@link AgentToolContext}，模型参数不能指定。
 */
class RecentVisitsToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private GuideRecordMapper recordMapper;
    private DeptService deptService;
    private RecentVisitsTool tool;
    private AgentToolContext context;

    @BeforeEach
    void setUp() {
        recordMapper = mock(GuideRecordMapper.class);
        deptService = mock(DeptService.class);
        tool = new RecentVisitsTool(recordMapper, deptService, JSON);
        context = new AgentToolContext("u1", "s1", null);
        when(recordMapper.findRecentVisits(anyString(), anyInt())).thenReturn(List.of());
        when(deptService.getById(anyString())).thenReturn(null);
    }

    @Test
    @DisplayName("工具定义：name=recent_visits，limit 为 1–3 的整数、默认 2，参数里没有 userId")
    @SuppressWarnings("unchecked")
    void definitionSchema() {
        ToolDefinition definition = tool.definition();

        assertThat(definition.name()).isEqualTo("recent_visits");
        assertThat(definition.description()).contains("未归档").contains("已挂号").contains("复诊").contains("挂号").contains("既往就诊");
        assertThat(definition.parameters()).containsEntry("type", "object");

        Map<String, Object> properties = (Map<String, Object>) definition.parameters().get("properties");
        assertThat(properties).containsOnlyKeys("limit");
        Map<String, Object> limit = (Map<String, Object>) properties.get("limit");
        assertThat(limit).containsEntry("type", "integer")
                .containsEntry("minimum", 1)
                .containsEntry("maximum", 3)
                .containsEntry("default", 2);
        assertThat(definition.parameters()).doesNotContainKey("required");
        assertThat(properties).doesNotContainKey("userId");
    }

    @Test
    @DisplayName("省略 limit 默认取 2 条，只查当前用户；返回时间、推荐科室、实际科室、是否采纳")
    void defaultsToTwoAndMapsCurrentUserVisits() {
        GuideRecord followed = record("s-hist-1", "d-cardio", "d-cardio", 1, LocalDateTime.of(2026, 11, 20, 9, 30));
        GuideRecord switched = record("s-hist-2", "d-resp", "d-cardio", 0, LocalDateTime.of(2026, 11, 12, 14, 5));
        when(recordMapper.findRecentVisits("u1", 2)).thenReturn(List.of(followed, switched));
        when(deptService.getById("d-cardio")).thenReturn(dept("d-cardio", "心血管内科"));
        when(deptService.getById("d-resp")).thenReturn(dept("d-resp", "呼吸内科"));

        ToolExecution execution = tool.execute(context, "{}");

        assertTrue(execution.ok());
        verify(recordMapper).findRecentVisits("u1", 2);

        JsonNode json = read(execution.resultJson());
        assertThat(json.path("count").asInt()).isEqualTo(2);
        JsonNode first = json.path("visits").get(0);
        assertThat(first.path("sessionId").asText()).isEqualTo("s-hist-1");
        assertThat(first.path("time").asText()).isEqualTo("2026-11-20 09:30");
        assertThat(first.path("recommendedDept").asText()).isEqualTo("心血管内科");
        assertThat(first.path("actualDept").asText()).isEqualTo("心血管内科");
        assertTrue(first.path("followedRecommendation").asBoolean());

        JsonNode second = json.path("visits").get(1);
        assertThat(second.path("sessionId").asText()).isEqualTo("s-hist-2");
        assertThat(second.path("time").asText()).isEqualTo("2026-11-12 14:05");
        assertThat(second.path("recommendedDept").asText()).isEqualTo("呼吸内科");
        assertThat(second.path("actualDept").asText()).isEqualTo("心血管内科");
        assertFalse(second.path("followedRecommendation").asBoolean());
    }

    @Test
    @DisplayName("模型参数里的 userId 被忽略：查询只认服务端注入的当前用户")
    void modelSuppliedUserIdIsIgnored() {
        tool.execute(context, "{\"limit\":1,\"userId\":\"u2\"}");

        verify(recordMapper).findRecentVisits("u1", 1);
        verify(recordMapper, never()).findRecentVisits("u2", 1);
    }

    @Test
    @DisplayName("limit 边界 1 与 3 可用；0/4/负数、非整数、坏 JSON、非对象参数均为工具错误且不查询")
    void limitValidation() {
        for (String arguments : List.of(
                "{\"limit\":0}", "{\"limit\":4}", "{\"limit\":-1}",
                "{\"limit\":\"2\"}", "{\"limit\":2.5}",
                "{not-json", "[1,2]", "\"x\"")) {
            ToolExecution execution = tool.execute(context, arguments);
            assertFalse(execution.ok(), "应判参数错误：" + arguments);
            assertThat(execution.errorMessage()).contains("参数非法");
        }
        verify(recordMapper, never()).findRecentVisits(anyString(), anyInt());

        assertTrue(tool.execute(context, "{\"limit\":1}").ok());
        assertTrue(tool.execute(context, "{\"limit\":3}").ok());
        verify(recordMapper).findRecentVisits("u1", 1);
        verify(recordMapper).findRecentVisits("u1", 3);
    }

    @Test
    @DisplayName("省略 / null / 空参数都回默认 2")
    void missingArgumentsDefaultToTwo() {
        tool.execute(context, null);
        tool.execute(context, "  ");
        tool.execute(context, "null");
        verify(recordMapper, org.mockito.Mockito.times(3)).findRecentVisits("u1", 2);
    }

    @Test
    @DisplayName("顺序按查询返回原样：最近的在前")
    void preservesDescendingOrder() {
        when(recordMapper.findRecentVisits("u1", 3)).thenReturn(List.of(
                record("d1", "d1", 1, LocalDateTime.of(2026, 11, 30, 8, 0)),
                record("d2", "d2", 1, LocalDateTime.of(2026, 11, 20, 8, 0)),
                record("d3", "d3", 1, LocalDateTime.of(2026, 11, 10, 8, 0))));

        JsonNode json = read(tool.execute(context, "{\"limit\":3}").resultJson());

        assertThat(json.path("count").asInt()).isEqualTo(3);
        assertThat(List.of(
                json.path("visits").get(0).path("time").asText(),
                json.path("visits").get(1).path("time").asText(),
                json.path("visits").get(2).path("time").asText()))
                .containsExactly("2026-11-30 08:00", "2026-11-20 08:00", "2026-11-10 08:00");
    }

    @Test
    @DisplayName("查询 SQL 只取本人、已挂号、未归档、双方未删除，并按时间倒序截断")
    void queryRestrictsToCurrentUserAndRegisteredRecords() throws Exception {
        org.apache.ibatis.annotations.Select select = GuideRecordMapper.class
                .getMethod("findRecentVisits", String.class, int.class)
                .getAnnotation(org.apache.ibatis.annotations.Select.class);
        String sql = String.join(" ", select.value());

        assertThat(sql).contains("cs.user_id = #{userId}")
                .contains("cs.deleted = 0")
                .contains("cs.archived = 0")
                .contains("gr.deleted = 0")
                .contains("gr.actual_dept_id IS NOT NULL")
                .contains("ORDER BY gr.created_at DESC, gr.id DESC")
                .contains("LIMIT #{limit}");
        assertThat(sql).containsOnlyOnce("cs.user_id = #{userId}");
        assertThat(sql).containsOnlyOnce("cs.archived = 0");
    }

    @Test
    @DisplayName("与 rag_search 同处注册表：两个工具都向模型暴露，互不覆盖")
    void registersAlongsideRagSearch() {
        RagSearchTool ragSearch = new RagSearchTool(mock(com.guide.rag.RagService.class), JSON);
        ToolRegistry registry = new ToolRegistry(List.of(ragSearch, tool));

        assertThat(registry.names()).containsExactly("rag_search", "recent_visits");
        assertThat(registry.definitions().stream().map(ToolDefinition::name))
                .containsExactly("rag_search", "recent_visits");
        assertThat(registry.find("recent_visits")).isSameAs(tool);
        assertThat(registry.find("rag_search")).isSameAs(ragSearch);
    }

    @Test
    @DisplayName("无记录：正常成功结果，count=0，模型可据此作答")
    void emptyVisitsIsANormalResult() {
        ToolExecution execution = tool.execute(context, "{\"limit\":3}");

        assertTrue(execution.ok());
        verify(recordMapper).findRecentVisits("u1", 3);
        JsonNode json = read(execution.resultJson());
        assertThat(json.path("count").asInt()).isZero();
        assertThat(json.path("visits").isArray()).isTrue();
        assertThat(json.path("visits").size()).isZero();
    }

    private GuideRecord record(String recDeptId, String actualDeptId, int top1Hit, LocalDateTime createdAt) {
        return record(null, recDeptId, actualDeptId, top1Hit, createdAt);
    }

    private GuideRecord record(String sessionId, String recDeptId, String actualDeptId, int top1Hit,
                               LocalDateTime createdAt) {
        GuideRecord record = new GuideRecord();
        record.setSessionId(sessionId);
        record.setRecDeptId(recDeptId);
        record.setActualDeptId(actualDeptId);
        record.setTop1Hit(top1Hit);
        record.setCreatedAt(createdAt);
        return record;
    }

    private Dept dept(String id, String name) {
        Dept dept = new Dept();
        dept.setId(id);
        dept.setName(name);
        return dept;
    }

    private JsonNode read(String json) {
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            throw new AssertionError("工具结果不是合法 JSON：" + json, e);
        }
    }
}
