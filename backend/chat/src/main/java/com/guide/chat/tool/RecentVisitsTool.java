package com.guide.chat.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.mapper.GuideRecordMapper;
import com.guide.kb.entity.Dept;
import com.guide.kb.service.DeptService;
import com.guide.llm.client.ToolDefinition;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code recent_visits} 工具：读取**当前患者本人**最近未归档的已挂号导诊记录。
 *
 * <p>隐私边界：用户标识只从服务端注入的 {@link AgentToolContext#userId()} 取，
 * 模型参数里即使出现 userId 也一律忽略；查询固定要求
 * {@code actual_dept_id IS NOT NULL}（已挂号）、所属会话未归档（{@code cs.archived = 0}）且两表均未逻辑删除。
 *
 * <p>只返回时间、推荐科室、实际科室、是否采纳推荐（既有 {@code top1_hit} 语义）；
 * 不含医生、号源、时段——系统仍不做预约。工具只读。
 */
@Slf4j
@Component
public class RecentVisitsTool implements AgentTool {

    public static final String NAME = "recent_visits";

    static final int DEFAULT_LIMIT = 2;
    static final int MIN_LIMIT = 1;
    static final int MAX_LIMIT = 3;

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final GuideRecordMapper recordMapper;
    private final DeptService deptService;
    private final ObjectMapper objectMapper;

    public RecentVisitsTool(GuideRecordMapper recordMapper, DeptService deptService,
                            ObjectMapper objectMapper) {
        this.recordMapper = recordMapper;
        this.deptService = deptService;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public ToolDefinition definition() {
        Map<String, Object> limit = new LinkedHashMap<>();
        limit.put("type", "integer");
        limit.put("minimum", MIN_LIMIT);
        limit.put("maximum", MAX_LIMIT);
        limit.put("default", DEFAULT_LIMIT);
        limit.put("description", "返回最近几条记录，默认 2，最多 3");

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("limit", limit);
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        return ToolDefinition.function(NAME,
                "查询当前患者最近未归档的已挂号科室记录，仅在用户询问复诊、挂号、既往就诊相关问题时调用。",
                parameters);
    }

    @Override
    public ToolExecution execute(AgentToolContext context, String argumentsJson) {
        String userId = context == null ? null : context.userId();
        if (userId == null || userId.isBlank()) {
            return ToolExecution.error("无法确定当前患者，不能查询就诊记录");
        }

        int limit;
        try {
            limit = parseLimit(argumentsJson);
        } catch (IllegalArgumentException e) {
            return ToolExecution.error(e.getMessage());
        }

        List<GuideRecord> records = recordMapper.findRecentVisits(userId, limit);
        ObjectNode root = objectMapper.createObjectNode();
        ArrayNode visits = root.putArray("visits");
        for (GuideRecord record : records) {
            ObjectNode visit = visits.addObject();
            if (record.getSessionId() != null && !record.getSessionId().isBlank()) {
                visit.put("sessionId", record.getSessionId());
            }
            LocalDateTime createdAt = record.getCreatedAt();
            if (createdAt == null) {
                visit.putNull("time");
            } else {
                visit.put("time", createdAt.format(TIME_FORMAT));
            }
            putDeptName(visit, "recommendedDept", record.getRecDeptId());
            putDeptName(visit, "actualDept", record.getActualDeptId());
            visit.put("followedRecommendation", Integer.valueOf(1).equals(record.getTop1Hit()));
        }
        root.put("count", visits.size());
        log.info("[tool={}] 查询完成：limit={}｜返回 {} 条已挂号记录", NAME, limit, visits.size());
        return ToolExecution.ok(root.toString());
    }

    /**
     * 解析可选 limit：缺省 / null / 空参数回默认 2；非 JSON 对象、非整数、越界均为参数错误。
     *
     * @throws IllegalArgumentException 参数非法（调用方转成 {@link ToolExecution#error(String)}）
     */
    private int parseLimit(String argumentsJson) {
        String raw = argumentsJson == null ? "" : argumentsJson.strip();
        if (raw.isEmpty()) {
            return DEFAULT_LIMIT;
        }
        JsonNode args;
        try {
            args = objectMapper.readTree(raw);
        } catch (Exception e) {
            throw new IllegalArgumentException("参数非法：arguments 不是合法 JSON");
        }
        if (args == null || args.isNull()) {
            return DEFAULT_LIMIT;
        }
        if (!args.isObject()) {
            throw new IllegalArgumentException("参数非法：arguments 必须是 JSON 对象");
        }
        JsonNode limitNode = args.get("limit");
        if (limitNode == null || limitNode.isNull()) {
            return DEFAULT_LIMIT;
        }
        if (!limitNode.isIntegralNumber()) {
            throw new IllegalArgumentException("参数非法：limit 必须是 1–3 的整数");
        }
        int limit = limitNode.asInt();
        if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("参数非法：limit 必须在 " + MIN_LIMIT + "–" + MAX_LIMIT + " 之间");
        }
        return limit;
    }

    private void putDeptName(ObjectNode visit, String field, String deptId) {
        Dept dept = deptId == null ? null : deptService.getById(deptId);
        if (dept == null || dept.getName() == null) {
            visit.putNull(field);
        } else {
            visit.put(field, dept.getName());
        }
    }
}
