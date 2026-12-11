package com.guide.memory.service;

import com.guide.common.config.PromptProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code prompts.yml} 里单次状态对账协议、扩写与合并占位符的**真文件**断言（不调模型、零 mock）。
 */
class MemoryPromptsProtocolTest {

    @Test
    @DisplayName("memory-reconcile：替代旧 memory-extract / memory-dedup，三占位符与双数组输出协议齐全")
    void reconcilePromptCarriesUnifiedProtocol() throws Exception {
        Map<String, Object> prompts = promptsSection();
        assertThat(prompts).doesNotContainKeys("memory-extract", "memory-dedup");

        Map<String, Object> reconcile = map(prompts.get("memory-reconcile"));
        String system = string(reconcile.get("system"));
        String user = string(reconcile.get("user-template"));

        assertThat(user).contains(PromptProperties.PLACEHOLDER_DIALOGUE)
                .contains(PromptProperties.PLACEHOLDER_MEMORIES)
                .contains(PromptProperties.PLACEHOLDER_PROFILE);

        assertThat(system)
                .contains("\"memory_ops\"")
                .contains("\"profile_ops\"")
                .contains("add").contains("update").contains("expire").contains("remove")
                .contains("new").contains("supplement").contains("conflict");
    }

    @Test
    @DisplayName("memory-reconcile：防回抄、原话溯源、跨组禁止、医疗安全与禁止自动改档口径齐全")
    void reconcilePromptCarriesSafetyRules() throws Exception {
        Map<String, Object> reconcile = map(promptsSection().get("memory-reconcile"));
        String system = string(reconcile.get("system"));

        assertThat(system)
                .contains("严禁回抄")
                .contains("患者本人发言")
                .contains("严禁跨组")
                .contains("严禁输出 op=\"update\"")
                .contains("不同药物或不同过敏源")
                .contains("拿不准")
                .contains("已停药")
                .contains("明确否认")
                .contains("只读")
                .contains("否定性健康/背景事实")
                .contains("避雷约束");
    }

    @Test
    @DisplayName("memory-enrich：占位符与输出协议齐全（值 + 原话 + 对话上下文）")
    void enrichPromptCarriesEnrichmentProtocol() throws Exception {
        Map<String, Object> enrich = map(promptsSection().get("memory-enrich"));
        String system = string(enrich.get("system"));
        String user = string(enrich.get("user-template"));

        assertThat(user).contains(PromptProperties.PLACEHOLDER_ENRICH_KEY)
                .contains(PromptProperties.PLACEHOLDER_ENRICH_VALUE)
                .contains(PromptProperties.PLACEHOLDER_ENRICH_QUOTE)
                .contains(PromptProperties.PLACEHOLDER_ENRICH_CONTEXT);
        assertThat(system).contains("retrievalText")
                .contains("120")
                .contains("只换说法")
                .contains("不补充事实")
                .contains("上下文");
    }

    @Test
    @DisplayName("memory-merge：两个占位符仍在，并要求 key 取自输入、不许自己编")
    void mergePromptRequiresKeyFromInput() throws Exception {
        Map<String, Object> merge = map(promptsSection().get("memory-merge"));
        String system = string(merge.get("system"));
        String user = string(merge.get("user-template"));

        assertThat(user).contains(PromptProperties.PLACEHOLDER_EXISTING)
                .contains(PromptProperties.PLACEHOLDER_INCOMING);
        assertThat(system).contains("键：值");
        assertThat(system).contains("不要自己编新键");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> promptsSection() throws Exception {
        Path file = repoRoot().resolve("backend/admin/src/main/resources/prompts.yml");
        assertThat(Files.exists(file)).as("prompts.yml 不存在：%s", file).isTrue();
        Map<String, Object> yaml;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            yaml = new Yaml().load(reader);
        }
        return (Map<String, Object>) yaml.get("prompts");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private String string(Object value) {
        return value == null ? "" : value.toString();
    }

    private Path repoRoot() {
        Path current = Paths.get("").toAbsolutePath();
        while (current != null) {
            if (Files.exists(current.resolve("backend/admin/src/main/resources/prompts.yml"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("找不到仓库根（从 " + Paths.get("").toAbsolutePath() + " 往上）");
    }
}
