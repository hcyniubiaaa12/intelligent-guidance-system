package com.guide.memory.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.auth.service.SysConfigService;
import com.guide.common.config.PromptProperties;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.DeepSeekChatModel;
import com.guide.llm.config.LlmProperties;
import com.guide.llm.support.HttpJson;
import com.guide.memory.dto.MemoryReconcileResult;
import com.guide.memory.dto.MemoryReconcileResult.MemoryAdd;
import com.guide.memory.dto.MemoryReconcileResult.MemoryUpdate;
import com.guide.memory.dto.MemoryReconcileResult.ProfileAdd;
import com.guide.memory.enums.MemoryType;
import com.guide.memory.service.MemoryExtractor;
import com.guide.memory.service.MemoryExtractor.ExistingMemory;
import com.guide.memory.service.ProfileCandidateService.ProfileSnapshot;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.yaml.snakeyaml.Yaml;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 长期记忆的 gold set 评估（默认不跑，避免常规测试产生模型费用）。
 *
 * <p><b>怎么开</b>：设置 {@code MEMORY_EVAL=true} 与 DeepSeek Key（环境变量
 * {@code DEEPSEEK_API_KEY}，或 {@code MEMORY_EVAL_CONFIG} 指向本地 application-local.yml）。
 *
 * <p>单次状态对账（{@link MemoryExtractor#reconcile}）：抽取样本传空旧记忆与空档案，
 * 判重样本传 {@code existing}，一次性输出抽取 P/R/F1 与判重 action/target 指标。
 */
@EnabledIfEnvironmentVariable(named = "MEMORY_EVAL", matches = "true")
class MemoryGoldSetEvalTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("gold set：单次状态对账逐条评估并输出抽取与判重两类指标")
    void evaluate() throws Exception {
        Path root = repoRoot();
        Path goldSet = pathFromEnv("MEMORY_EVAL_GOLD_SET",
                root.resolve("docs/memory-gold-set.jsonl"));
        List<JsonNode> cases = loadCases(goldSet);
        int limit = intFromEnv("MEMORY_EVAL_LIMIT", cases.size());
        cases = cases.subList(0, Math.min(limit, cases.size()));

        PromptProperties prompts = loadPrompts(root);
        LlmProperties llm = loadLlm(root);
        ChatModel chat = new DeepSeekChatModel(llm, new HttpJson(new ObjectMapper(), llm));
        SysConfigService sysConfig = mock(SysConfigService.class);
        when(sysConfig.getDouble(SysConfigService.KEY_MEMORY_EXTRACT_CONFIDENCE_MIN,
                SysConfigService.DEFAULT_MEMORY_EXTRACT_CONFIDENCE_MIN))
                .thenReturn(SysConfigService.DEFAULT_MEMORY_EXTRACT_CONFIDENCE_MIN);
        MemoryExtractor extractor = new MemoryExtractor(chat, prompts, sysConfig);

        Metrics total = new Metrics("总体");
        Map<String, Metrics> byCategory = new TreeMap<>();
        int emptyCases = 0;
        int emptyPass = 0;
        int monthExpected = 0;
        int monthHit = 0;
        int typeExpected = 0;
        int typeHit = 0;
        int extractionCases = 0;
        List<String> failures = new ArrayList<>();
        DedupMetrics dedup = new DedupMetrics();

        long start = System.currentTimeMillis();
        for (JsonNode node : cases) {
            String id = text(node, "id");
            String category = text(node, "category");
            String dialogue = text(node, "dialogue");
            JsonNode expect = node.path("expect");
            List<ExistingMemory> existing = existingMemories(node.path("existing"));

            MemoryReconcileResult actual;
            String callFailure = null;
            try {
                actual = extractor.reconcile(dialogue, existing, ProfileSnapshot.empty());
            } catch (RuntimeException e) {
                actual = MemoryReconcileResult.empty();
                callFailure = e.getMessage();
            }

            if (!existing.isEmpty()) {
                scoreDedup(id, expect, actual, existing, dedup, callFailure);
                continue;
            }

            CaseResult result = score(expect, actual);
            extractionCases++;
            Metrics metrics = byCategory.computeIfAbsent(category, Metrics::new);
            merge(total, result);
            merge(metrics, result);

            if (isEmptyCase(expect)) {
                emptyCases++;
                if (result.tp == 0 && result.fp == 0 && result.fn == 0) {
                    emptyPass++;
                }
            }
            monthExpected += result.monthExpected;
            monthHit += result.monthHit;
            typeExpected += result.typeExpected;
            typeHit += result.typeHit;
            if (callFailure != null) {
                failures.add(id + "[" + category + "] 对账失败：" + callFailure);
            } else if (result.fp > 0 || result.fn > 0) {
                failures.add(failureLine(id, category, result));
            }
        }
        long cost = System.currentTimeMillis() - start;

        printReport(extractionCases, dedup.cases, cost, total, byCategory, emptyPass, emptyCases,
                monthHit, monthExpected, typeHit, typeExpected, dedup, failures);
        assertThat(cases).isNotEmpty();
    }

    // ---------------- 抽取打分 ----------------

    private CaseResult score(JsonNode expect, MemoryReconcileResult actual) {
        CaseResult result = new CaseResult();

        List<Expect> expectedPreferences = expectList(expect, "preferences");
        List<Actual> actualPreferences = actual.memoryAdds().stream()
                .filter(a -> a.type() == MemoryType.PREFERENCE)
                .map(p -> new Actual(p.value(), null, null))
                .toList();
        matchValues(expectedPreferences, actualPreferences, result);

        List<Expect> expectedBackgrounds = expectList(expect, "background");
        List<MemoryAdd> actualBackgrounds = actual.memoryAdds().stream()
                .filter(a -> a.type() != MemoryType.PREFERENCE)
                .toList();
        matchBackgrounds(expectedBackgrounds, actualBackgrounds, result);

        List<Expect> expectedCandidates = expectList(expect, "candidates");
        matchCandidates(expectedCandidates, actual.profileAdds(), result);

        return result;
    }

    private void matchValues(List<Expect> expected, List<Actual> actual, CaseResult result) {
        boolean[] used = new boolean[actual.size()];
        for (Expect e : expected) {
            int hit = indexOfValue(e, actual, used);
            if (hit >= 0) {
                used[hit] = true;
                result.tp++;
            } else {
                result.fn++;
                result.missing.add(e.value);
            }
        }
        for (int i = 0; i < actual.size(); i++) {
            if (!used[i]) {
                result.fp++;
                result.extra.add(actual.get(i).value);
            }
        }
    }

    private void matchBackgrounds(List<Expect> expected, List<MemoryAdd> actual, CaseResult result) {
        boolean[] used = new boolean[actual.size()];
        for (Expect e : expected) {
            int hit = -1;
            for (int i = 0; i < actual.size() && hit < 0; i++) {
                if (!used[i] && valueMatches(e, actual.get(i).value())) {
                    hit = i;
                }
            }
            if (hit >= 0) {
                used[hit] = true;
                result.tp++;
                if (e.type != null && !e.type.isBlank()) {
                    result.typeExpected++;
                    String actualType = actual.get(hit).type() == MemoryType.BACKGROUND_OTHER ? "other" : "health";
                    if (e.type.equalsIgnoreCase(actualType)) {
                        result.typeHit++;
                    }
                }
            } else {
                result.fn++;
                result.missing.add(e.value);
            }
        }
        for (int i = 0; i < actual.size(); i++) {
            if (!used[i]) {
                result.fp++;
                result.extra.add(actual.get(i).value());
            }
        }
    }

    private void matchCandidates(List<Expect> expected, List<ProfileAdd> actual, CaseResult result) {
        boolean[] used = new boolean[actual.size()];
        for (Expect e : expected) {
            int hit = -1;
            for (int i = 0; i < actual.size() && hit < 0; i++) {
                ProfileAdd a = actual.get(i);
                if (!used[i]
                        && e.field != null
                        && e.field.equalsIgnoreCase(a.field().getCode())
                        && valueMatches(e, a.value())) {
                    hit = i;
                }
            }
            if (hit >= 0) {
                used[hit] = true;
                result.tp++;
                if (e.occurredOn != null && !e.occurredOn.isBlank()) {
                    result.monthExpected++;
                    if (e.occurredOn.equals(Objects.toString(actual.get(hit).occurredOn(), ""))) {
                        result.monthHit++;
                    }
                }
            } else {
                result.fn++;
                result.missing.add(e.field + ":" + e.value);
            }
        }
        for (int i = 0; i < actual.size(); i++) {
            if (!used[i]) {
                result.fp++;
                result.extra.add(actual.get(i).field().getCode() + ":" + actual.get(i).value());
            }
        }
    }

    private int indexOfValue(Expect expected, List<Actual> actual, boolean[] used) {
        for (int i = 0; i < actual.size(); i++) {
            if (!used[i] && valueMatches(expected, actual.get(i).value)) {
                return i;
            }
        }
        return -1;
    }

    private boolean valueMatches(Expect expected, String actualValue) {
        String actual = normalize(actualValue);
        if (actual.isEmpty()) {
            return false;
        }
        if (actual.equals(normalize(expected.value))) {
            return true;
        }
        for (String alias : expected.aliases) {
            if (actual.equals(normalize(alias))) {
                return true;
            }
        }
        return false;
    }

    private String normalize(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    private void merge(Metrics metrics, CaseResult result) {
        metrics.tp += result.tp;
        metrics.fp += result.fp;
        metrics.fn += result.fn;
    }

    // ---------------- 判重打分（单次对账） ----------------

    private void scoreDedup(String id, JsonNode expect, MemoryReconcileResult actual,
                            List<ExistingMemory> existing, DedupMetrics metrics, String callFailure) {
        metrics.cases++;
        StringBuilder line = new StringBuilder();
        if (callFailure != null) {
            line.append(id).append(" 对账失败：").append(callFailure);
        }

        List<DedupActual> prefActual = new ArrayList<>();
        List<DedupActual> bgActual = new ArrayList<>();
        for (MemoryAdd add : actual.memoryAdds()) {
            DedupActual item = new DedupActual("new", null, add.value());
            if (add.type() == MemoryType.PREFERENCE) {
                prefActual.add(item);
            } else {
                bgActual.add(item);
            }
        }
        for (MemoryUpdate upd : actual.memoryUpdates()) {
            if (upd.target() < 1 || upd.target() > existing.size()) {
                continue;
            }
            DedupActual item = new DedupActual("update", upd.target(), upd.value());
            if (existing.get(upd.target() - 1).type() == MemoryType.PREFERENCE) {
                prefActual.add(item);
            } else {
                bgActual.add(item);
            }
        }

        scoreDedupGroup("偏好", expectList(expect, "preferences"), prefActual, line, metrics);
        scoreDedupGroup("背景", expectList(expect, "background"), bgActual, line, metrics);
        if (line.length() > 0) {
            metrics.misses.add((id + " " + line.toString().trim()).trim());
        }
    }

    private void scoreDedupGroup(String group, List<Expect> expected, List<DedupActual> actual,
                                 StringBuilder line, DedupMetrics metrics) {
        boolean[] used = new boolean[actual.size()];
        for (Expect e : expected) {
            String want = e.action == null ? "" : e.action.toLowerCase(Locale.ROOT);
            metrics.actionExpected++;
            int hit = -1;
            for (int i = 0; i < actual.size() && hit < 0; i++) {
                if (!used[i] && dedupValueMatches(e, actual.get(i).value)) {
                    hit = i;
                }
            }
            if (hit < 0) {
                // 单次对账里等价 skip 不输出操作项
                if ("skip".equals(want)) {
                    metrics.actionHit++;
                } else {
                    line.append(' ').append(group).append('「').append(e.value).append("」未产出");
                }
                continue;
            }
            used[hit] = true;
            DedupActual got = actual.get(hit);
            if (want.equals(got.action)) {
                metrics.actionHit++;
            } else {
                line.append(' ').append(group).append('「').append(e.value)
                        .append("」期望 action=").append(want).append("，实际 ").append(got.action);
            }
            if ("update".equals(want)) {
                metrics.targetExpected++;
                if (Objects.equals(e.target, got.target)) {
                    metrics.targetHit++;
                } else {
                    line.append(' ').append(group).append('「').append(e.value)
                            .append("」期望 target=").append(e.target)
                            .append("，实际 ").append(got.target);
                }
            }
        }
    }

    private boolean dedupValueMatches(Expect expected, String actualValue) {
        String actual = normalize(actualValue);
        if (actual.isEmpty()) {
            return false;
        }
        if (actual.contains(normalize(expected.value))) {
            return true;
        }
        for (String alias : expected.aliases) {
            if (actual.contains(normalize(alias))) {
                return true;
            }
        }
        return false;
    }

    // ---------------- 报告 ----------------

    private void printReport(int cases, int dedupCases, long costMs, Metrics total,
                             Map<String, Metrics> byCategory, int emptyPass, int emptyCases,
                             int monthHit, int monthExpected, int typeHit, int typeExpected,
                             DedupMetrics dedup, List<String> failures) {
        StringBuilder out = new StringBuilder();
        out.append("\n===== 长期记忆 gold set 评估（单次对账） =====\n");
        out.append("抽取样本：").append(cases).append(" 条｜判重样本：").append(dedupCases)
                .append(" 条｜耗时 ").append(costMs).append(" ms\n");
        out.append(String.format(Locale.ROOT, "抽取总体：TP=%d FP=%d FN=%d｜P=%.3f R=%.3f F1=%.3f%n",
                total.tp, total.fp, total.fn, total.precision(), total.recall(), total.f1()));
        out.append("空样本准确率：").append(emptyPass).append('/').append(emptyCases)
                .append(emptyCases == 0 ? "（无空样本）" : "").append('\n');
        out.append("候选月份准确率：").append(monthHit).append('/').append(monthExpected).append('\n');
        out.append("背景类型准确率：").append(typeHit).append('/').append(typeExpected).append('\n');
        out.append("\n判重（单次对账）：\n");
        out.append("  action 命中：").append(dedup.actionHit).append('/').append(dedup.actionExpected)
                .append('\n');
        out.append("  target 命中：").append(dedup.targetHit).append('/').append(dedup.targetExpected)
                .append("（只计期望 update 的条目）\n");
        out.append("\n分类别：\n");
        for (Metrics m : byCategory.values()) {
            out.append(String.format(Locale.ROOT,
                    "  %-12s TP=%3d FP=%3d FN=%3d｜P=%.3f R=%.3f F1=%.3f%n",
                    m.name, m.tp, m.fp, m.fn, m.precision(), m.recall(), m.f1()));
        }
        if (!dedup.misses.isEmpty()) {
            out.append("\n判重差异：\n");
            dedup.misses.forEach(line -> out.append("  ").append(line).append('\n'));
        }
        if (!failures.isEmpty()) {
            out.append("\n逐条差异（value 差异，最多 30 条）：\n");
            failures.stream().limit(30).forEach(line -> out.append("  ").append(line).append('\n'));
        }
        System.out.println(out);
        try {
            Path target = Paths.get("target", "memory-gold-set-eval.txt");
            Files.createDirectories(target.getParent());
            Files.writeString(target, out.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    private String failureLine(String id, String category, CaseResult result) {
        return String.format(Locale.ROOT, "%s[%s] 漏抽=%s｜多抽=%s",
                id, category, result.missing, result.extra);
    }

    // ---------------- 数据/配置加载 ----------------

    private List<JsonNode> loadCases(Path file) throws Exception {
        assertThat(Files.exists(file)).as("gold set 不存在：%s", file).isTrue();
        List<JsonNode> cases = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line == null || line.isBlank()) {
                continue;
            }
            cases.add(MAPPER.readTree(line));
        }
        return cases;
    }

    private PromptProperties loadPrompts(Path root) throws Exception {
        Path file = root.resolve("backend/admin/src/main/resources/prompts.yml");
        assertThat(Files.exists(file)).as("prompts.yml 不存在：%s", file).isTrue();
        Map<String, Object> yaml;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            yaml = new Yaml().load(reader);
        }
        Map<String, Object> prompts = map(yaml.get("prompts"));
        Map<String, Object> reconcile = map(prompts.get("memory-reconcile"));
        String system = string(reconcile.get("system"));
        String userTemplate = string(reconcile.get("user-template"));
        assertThat(system).as("prompts.memory-reconcile.system").isNotBlank();
        assertThat(userTemplate).as("prompts.memory-reconcile.user-template 必含三占位符")
                .contains(PromptProperties.PLACEHOLDER_DIALOGUE)
                .contains(PromptProperties.PLACEHOLDER_MEMORIES)
                .contains(PromptProperties.PLACEHOLDER_PROFILE);

        PromptProperties properties = new PromptProperties();
        properties.getMemoryReconcile().setSystem(system);
        properties.getMemoryReconcile().setUserTemplate(userTemplate);
        return properties;
    }

    private LlmProperties loadLlm(Path root) throws Exception {
        String envKey = System.getenv("DEEPSEEK_API_KEY");
        String apiKey = envKey == null ? "" : envKey.trim();
        String baseUrl = envOr("MEMORY_EVAL_BASE_URL", "https://api.deepseek.com");
        String model = envOr("MEMORY_EVAL_MODEL", "deepseek-chat");

        Path config = configPath(root);
        if (config != null && Files.exists(config)) {
            Map<String, Object> yaml;
            try (Reader reader = Files.newBufferedReader(config, StandardCharsets.UTF_8)) {
                yaml = new Yaml().load(reader);
            }
            Map<String, Object> deepseek = map(map(yaml.get("llm")).get("deepseek"));
            if (apiKey.isEmpty()) {
                apiKey = string(deepseek.get("api-key"));
            }
            if (System.getenv("MEMORY_EVAL_BASE_URL") == null && !string(deepseek.get("base-url")).isBlank()) {
                baseUrl = string(deepseek.get("base-url"));
            }
            if (System.getenv("MEMORY_EVAL_MODEL") == null && !string(deepseek.get("model")).isBlank()) {
                model = string(deepseek.get("model"));
            }
        }

        assertThat(apiKey).as("未找到 DeepSeek API Key：请设 DEEPSEEK_API_KEY 或配 application-local.yml")
                .isNotBlank();
        LlmProperties properties = new LlmProperties();
        properties.getDeepseek().setApiKey(apiKey);
        properties.getDeepseek().setBaseUrl(baseUrl);
        properties.getDeepseek().setModel(model);
        return properties;
    }

    private Path configPath(Path root) {
        String fromEnv = System.getenv("MEMORY_EVAL_CONFIG");
        if (fromEnv != null && !fromEnv.isBlank()) {
            return Paths.get(fromEnv.trim());
        }
        return root.resolve("backend/admin/src/main/resources/application-local.yml");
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

    private Path pathFromEnv(String name, Path fallback) {
        String raw = System.getenv(name);
        return raw == null || raw.isBlank() ? fallback : Paths.get(raw.trim());
    }

    private int intFromEnv(String name, int fallback) {
        String raw = System.getenv(name);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return Integer.parseInt(raw.trim());
    }

    private String envOr(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private List<ExistingMemory> existingMemories(JsonNode nodes) {
        List<ExistingMemory> existing = new ArrayList<>();
        for (JsonNode node : nodes) {
            String value = text(node, "value");
            if (value.isBlank()) {
                continue;
            }
            existing.add(new ExistingMemory(existingType(text(node, "type")),
                    text(node, "key"), value));
        }
        return existing;
    }

    private MemoryType existingType(String raw) {
        String type = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return switch (type) {
            case "preference" -> MemoryType.PREFERENCE;
            case "other", "background_other" -> MemoryType.BACKGROUND_OTHER;
            default -> MemoryType.BACKGROUND_HEALTH;
        };
    }

    private List<Expect> expectList(JsonNode parent, String field) {
        List<Expect> result = new ArrayList<>();
        for (JsonNode node : parent.path(field)) {
            Expect expect = new Expect();
            expect.value = text(node, "value");
            expect.field = text(node, "field");
            expect.occurredOn = text(node, "occurredOn");
            expect.type = text(node, "type");
            expect.action = text(node, "action");
            String target = text(node, "target");
            expect.target = target.isBlank() ? null : parseIntOrNull(target);
            for (JsonNode alias : node.path("aliases")) {
                if (alias.isTextual() && !alias.asText().isBlank()) {
                    expect.aliases.add(alias.asText());
                }
            }
            if (!expect.value.isBlank()) {
                result.add(expect);
            }
        }
        return result;
    }

    private boolean isEmptyCase(JsonNode expect) {
        return expect.path("preferences").isEmpty()
                && expect.path("background").isEmpty()
                && expect.path("candidates").isEmpty();
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? "" : value.asText("").trim();
    }

    private Integer parseIntOrNull(String raw) {
        try {
            return Integer.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private String string(Object value) {
        return value == null ? "" : value.toString();
    }

    private static final class Expect {
        private String value;
        private String field;
        private String occurredOn;
        private String type;
        private String action;
        private Integer target;
        private final List<String> aliases = new ArrayList<>();
    }

    private record Actual(String value, String field, String occurredOn) {
    }

    private record DedupActual(String action, Integer target, String value) {
    }

    private static final class CaseResult {
        private int tp;
        private int fp;
        private int fn;
        private int monthExpected;
        private int monthHit;
        private int typeExpected;
        private int typeHit;
        private final List<String> missing = new ArrayList<>();
        private final List<String> extra = new ArrayList<>();
    }

    private static final class Metrics {
        private final String name;
        private int tp;
        private int fp;
        private int fn;

        private Metrics(String name) {
            this.name = name;
        }

        private double precision() {
            return tp + fp == 0 ? 1d : (double) tp / (tp + fp);
        }

        private double recall() {
            return tp + fn == 0 ? 1d : (double) tp / (tp + fn);
        }

        private double f1() {
            double p = precision();
            double r = recall();
            return p + r == 0 ? 0d : 2 * p * r / (p + r);
        }
    }

    private static final class DedupMetrics {
        private int cases;
        private int actionExpected;
        private int actionHit;
        private int targetExpected;
        private int targetHit;
        private final List<String> misses = new ArrayList<>();
    }
}
