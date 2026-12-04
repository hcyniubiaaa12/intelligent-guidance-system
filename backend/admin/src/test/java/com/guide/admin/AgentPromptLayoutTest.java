package com.guide.admin;

import com.guide.common.config.PromptProperties;
import com.guide.llm.client.ChatMsg;
import com.guide.rag.dto.DeptOption;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.support.AnswerParser;
import com.guide.rag.support.PromptBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * agent 提示词布局（工单 09）：**逐字节稳定的静态 system** + **每轮变化的普通背景消息**。
 *
 * <p>测试加载真实 prompts.yml，钉住三件事：
 * <ul>
 *   <li>任意档案 / 记忆 / 部位 / 科室 / 强制结论 / 检索要求组合下，静态 system 逐字节相同；</li>
 *   <li>这些动态值只出现在背景消息里，静态 system 一个都不含；</li>
 *   <li>可选段为空时整段消失，不留连续空行。</li>
 * </ul>
 */
class AgentPromptLayoutTest {

    private static final String TOOL_RULES = "TOOL_RULES_MARKER";

    private PromptBuilder builder;
    private String agentSystemTemplate;
    private String agentToolSystemTemplate;
    private String legacySystemTemplate;
    private String toolRules;
    private String terminalToolRules;
    private String repairInstruction;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        InputStream in = getClass().getClassLoader().getResourceAsStream("prompts.yml");
        Map<String, Object> root = new Yaml().load(in);
        Map<String, Object> prompts = (Map<String, Object>) root.get("prompts");
        Map<String, Object> diagnosis = (Map<String, Object>) prompts.get("diagnosis");
        Map<String, Object> agent = (Map<String, Object>) prompts.get("agent");

        PromptProperties properties = new PromptProperties();
        properties.getDiagnosis().setSystemTemplate((String) diagnosis.get("system-template"));
        properties.getDiagnosis().setAgentSystemTemplate((String) diagnosis.get("agent-system-template"));
        properties.getDiagnosis().setAgentContextTemplate((String) diagnosis.get("agent-context-template"));
        properties.getDiagnosis().setAgentToolSystemTemplate((String) diagnosis.get("agent-tool-system-template"));
        properties.getDiagnosis().setAgentToolContextTemplate((String) diagnosis.get("agent-tool-context-template"));
        properties.getAgent().setToolRules((String) agent.get("tool-rules"));
        properties.getAgent().setTerminalToolRules((String) agent.get("terminal-tool-rules"));
        properties.getAgent().setRepairInstruction((String) agent.get("repair-instruction"));
        builder = new PromptBuilder(properties);
        agentSystemTemplate = properties.getDiagnosis().getAgentSystemTemplate();
        agentToolSystemTemplate = properties.getDiagnosis().getAgentToolSystemTemplate();
        legacySystemTemplate = properties.getDiagnosis().getSystemTemplate();
        toolRules = properties.getAgent().getToolRules();
        terminalToolRules = properties.getAgent().getTerminalToolRules();
        repairInstruction = properties.getAgent().getRepairInstruction();
    }

    @Test
    @DisplayName("静态 agent system：不同档案/记忆/部位/科室/强制结论/检索要求下逐字节相同")
    void staticSystemIsByteIdenticalAcrossRequestData() {
        RagRequest first = request("男，58岁，高血压10年，青霉素过敏。",
                List.of("回答简短", "先说结论"), List.of("胸口"),
                List.of(new DeptOption("d1", "心血管内科", "诊治冠心病、高血压。")), true);
        RagRequest second = request("女，32岁，2型糖尿病。",
                List.of("不要用太专业的词"), List.of("左腹部", "左腿"),
                List.of(new DeptOption("d2", "消化内科", "诊治胃炎、消化性溃疡。"),
                        new DeptOption("d3", "内分泌科", "诊治糖尿病。")), false);

        String firstSystem = builder.agentSystem(TOOL_RULES).content();
        String secondSystem = builder.agentSystem(TOOL_RULES).content();

        assertThat(firstSystem).isEqualTo(secondSystem);
        assertThat(firstSystem).contains(TOOL_RULES).contains(AnswerParser.MARKER);
    }

    @Test
    @DisplayName("静态 system 不含任何按请求变化的值；背景消息才承载档案/记忆/部位/科室/强制结论/检索要求")
    void dynamicValuesOnlyAppearInContextMessage() {
        RagRequest request = request("男，58岁，高血压10年，青霉素过敏。",
                List.of("回答简短"), List.of("胸口"),
                List.of(new DeptOption("d1", "内分泌科", "诊治糖尿病。")), true);

        String system = builder.agentSystem(TOOL_RULES).content();
        ChatMsg context = builder.agentContext(request, true, true);
        String dynamic = context.content();

        assertThat(system)
                .doesNotContain("高血压10年").doesNotContain("青霉素过敏")
                .doesNotContain("回答简短").doesNotContain("胸口")
                .doesNotContain("内分泌科").doesNotContain("诊治糖尿病")
                .doesNotContain("追问次数已达上限").doesNotContain("必须调用 rag_search");
        assertThat(dynamic)
                .contains("高血压10年").contains("青霉素过敏")
                .contains("回答简短").contains("胸口")
                .contains("内分泌科").contains("诊治糖尿病")
                .contains("追问次数已达上限").contains("必须调用 rag_search");
        assertThat(context.role()).isEqualTo("system");
    }

    @Test
    @DisplayName("背景消息的可选段为空时整段消失，不留连续空行；候选科室段保持（无科室时给固定提示）")
    void emptyOptionalSectionsLeaveNoBlankGap() {
        RagRequest request = request(null, List.of(), List.of(), List.of(), false);

        String dynamic = builder.agentContext(request, false, false).content();

        assertThat(dynamic).contains("（无可用科室）");
        assertThat(dynamic).doesNotContain("【患者健康档案】")
                .doesNotContain("【长期记忆】")
                .doesNotContain("【患者标明的位置】")
                .doesNotContain("【检索要求】")
                .doesNotContain("【本轮约束】");
        // 协议收尾提醒始终存在（每轮动态背景末尾），它不属于可选段
        assertThat(dynamic).contains("【协议】").contains(AnswerParser.MARKER).contains("verdict");
        assertThat(dynamic).doesNotContain("\n\n\n");
    }

    @Test
    @DisplayName("动态背景末尾带极短协议收尾提醒；静态 system 不承载提醒")
    void contextEndsWithShortProtocolReminder() {
        RagRequest request = request(null, List.of(), List.of(), List.of(), false);

        String system = builder.agentSystem(TOOL_RULES).content();
        String dynamic = builder.agentContext(request, false, false).content();

        assertThat(system).doesNotContain("【协议】").doesNotContain("最终回复末尾必须另起一行输出");
        assertThat(dynamic)
                .contains("【协议】")
                .contains("最终回复末尾必须另起一行输出")
                .contains(AnswerParser.MARKER)
                .contains("verdict");
        assertThat(dynamic.stripTrailing()).endsWith("JSON 对象。");
    }

    @Test
    @DisplayName("真实静态模板只用常量占位符：marker 与工具规则，不含任何动态占位符")
    void realStaticTemplateCarriesOnlyConstantPlaceholders() {
        assertThat(agentSystemTemplate)
                .contains(PromptProperties.PLACEHOLDER_MARKER)
                .contains(PromptProperties.PLACEHOLDER_TOOL_RULES)
                .doesNotContain(PromptProperties.PLACEHOLDER_KNOWLEDGE)
                .doesNotContain(PromptProperties.PLACEHOLDER_PROFILE)
                .doesNotContain(PromptProperties.PLACEHOLDER_MEMORY)
                .doesNotContain(PromptProperties.PLACEHOLDER_PARTS)
                .doesNotContain(PromptProperties.PLACEHOLDER_DEPTS)
                .doesNotContain(PromptProperties.PLACEHOLDER_EXTRA)
                .doesNotContain(PromptProperties.PLACEHOLDER_MUST_RETRIEVE);
    }

    @Test
    @DisplayName("旧链路模板逐字锚点：知识片段表述保持「上方」，工具语义只进 agent 模板")
    void legacySystemTemplateStaysVerbatimAnchor() {
        // prompts.diagnosis.system-template 是回滚与基线评测的锚点（PromptProperties Javadoc：
        // 「保持逐字不变」）。这里钉住最容易被"顺手兼容 agent"改掉的三句——知识只来自上方检索，
        // 「上方或工具返回」这类 agent 语义只允许出现在 agent-system-template / agent.tool-rules。
        assertThat(legacySystemTemplate)
                .contains("结论必须由上方【知识库片段】的注号支撑。")
                .contains("结论仍必须由【知识库片段】的注号支撑。")
                .contains("如实复述上方知识片段");
        assertThat(legacySystemTemplate).doesNotContain("上方或工具返回");
        // agent 语义在 agent 模板里有自己的表述
        assertThat(agentSystemTemplate).contains("工具返回的知识片段注号支撑");
    }

    @Test
    @DisplayName("工具规则是优先级决策树：信息不足先 ASK 不检索；推荐/资料回答必须先 rag_search")
    void toolRulesEncodeRoutingDecisionTree() {
        // 工单 03（方案 Y）：旧的「症状问题一律先检索」与「信息不足不调工具」并列冲突，
        // 这里钉住无冲突的优先级顺序——先判信息是否足够，不足直接 ASK 且不检索；
        // 只有准备推荐科室或回答医疗/流程资料时才必须先 rag_search。
        assertThat(toolRules)
                .contains("先判断信息是否足够")
                .contains("verdict=ASK")
                .contains("不要调用 rag_search")
                .contains("必须先调用 rag_search")
                .contains("recent_visits");
        // 旧的冲突表述必须消失，否则模型又会陷入「症状类必检索 vs 不足就不调工具」的两难
        assertThat(toolRules).doesNotContain("症状、诊疗、科室相关的问题**必须先调用 rag_search**");
    }

    @Test
    @DisplayName("静态 system 渲染真实决策树工具规则，仍不含任何动态占位符或按请求变化的值")
    void staticSystemRendersRealToolRulesWithoutDynamicValues() {
        String system = builder.agentSystem(toolRules).content();

        assertThat(system)
                .contains("先判断信息是否足够")
                .contains("不要调用 rag_search")
                .contains("必须先调用 rag_search")
                .doesNotContain(PromptProperties.PLACEHOLDER_TOOL_RULES)
                .doesNotContain(PromptProperties.PLACEHOLDER_MARKER)
                .doesNotContain(PromptProperties.PLACEHOLDER_KNOWLEDGE)
                .doesNotContain(PromptProperties.PLACEHOLDER_PROFILE)
                .doesNotContain(PromptProperties.PLACEHOLDER_MEMORY)
                .doesNotContain(PromptProperties.PLACEHOLDER_PARTS)
                .doesNotContain(PromptProperties.PLACEHOLDER_DEPTS)
                .doesNotContain(PromptProperties.PLACEHOLDER_EXTRA)
                .doesNotContain(PromptProperties.PLACEHOLDER_MUST_RETRIEVE);
        // 真实工具规则也参与前缀缓存：同一规则渲染两次必须逐字节相同
        assertThat(builder.agentSystem(toolRules).content()).isEqualTo(system);
    }

    @Test
    @DisplayName("协议补判指令外置在 prompts.yml：只补 structured JSON，不重复正文、不再输出分隔符")
    void repairInstructionIsExternalizedAndNonBlank() {
        assertThat(repairInstruction).isNotBlank();
        assertThat(repairInstruction)
                .contains("verdict")
                .contains("RECOMMEND")
                .contains("JSON")
                .contains("不要重复");
        // 补判只补结构化尾巴：正文已经展示给患者，不能再要求输出分隔符
        assertThat(repairInstruction).doesNotContain(AnswerParser.MARKER);
    }

    @Test
    @DisplayName("终态工具模式静态 system 逐字节稳定且不含动态值；动态背景提醒调用三个终态工具之一")
    void terminalToolPromptsStayByteStableAndGuideTerminalTools() {
        RagRequest req = request("男，58岁，青霉素过敏。",
                List.of("回答简短"), List.of("胸口"),
                List.of(new DeptOption("d1", "心血管内科", "诊治冠心病。")), false);

        String sys1 = builder.agentToolSystem("TERMINAL_RULES").content();
        String sys2 = builder.agentToolSystem("TERMINAL_RULES").content();
        String ctx = builder.agentToolContext(req, true, false).content();

        assertThat(sys1).isEqualTo(sys2)
                .contains("TERMINAL_RULES")
                .doesNotContain("青霉素过敏")
                .doesNotContain("心血管内科")
                .doesNotContain(AnswerParser.MARKER);
        assertThat(ctx)
                .contains("心血管内科")
                .contains("青霉素过敏")
                .contains("ask_followup")
                .contains("answer_info")
                .contains("submit_recommendation");
    }

    @Test
    @DisplayName("双模式工具规则包含 register_dept 代挂边界；静态模板禁止 {latest_card}；动态背景承载最新结论卡摘要")
    void registerDeptRulesPresentInBothModesAndLatestCardStaysDynamic() {
        assertThat(agentSystemTemplate).doesNotContain(PromptProperties.PLACEHOLDER_LATEST_CARD);
        assertThat(agentToolSystemTemplate).doesNotContain(PromptProperties.PLACEHOLDER_LATEST_CARD);

        assertThat(toolRules)
                .contains("register_dept")
                .contains("Top3")
                .contains("硬警报")
                .contains("verdict=INFO")
                .doesNotContain("工具是只读的");
        assertThat(terminalToolRules)
                .contains("register_dept")
                .contains("Top3")
                .contains("硬警报")
                .contains("answer_info");

        RagRequest req = request(null, List.of(), List.of(),
                List.of(new DeptOption("d1", "心血管内科", "诊治冠心病。")), false);
        String cardSummary = "状态：可代挂\nTop3 推荐：1. 心血管内科（82%）";
        String markerCtx = builder.agentContext(req, false, false, cardSummary).content();
        String toolCtx = builder.agentToolContext(req, false, false, cardSummary).content();
        assertThat(markerCtx).contains("【当前会话最新结论卡】").contains("心血管内科（82%）");
        assertThat(toolCtx).contains("【当前会话最新结论卡】").contains("心血管内科（82%）");

        // 无结论卡摘要时块整体消失，不留三连换行
        String emptyToolCtx = builder.agentToolContext(req, false, false, null).content();
        assertThat(emptyToolCtx).doesNotContain("【当前会话最新结论卡】").doesNotContain("\n\n\n");
    }

    // —— 夹具 ——

    private static RagRequest request(String profile, List<String> preferences, List<String> parts,
                                      List<DeptOption> depts, boolean forceConclusion) {
        return new RagRequest("胸口闷三天", List.of(), depts, forceConclusion,
                20, 5, profile, parts, preferences, null);
    }
}
