package com.guide.common.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 启动校验：agent 静态 system 必须只含常量占位符，动态背景模板必须覆盖全部动态块。
 *
 * <p>这是「静态模板逐字节稳定」的启动护栏——动态占位符混进静态模板不会在运行时报错，
 * 只会让前缀缓存静默整段失效，所以必须在启动时拦住。
 */
class PromptPropertiesTest {

    @Test
    @DisplayName("完整配置通过校验")
    void validConfigurationPasses() {
        assertThatCode(() -> valid().validate()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("静态模板缺 {marker}：启动失败")
    void staticTemplateMissingMarkerFails() {
        PromptProperties properties = valid();
        properties.getDiagnosis().setAgentSystemTemplate("IDENTITY[{tool_rules}]");

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("agent-system-template")
                .hasMessageContaining("{marker}");
    }

    @Test
    @DisplayName("静态模板混入动态占位符（如 {profile}）：启动失败并说明原因")
    void staticTemplateWithDynamicPlaceholderFails() {
        PromptProperties properties = valid();
        properties.getDiagnosis().setAgentSystemTemplate("IDENTITY[{marker}][{tool_rules}]{profile}");

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不得包含动态占位符")
                .hasMessageContaining("{profile}");
    }

    @Test
    @DisplayName("动态背景模板缺 {must_retrieve}：启动失败")
    void contextTemplateMissingMustRetrieveFails() {
        PromptProperties properties = valid();
        properties.getDiagnosis().setAgentContextTemplate(
                "CTX[{depts}]{profile}{memory}{parts}{latest_card}{extra}");

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("agent-context-template")
                .hasMessageContaining("{must_retrieve}");
    }

    @Test
    @DisplayName("协议补判指令未配置：启动失败（不能静默退回空指令）")
    void missingRepairInstructionFails() {
        PromptProperties properties = valid();
        properties.getAgent().setRepairInstruction("  ");

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prompts.agent.repair-instruction");
    }

    @Test
    @DisplayName("终态工具静态模板混入动态占位符（如 {depts}）：启动失败并说明原因")
    void toolStaticTemplateWithDynamicPlaceholderFails() {
        PromptProperties properties = valid();
        properties.getDiagnosis().setAgentToolSystemTemplate("IDENTITY[{tool_rules}]{depts}");

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("agent-tool-system-template")
                .hasMessageContaining("不得包含动态占位符")
                .hasMessageContaining("{depts}");
    }

    @Test
    @DisplayName("静态模板混入 {latest_card} 或动态背景模板缺 {latest_card}：均启动失败")
    void latestCardPlaceholderIsForbiddenInStaticAndRequiredInDynamic() {
        PromptProperties staticMarker = valid();
        staticMarker.getDiagnosis().setAgentSystemTemplate("A[{marker}][{tool_rules}]{latest_card}");
        assertThatThrownBy(staticMarker::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("agent-system-template")
                .hasMessageContaining("{latest_card}");

        PromptProperties staticTool = valid();
        staticTool.getDiagnosis().setAgentToolSystemTemplate("AT[{tool_rules}]{latest_card}");
        assertThatThrownBy(staticTool::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("agent-tool-system-template")
                .hasMessageContaining("{latest_card}");

        PromptProperties missingInDynamic = valid();
        missingInDynamic.getDiagnosis().setAgentToolContextTemplate(
                "ATC[{depts}]{profile}{memory}{parts}{must_retrieve}{extra}");
        assertThatThrownBy(missingInDynamic::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("agent-tool-context-template")
                .hasMessageContaining("{latest_card}");
    }

    @Test
    @DisplayName("memory-reconcile 缺 {dialogue} / {memories} / {profile}：启动失败")
    void memoryReconcileMissingPlaceholdersFails() {
        PromptProperties missingDialogue = valid();
        missingDialogue.getMemoryReconcile().setUserTemplate("{memories}{profile}");
        assertThatThrownBy(missingDialogue::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("memory-reconcile.user-template")
                .hasMessageContaining("{dialogue}");

        PromptProperties missingMemories = valid();
        missingMemories.getMemoryReconcile().setUserTemplate("{dialogue}{profile}");
        assertThatThrownBy(missingMemories::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("memory-reconcile.user-template")
                .hasMessageContaining("{memories}");

        PromptProperties missingProfile = valid();
        missingProfile.getMemoryReconcile().setUserTemplate("{dialogue}{memories}");
        assertThatThrownBy(missingProfile::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("memory-reconcile.user-template")
                .hasMessageContaining("{profile}");
    }

    private static PromptProperties valid() {
        PromptProperties p = new PromptProperties();
        p.getDiagnosis().setSystemTemplate(
                "S[{knowledge}][{profile}][{memory}][{parts}][{depts}][{marker}][{extra}][{tool_rules}]");
        p.getDiagnosis().setAgentSystemTemplate("A[{marker}][{tool_rules}]");
        p.getDiagnosis().setAgentContextTemplate("C[{depts}]{profile}{memory}{parts}{latest_card}{must_retrieve}{extra}");
        p.getDiagnosis().setAgentToolSystemTemplate("AT[{tool_rules}]");
        p.getDiagnosis().setAgentToolContextTemplate("ATC[{depts}]{profile}{memory}{parts}{latest_card}{must_retrieve}{extra}");
        p.getAgent().setToolRules("T");
        p.getAgent().setTerminalToolRules("TT");
        p.getAgent().setRepairInstruction("只输出一个含 verdict 的 JSON 对象");
        p.getRewrite().setSystem("R");
        p.getRewrite().setUserTemplate("{dialogue}");
        p.getChat().setTemplateQuestion("q");
        p.getChat().setTemplateQuestionRepeat("qr");
        p.getChat().setBlockedReply("b");
        p.getChat().setWarnReply("w");
        p.getChat().setMuteReply("{minutes}");
        p.getSplit().setSystem("{separator}{target}{max}");
        p.getSplit().setUserTemplate("{text}");
        p.getTermExtract().setSystem("t");
        p.getTermExtract().setUserTemplate("{text}");
        p.getMemoryReconcile().setSystem("mr");
        p.getMemoryReconcile().setUserTemplate("{dialogue}{memories}{profile}");
        p.getMemoryMerge().setSystem("mm");
        p.getMemoryMerge().setUserTemplate("{existing}{incoming}");
        p.getMemoryEnrich().setSystem("me");
        p.getMemoryEnrich().setUserTemplate("{key}{value}{quote}{context}");
        return p;
    }
}
