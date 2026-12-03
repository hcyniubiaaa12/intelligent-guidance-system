package com.guide.rag.support;

import com.guide.common.config.PromptProperties;
import com.guide.common.model.ChunkHit;
import com.guide.llm.client.ChatMsg;
import com.guide.rag.dto.DeptOption;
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

    private String system(List<DeptOption> depts) {
        RagRequest request = new RagRequest("胸闷", List.of(), depts, false, 10, 3, null, List.of(),
                List.of(), null);
        RagContext context = new RagContext("胸闷", "胸闷", List.of(), 0, 0);
        List<ChatMsg> messages = builder.build(request, context);
        return messages.get(0).content();
    }
}
