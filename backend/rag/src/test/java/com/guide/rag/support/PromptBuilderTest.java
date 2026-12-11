package com.guide.rag.support;

import com.guide.common.config.PromptProperties;
import com.guide.common.model.ChunkHit;
import com.guide.llm.client.ChatMsg;
import com.guide.rag.dto.DeptOption;
import com.guide.rag.dto.ParentContextHit;
import com.guide.rag.dto.RagContext;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.dto.RagTurn;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 候选科室块渲染（{@code PromptBuilder.deptBlock}）：带简介渲染「- 名称：简介」，
 * 简介为空/空白只渲染「- 名称」——**不出现孤零零的冒号**。
 *
 * <p>纯逻辑单测：手工构造 {@link PromptProperties}（不加载真实 prompts.yml，避免耦合模板其余部分），
 * 只盯候选科室这一段。简介由 chat 组装后经 {@link DeptOption} 传入，rag 不查任何表。
 */
class PromptBuilderTest {

    private PromptBuilder builder;

    @BeforeEach
    void setUp() {
        PromptProperties properties = new PromptProperties();
        properties.getDiagnosis().setSystemTemplate(
                "知识：{knowledge}{profile}\n科室：\n{depts}\n尾{marker}{extra}");
        builder = new PromptBuilder(properties);
    }

    @Test
    @DisplayName("候选科室带简介：渲染成「- 科室名：简介」")
    void deptBlockRendersIntro() {
        String prompt = system(List.of(new DeptOption("d1", "心血管内科", "诊治冠心病、高血压等。")));

        assertThat(prompt).contains("- 心血管内科：诊治冠心病、高血压等。");
    }

    @Test
    @DisplayName("简介为空：只渲染「- 科室名」，不出现多余冒号")
    void blankIntroRendersNameOnly() {
        String prompt = system(List.of(new DeptOption("d2", "老年医学科", "   ")));

        assertThat(prompt).contains("- 老年医学科");
        assertThat(prompt).doesNotContain("老年医学科：");
    }

    @Test
    @DisplayName("简介为 null：同样只渲染「- 科室名」")
    void nullIntroRendersNameOnly() {
        String prompt = system(List.of(new DeptOption("d3", "妇科", null)));

        assertThat(prompt).contains("- 妇科");
        assertThat(prompt).doesNotContain("妇科：");
    }

    @Test
    @DisplayName("无候选科室：渲染「（无可用科室）」")
    void emptyDeptsRenderPlaceholder() {
        String prompt = system(List.of());

        assertThat(prompt).contains("（无可用科室）");
    }

    @Test
    @DisplayName("旧链路 build() 逐字不变：system + 历史 + 当前用户，动态块仍按旧模板填进 system")
    void legacyBuildPromptIsBytePinned() {
        PromptProperties full = new PromptProperties();
        full.getDiagnosis().setSystemTemplate(
                "知识：{knowledge}{profile}{memory}{parts}\n科室：\n{depts}\n尾{marker}{extra}");
        PromptBuilder fullBuilder = new PromptBuilder(full);

        RagRequest request = new RagRequest("当前问题",
                List.of(RagTurn.user("旧问题"), RagTurn.assistant("旧回答")),
                List.of(new DeptOption("d1", "心血管内科", "简介")), false, 10, 3,
                "男，45岁", List.of("胸口"), List.of("回答简短"), null);
        RagContext context = new RagContext("当前问题", "当前问题",
                List.of(new ChunkHit("c1", "d1", "标题", "正文", 0.9)), 1, 1);

        List<ChatMsg> messages = fullBuilder.build(request, context);

        assertThat(messages).extracting(ChatMsg::role)
                .containsExactly("system", "user", "assistant", "user");
        assertThat(messages.get(0).content()).isEqualTo(
                "知识：注1（相关度 0.90）《标题》：正文"
                        + "\n\n【患者健康档案】\n男，45岁"
                        + "\n\n【长期记忆】\n- 患者偏好：回答简短"
                        + "\n\n【患者标明的位置】\n胸口"
                        + "\n科室：\n- 心血管内科：简介\n尾---RESULT---");
        assertThat(messages.get(1).content()).isEqualTo("旧问题");
        assertThat(messages.get(2).content()).isEqualTo("旧回答");
        assertThat(messages.get(3).content()).isEqualTo("当前问题");
    }

    @Test
    @DisplayName("agent 动态背景渲染结论分隔符并保留协议提醒；静态 system 不含提醒且逐字节稳定")
    void agentContextCarriesProtocolReminderWhileStaticSystemStaysStable() {
        PromptProperties properties = new PromptProperties();
        properties.getDiagnosis().setAgentSystemTemplate("AGENT[{marker}][{tool_rules}]");
        properties.getDiagnosis().setAgentContextTemplate(
                "CTX[{depts}]{profile}{memory}{parts}{must_retrieve}{extra}"
                        + "\n\n【协议】最终回复末尾必须另起一行输出 {marker} 与含 verdict 的 JSON 对象。");
        PromptBuilder agentBuilder = new PromptBuilder(properties);
        RagRequest request = new RagRequest("腰部疼痛", List.of(), List.of(), false, 10, 3,
                null, List.of(), List.of(), null);

        ChatMsg context = agentBuilder.agentContext(request, false, false);
        String system = agentBuilder.agentSystem("RULES").content();

        assertThat(context).isNotNull();
        assertThat(context.role()).isEqualTo("system");
        assertThat(context.content())
                .contains(AnswerParser.MARKER)
                .contains("含 verdict 的 JSON 对象")
                .doesNotContain("{marker}");
        assertThat(system).isEqualTo("AGENT[---RESULT---][RULES]");
        assertThat(system).doesNotContain("【协议】");
        assertThat(agentBuilder.agentSystem("RULES").content()).isEqualTo(system);
    }

    @Test
    @DisplayName("必须检索提示按方案 Y 区分：推荐/资料回答必须先检索，信息不足追问可先提问")
    void mustRetrieveHintAllowsAskWithoutRetrieval() {
        PromptProperties properties = new PromptProperties();
        properties.getDiagnosis().setAgentContextTemplate("CTX{must_retrieve}");
        PromptBuilder agentBuilder = new PromptBuilder(properties);
        RagRequest request = new RagRequest("胸口闷三天", List.of(), List.of(), false, 10, 3,
                null, List.of(), List.of(), null);

        String context = agentBuilder.agentContext(request, true, false).content();

        assertThat(context)
                .contains("必须调用 rag_search")
                .contains("verdict=ASK")
                .contains("不必调用 rag_search")
                .contains("verdict=RECOMMEND")
                .contains("verdict=INFO");
    }

    @Test
    @DisplayName("非医疗/症状类轮次不出现检索要求块")
    void noMustRetrieveBlockWhenFlagIsFalse() {
        PromptProperties properties = new PromptProperties();
        properties.getDiagnosis().setAgentContextTemplate("CTX{must_retrieve}");
        PromptBuilder agentBuilder = new PromptBuilder(properties);
        RagRequest request = new RagRequest("你好", List.of(), List.of(), false, 10, 3,
                null, List.of(), List.of(), null);

        String context = agentBuilder.agentContext(request, false, false).content();

        assertThat(context).doesNotContain("【检索要求】").doesNotContain("rag_search");
    }

    @Test
    @DisplayName("agent 静态 system 原样填入工具规则；旧链路 build 不含工具规则（旧模板不承载 agent 语义）")
    void agentSystemRendersToolRulesWhileLegacyPipelineDoesNot() {
        PromptProperties properties = new PromptProperties();
        properties.getDiagnosis().setSystemTemplate("LEGACY[{knowledge}][{marker}]");
        properties.getDiagnosis().setAgentSystemTemplate("AGENT[{marker}][{tool_rules}]");
        PromptBuilder agentBuilder = new PromptBuilder(properties);
        // 决策树的核心两条：不足先 ASK 不检索；推荐/资料回答必须先检索
        String rules = "1. 信息不足直接 ASK，不要调用 rag_search\n2. 推荐科室前必须先调用 rag_search";

        String system = agentBuilder.agentSystem(rules).content();

        assertThat(system).isEqualTo("AGENT[---RESULT---]["
                + "1. 信息不足直接 ASK，不要调用 rag_search\n2. 推荐科室前必须先调用 rag_search]");
        // 旧链路走 system-template，{tool_rules} 不在模板里，agent 规则不得泄漏进去
        RagRequest request = new RagRequest("腰部疼痛", List.of(), List.of(), false, 10, 3,
                null, List.of(), List.of(), null);
        RagContext context = new RagContext("腰部疼痛", "腰部疼痛", List.of(), 0, 0);
        assertThat(agentBuilder.build(request, context).get(0).content())
                .doesNotContain("rag_search").doesNotContain("verdict=ASK");
    }

    @Test
    @DisplayName("旧链路有父块背景时在注号证据后追加独立背景区，不给父块分配注号")
    void legacyBuildAppendsParentContextsWithoutCitationNumbers() {
        PromptProperties props = new PromptProperties();
        props.getDiagnosis().setSystemTemplate("知识：{knowledge}\n尾{marker}");
        PromptBuilder pb = new PromptBuilder(props);

        RagRequest request = new RagRequest("胸痛", List.of(), List.of(new DeptOption("d1", "心内科", null)),
                false, 10, 5, null, List.of(), List.of(), null);
        RagContext context = new RagContext("胸痛", "胸痛",
                List.of(new ChunkHit("c1", "d1", "胸痛表", "劳力性压榨痛建议心内科", 0.91)),
                1, 0, List.of(), "", "胸痛", 0.7,
                List.of(new ParentContextHit("p1", "doc1", "三、胸痛跨科室鉴别决策表",
                        "劳力性压榨痛建议心内科\n\n吸气刺痛建议呼吸内科", 0.02, 1, 2)));

        String sys = pb.build(request, context).get(0).content();

        assertThat(sys).contains("注1（相关度 0.91）《胸痛表》：劳力性压榨痛建议心内科");
        assertThat(sys).contains("【背景上下文（仅助理解，不作引用注号）】\n- 《三、胸痛跨科室鉴别决策表》：劳力性压榨痛建议心内科\n\n吸气刺痛建议呼吸内科");
        assertThat(sys).doesNotContain("注2");
    }

    private String system(List<DeptOption> depts) {
        RagRequest request = new RagRequest("胸闷", List.of(), depts, false, 10, 3, null, List.of(),
                List.of(), null);
        RagContext context = new RagContext("胸闷", "胸闷", List.of(), 0, 0);
        List<ChatMsg> messages = builder.build(request, context);
        return messages.get(0).content();
    }
}
