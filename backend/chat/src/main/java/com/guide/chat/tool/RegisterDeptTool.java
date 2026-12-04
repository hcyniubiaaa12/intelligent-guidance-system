package com.guide.chat.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.guide.chat.service.GuideService;
import com.guide.llm.client.ToolDefinition;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code register_dept} 工具：在对话内为当前患者办理挂号登记（受控写工具）。
 *
 * <p>常驻注册至 {@link ToolRegistry}，不按请求动态增删，确保静态前缀缓存稳定。
 * 安全边界：完全忽略模型可能虚构的 {@code recordId} / {@code deptId} / {@code userId} / {@code sessionId}，
 * 只认服务端注入的 {@link AgentToolContext#userId()} 与 {@link AgentToolContext#sessionId()}，
 * 并交由 {@link GuideService#confirmAgentRegister} 在服务端硬锚定最新结论卡并执行 Top3 与低置信度校验。
 */
@Slf4j
@Component
public class RegisterDeptTool implements AgentTool {

    public static final String NAME = "register_dept";

    private final GuideService guideService;
    private final ObjectMapper objectMapper;

    public RegisterDeptTool(GuideService guideService, ObjectMapper objectMapper) {
        this.guideService = guideService;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public ToolDefinition definition() {
        Map<String, Object> deptName = new LinkedHashMap<>();
        deptName.put("type", "string");
        deptName.put("description", "可选。患者明确指定最新导诊结论卡 Top3 中的备选科室名时传入；留空或省略则默认挂 Top1 主推荐科室。");

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("dept_name", deptName);

        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);

        return ToolDefinition.function(NAME,
                "为当前患者办理挂号登记，仅限本次会话最新导诊结论卡推荐的 Top3 科室（缺省挂 Top1）。"
                        + "仅在患者明确表达委托挂号意愿时调用；单纯询问挂号流程、尚无结论卡、低置信度或患者同时补充新症状时不得调用。",
                parameters);
    }

    @Override
    public ToolExecution execute(AgentToolContext context, String argumentsJson) {
        String userId = context == null ? null : context.userId();
        String sessionId = context == null ? null : context.sessionId();
        if (userId == null || userId.isBlank() || sessionId == null || sessionId.isBlank()) {
            return ToolExecution.error("无法确定当前患者或会话，不能办理代挂");
        }

        String deptName;
        try {
            deptName = parseDeptName(argumentsJson);
        } catch (IllegalArgumentException e) {
            return ToolExecution.error(e.getMessage());
        }

        GuideService.AgentRegisterResult result = guideService.confirmAgentRegister(userId, sessionId, deptName);
        String json = toResultJson(result);
        if (result.ok()) {
            log.info("[tool={}] 代挂成功：recordId={} deptName={} isTop1={} alerts={}",
                    NAME, result.recordId(), result.deptName(), result.isTop1(), result.alerts().size());
            return ToolExecution.ok(json);
        }
        log.info("[tool={}] 代挂被服务端拒绝：errorCode={} message={}",
                NAME, result.errorCode(), result.message());
        return ToolExecution.error(result.message(), json);
    }

    /**
     * 解析可选 {@code dept_name}：缺省 / null / 空白串回 null（表示默认挂 Top1）；
     * 模型若夹带 {@code recordId} / {@code deptId} / {@code userId} 等字段一律忽略。
     */
    private String parseDeptName(String argumentsJson) {
        String raw = argumentsJson == null ? "" : argumentsJson.strip();
        if (raw.isEmpty()) {
            return null;
        }
        JsonNode args;
        try {
            args = objectMapper.readTree(raw);
        } catch (Exception e) {
            throw new IllegalArgumentException("参数非法：arguments 不是合法 JSON");
        }
        if (args == null || args.isNull()) {
            return null;
        }
        if (!args.isObject()) {
            throw new IllegalArgumentException("参数非法：arguments 必须是 JSON 对象");
        }
        JsonNode deptNode = args.get("dept_name");
        if (deptNode == null || deptNode.isNull()) {
            return null;
        }
        if (!deptNode.isTextual()) {
            throw new IllegalArgumentException("参数非法：dept_name 必须是字符串");
        }
        String value = deptNode.asText().strip();
        return value.isEmpty() ? null : value;
    }

    /**
     * 统一组装 {@code register_dept} 成功 / 幂等回包的 10 字段 JSON，供 {@link RegisterDeptTool}
     * 与 {@link com.guide.chat.service.AgentLoopService} 的同轮幂等短路共用，确保两处协议字段不漂移。
     */
    public static String toBookingResultJson(ObjectMapper objectMapper, boolean alreadyBooked, String message,
                                             String recordId, String deptId, String deptName, String location,
                                             String registerSource, boolean modifiable, boolean isTop1,
                                             List<String> alerts) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("ok", true);
        if (alreadyBooked) {
            root.put("alreadyBooked", true);
            if (message != null && !message.isBlank()) {
                root.put("message", message);
            }
        }
        root.put("recordId", recordId);
        root.put("deptId", deptId);
        root.put("deptName", deptName);
        if (location == null) {
            root.putNull("location");
        } else {
            root.put("location", location);
        }
        root.put("registerSource", registerSource);
        root.put("modifiable", modifiable);
        root.put("isTop1", isTop1);
        ArrayNode alertsNode = root.putArray("alerts");
        if (alerts != null) {
            alerts.forEach(alertsNode::add);
        }
        return root.toString();
    }

    private String toResultJson(GuideService.AgentRegisterResult result) {
        if (result.ok()) {
            return toBookingResultJson(objectMapper, result.alreadyBooked(), result.message(),
                    result.recordId(), result.deptId(), result.deptName(), result.location(),
                    result.registerSource(), result.modifiable(), result.isTop1(), result.alerts());
        }
        ObjectNode root = objectMapper.createObjectNode();
        root.put("ok", false);
        root.put("errorCode", result.errorCode());
        root.put("message", result.message());
        if (result.deptId() != null) {
            root.put("deptId", result.deptId());
        }
        if (result.deptName() != null) {
            root.put("deptName", result.deptName());
        }
        if (result.location() != null) {
            root.put("location", result.location());
        }
        if (result.registerSource() != null) {
            root.put("registerSource", result.registerSource());
        }
        if (result.top3() != null && !result.top3().isEmpty()) {
            ArrayNode top3 = root.putArray("top3");
            result.top3().forEach(top3::add);
        }
        return root.toString();
    }
}
