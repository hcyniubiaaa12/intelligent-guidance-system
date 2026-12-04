package com.guide.chat.tool;

import com.guide.llm.client.ToolDefinition;
import com.guide.rag.dto.RagAnswer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 终态 Function Calling 工具定义（工单 D8：三分终态工具替代 {@code ---RESULT---} 文本分隔符）。
 *
 * <p>为什么拆成三个独立工具而不是单一 {@code submit_verdict}：
 * <ul>
 *   <li>三种终态的字段结构截然不同：{@code ask_followup} 与 {@code answer_info} 只需 {@code reply}
 *       一个必填字段，{@code submit_recommendation} 强制校验 {@code dept/confidence/top3/note/cites}；</li>
 *   <li>实测（2026-12-04，deepseek-flash 12 组压力用例）下，三分终态 + {@code tool_choice=auto}
 *       一次协议合规 12/12、路由与科室 12/12、前缀缓存命中 88%、流式首字段 {@code reply} 提取 TTFT
 *       较分隔符方案降低约 490 ms，且对对抗性提示词（要求“不输出 JSON/分隔符”）完全免疫。</li>
 * </ul>
 *
 * <p><b>刻意不注册进 {@link ToolRegistry}、不写入 {@code chat_tool_trace}</b>：
 * 它们不是只读数据查询工具，而是“提交本轮结构化终答”的控制契约；终答走常规 {@code chat_message}
 * 与 {@code guide_record} 落库，不污染业务工具轨迹与历史上下文回放。
 */
public final class TerminalTools {

    public static final String ASK_FOLLOWUP = "ask_followup";
    public static final String ANSWER_INFO = "answer_info";
    public static final String SUBMIT_RECOMMENDATION = "submit_recommendation";

    private static final List<ToolDefinition> DEFINITIONS = List.of(
            buildAskFollowup(),
            buildAnswerInfo(),
            buildSubmitRecommendation());

    private TerminalTools() {
    }

    /** 三个终态工具的固定有序定义列表（顺序稳定，保障前缀缓存命中） */
    public static List<ToolDefinition> definitions() {
        return DEFINITIONS;
    }

    /** 工具名对应的终态判定；非终态工具返回 {@code null} */
    public static RagAnswer.Verdict verdictOf(String toolName) {
        if (toolName == null) {
            return null;
        }
        return switch (toolName) {
            case ASK_FOLLOWUP -> RagAnswer.Verdict.ASK;
            case ANSWER_INFO -> RagAnswer.Verdict.INFO;
            case SUBMIT_RECOMMENDATION -> RagAnswer.Verdict.RECOMMEND;
            default -> null;
        };
    }

    /** 是否属于终态结构化输出工具 */
    public static boolean isTerminal(String toolName) {
        return verdictOf(toolName) != null;
    }

    private static ToolDefinition buildAskFollowup() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("reply", Map.of(
                "type", "string",
                "description", "面向患者的针对性追问（1-2句，禁止出现「注1」等注号）"));
        return ToolDefinition.function(ASK_FOLLOWUP,
                "当患者症状信息不足（缺少性质、时长、诱因、伴随症状等；部位已标明不算缺）时调用，向患者发起追问并结束本轮。",
                Map.of("type", "object", "properties", props, "required", List.of("reply")));
    }

    private static ToolDefinition buildAnswerInfo() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("reply", Map.of(
                "type", "string",
                "description", "面向患者的回复（1-3句，如实复述知识片段或就诊记录，末尾引导描述不适）"));
        return ToolDefinition.function(ANSWER_INFO,
                "当患者询问检查准备、挂号流程、医疗资料或既往就诊记录（非推荐科室）时调用，提交资料回答并结束本轮。",
                Map.of("type", "object", "properties", props, "required", List.of("reply")));
    }

    private static ToolDefinition buildSubmitRecommendation() {
        // reply 刻意排在 LinkedHashMap 第一位，引导模型先输出 reply，配合 JsonStringFieldStreamer 实时流式吐字
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("reply", Map.of(
                "type", "string",
                "description", "面向患者的 1-3 句导诊说明（必须排第一个参数；引用知识片段用「注1」「注2」标注）"));
        props.put("dept", Map.of(
                "type", "string",
                "description", "首选推荐科室（必须是候选科室清单之一）"));
        props.put("confidence", Map.of(
                "type", "number",
                "description", "0 到 1 之间的小数，如实反映把握程度"));

        Map<String, Object> top3ItemProps = new LinkedHashMap<>();
        top3ItemProps.put("dept", Map.of("type", "string"));
        top3ItemProps.put("confidence", Map.of("type", "number"));
        props.put("top3", Map.of(
                "type", "array",
                "description", "最多 3 个候选科室，按置信度递减排列",
                "items", Map.of("type", "object", "properties", top3ItemProps,
                        "required", List.of("dept", "confidence"))));
        props.put("note", Map.of(
                "type", "string",
                "description", "一句简明导诊说明"));
        props.put("cites", Map.of(
                "type", "array",
                "description", "引用的当前轮知识片段注号数组（必须包含注1；无片段可为空数组）",
                "items", Map.of("type", "integer")));

        Map<String, Object> alertItemProps = new LinkedHashMap<>();
        alertItemProps.put("text", Map.of("type", "string"));
        alertItemProps.put("cite", Map.of("type", "integer"));
        alertItemProps.put("field", Map.of("type", "string",
                "enum", List.of("allergy", "medication", "surgery")));
        props.put("alerts", Map.of(
                "type", "array",
                "description", "可选：仅当知识片段与患者健康档案存在明确冲突时填写（最多 3 条，每条须带 cite 或 field 锚点）",
                "items", Map.of("type", "object", "properties", alertItemProps,
                        "required", List.of("text"))));

        return ToolDefinition.function(SUBMIT_RECOMMENDATION,
                "当症状信息充分且已调用 rag_search 拿到知识片段时调用，提交结构化导诊推荐结论并结束本轮。",
                Map.of("type", "object", "properties", props,
                        "required", List.of("reply", "dept", "confidence", "top3", "note", "cites")));
    }
}
