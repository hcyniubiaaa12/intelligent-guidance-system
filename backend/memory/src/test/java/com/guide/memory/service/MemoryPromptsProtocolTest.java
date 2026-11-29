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
 * {@code prompts.yml} 里判重协议与合并占位符的**真文件**断言（不调模型、零 mock）。
 *
 * <p>为什么不用 {@code PromptProperties.validate()} 覆盖：那只校验占位符存在。
 * 这里钉的是「提示词里真的写了 action / target 与四条判重口径」——
 * 协议写在代码里、提示词却漏写，模型不会回这两个字段，落库层就永远只走 new。
 */
class MemoryPromptsProtocolTest {

    @Test
    @DisplayName("memory-extract：user 模板有 {remembered}，system 写清 action / target 与四条判重口径")
    void extractPromptCarriesDedupProtocol() throws Exception {
        Map<String, Object> extract = section("memory-extract");
        String system = string(extract.get("system"));
        String user = string(extract.get("user-template"));

        assertThat(user).contains(PromptProperties.PLACEHOLDER_REMEMBERED)
                .contains(PromptProperties.PLACEHOLDER_DIALOGUE);
        assertThat(system).contains("[偏好]").contains("[背景]").contains("（无）");
        assertThat(system).contains("\"action\"").contains("\"target\"").contains("action=new").contains("target=null");
        assertThat(system).contains("拿不准就 new");
        assertThat(system).contains("同一件事").contains("信息量更大").contains("相反");
        // 偏好与背景不互相合并：target 只能指向同一组
        assertThat(system).contains("永远不是同一件事");
    }

    @Test
    @DisplayName("memory-extract 不再要求 retrievalText（抽取只负责抽什么，扩写走独立调用）")
    void extractPromptDoesNotCarryEnrichmentProtocol() throws Exception {
        Map<String, Object> extract = section("memory-extract");
        String system = string(extract.get("system"));

        assertThat(system).doesNotContain("retrievalText")
                .doesNotContain("检索扩展文本");
    }

    @Test
    @DisplayName("memory-enrich：占位符与输出协议齐全（值 + 原话 + 对话上下文）")
    void enrichPromptCarriesEnrichmentProtocol() throws Exception {
        Map<String, Object> enrich = section("memory-enrich");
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
        Map<String, Object> merge = section("memory-merge");
        String system = string(merge.get("system"));
        String user = string(merge.get("user-template"));

        assertThat(user).contains(PromptProperties.PLACEHOLDER_EXISTING)
                .contains(PromptProperties.PLACEHOLDER_INCOMING);
        assertThat(system).contains("键：值");
        assertThat(system).contains("不要自己编新键");
    }

    @Test
    @DisplayName("memory-dedup：两份分开编号的清单各一个占位符，输出只认 item / action / target")
    void dedupPromptCarriesSplitProtocol() throws Exception {
        Map<String, Object> dedup = section("memory-dedup");
        String system = string(dedup.get("system"));
        String user = string(dedup.get("user-template"));

        assertThat(user).contains(PromptProperties.PLACEHOLDER_DEDUP_ITEMS)
                .contains(PromptProperties.PLACEHOLDER_DEDUP_MEMORIES);
        assertThat(system).contains("\"item\"").contains("\"action\"").contains("\"target\"")
                .contains("action=new").contains("action=update").contains("action=skip");
    }

    @Test
    @DisplayName("memory-dedup：四条口径齐全（同一件事 / 信息量更大或改口 / 等价 skip / 拿不准 new）")
    void dedupPromptCarriesFourRules() throws Exception {
        Map<String, Object> dedup = section("memory-dedup");
        String system = string(dedup.get("system"));

        assertThat(system).contains("同一件事");
        assertThat(system).contains("信息量更大").contains("改口").contains("相反");
        assertThat(system).contains("旧值").contains("等价").contains("skip");
        assertThat(system).contains("拿不准就 new");
    }

    @Test
    @DisplayName("memory-dedup：target 同组限制，且明确禁止回写 value / 新增条目 / 复述对话")
    void dedupPromptRestrictsTargetGroupAndForbidsContent() throws Exception {
        Map<String, Object> dedup = section("memory-dedup");
        String system = string(dedup.get("system"));

        assertThat(system).contains("同一组").contains("跨组");
        assertThat(system).contains("不要回写").contains("不要新增").contains("不要复述");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> section(String name) throws Exception {
        Path file = repoRoot().resolve("backend/admin/src/main/resources/prompts.yml");
        assertThat(Files.exists(file)).as("prompts.yml 不存在：%s", file).isTrue();
        Map<String, Object> yaml;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            yaml = new Yaml().load(reader);
        }
        return (Map<String, Object>) ((Map<String, Object>) yaml.get("prompts")).get(name);
    }

    private String string(Object value) {
        return value == null ? "" : value.toString();
    }

    /** 从当前目录往上找仓库根（含 backend 与 prompts.yml 的那一层） */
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
