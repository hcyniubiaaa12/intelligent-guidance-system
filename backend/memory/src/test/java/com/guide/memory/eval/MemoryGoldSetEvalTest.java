package com.guide.memory.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.auth.service.SysConfigService;
import com.guide.common.config.PromptProperties;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.DeepSeekChatModel;
import com.guide.llm.config.LlmProperties;
import com.guide.llm.support.HttpJson;
import com.guide.memory.dto.MemoryExtractionResult;
import com.guide.memory.dto.MemoryExtractionResult.BackgroundDraft;
import com.guide.memory.dto.MemoryExtractionResult.PreferenceDraft;
import com.guide.memory.dto.MemoryExtractionResult.ProfileCandidateDraft;
import com.guide.memory.entity.Memory;
import com.guide.memory.enums.MemoryDedupAction;
import com.guide.memory.enums.MemoryType;
import com.guide.memory.service.MemoryExtractor;
import com.guide.memory.service.MemoryExtractor.DedupDecision;
import com.guide.memory.service.MemoryExtractor.DedupItem;
import com.guide.memory.service.MemoryExtractor.ExistingMemory;
import com.guide.memory.support.MemoryDraftDeduper;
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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 长期记忆的 gold set 评估（默认不跑，避免常规测试产生模型费用）。
 *
 * <p><b>怎么开</b>：设置 {@code MEMORY_EVAL=true} 与 DeepSeek Key（环境变量
 * {@code DEEPSEEK_API_KEY}，或 {@code MEMORY_EVAL_CONFIG} 指向本地 application-local.yml）。
 * 复现命令见 {@code docs/memory-gold-set.md}。
 *
 * <p><b>它测什么</b>（2026-11-29 起跑**生产同款两步链路**）：
 * <ul>
 *   <li>抽取样本（无 {@code existing}）：{@link MemoryExtractor#extract(String)}（P1），
 *       算精确率 / 召回率 / 空样本准确率 / 候选月份准确率 / 背景类型准确率。口径仍是**原始 82 条**；</li>
 *   <li>判重样本（带 {@code existing}，D01–D10）：先 P1 抽条目，按生产的字面预去重与
 *       「偏好在前、背景在后」顺序构造待判清单，再调 {@link MemoryExtractor#dedup(List, List)}（P2），
 *       把结论按 {@code item} 挂回实际草稿，最后比对 {@code action} / {@code target}。
 *       这部分**单独汇总，不并入 P/R/F1**。</li>
 * </ul>
 *
 * <p><b>样本量限制</b>：判重只有 10 条（7 update / 2 new / 1 skip），单条对错就是 10–14pp；
 * 结论必须连同样本量一起看，不能用一次运行判定优劣。
 *
 * <p><b>为什么不用 Spring 上下文</b>：评估只需要「真实模型 + prompts.yml + 配置默认值」，
 * 起整个 Spring 会把数据库/Redis/ES 都拖进来。这里手工装配，和纯单测同一思路。
 */
@EnabledIfEnvironmentVariable(named = "MEMORY_EVAL", matches = "true")
class MemoryGoldSetEvalTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("gold set：两步链路逐条抽取/判重并输出两类指标（诊断用，不因指标低而失败）")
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

            // P1 失败按「本轮没抽到」处理并记一条差异：评估不能因为一次模型抖动中断整轮。
            MemoryExtractionResult actual;
            String p1Failure = null;
            try {
                actual = extractor.extract(dialogue);
            } catch (RuntimeException e) {
                actual = MemoryExtractionResult.empty();
                p1Failure = e.getMessage();
            }

            if (!existing.isEmpty()) {
                scoreDedup(extractor, id, expect, actual, existing, dedup, p1Failure);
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
            if (p1Failure != null) {
                failures.add(id + "[" + category + "] P1 失败：" + p1Failure);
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

    private CaseResult score(JsonNode expect, MemoryExtractionResult actual) {
        CaseResult result = new CaseResult();

        List<Expect> expectedPreferences = expectList(expect, "preferences");
        List<PreferenceDraft> actualPreferences = actual.preferences();
        matchValues(expectedPreferences, actualPreferences.stream()
                .map(p -> new Actual(p.value(), null, null)).toList(), result);

        List<Expect> expectedBackgrounds = expectList(expect, "background");
        List<BackgroundDraft> actualBackgrounds = actual.backgrounds();
        matchBackgrounds(expectedBackgrounds, actualBackgrounds, result);

        List<Expect> expectedCandidates = expectList(expect, "candidates");
        List<ProfileCandidateDraft> actualCandidates = actual.candidates();
        matchCandidates(expectedCandidates, actualCandidates, result);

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

    private void matchBackgrounds(List<Expect> expected, List<BackgroundDraft> actual,
                                  CaseResult result) {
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
                    if (e.type.equalsIgnoreCase(Objects.toString(actual.get(hit).type(), ""))) {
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

    private void matchCandidates(List<Expect> expected, List<ProfileCandidateDraft> actual,
                                 CaseResult result) {
        boolean[] used = new boolean[actual.size()];
        for (Expect e : expected) {
            int hit = -1;
            for (int i = 0; i < actual.size() && hit < 0; i++) {
                ProfileCandidateDraft a = actual.get(i);
                if (!used[i]
                        && e.field != null
                        && e.field.equalsIgnoreCase(a.field())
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
                result.extra.add(actual.get(i).field() + ":" + actual.get(i).value());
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

    // ---------------- 判重打分（两步链路） ----------------

    /**
     * 一条判重样本：P1 抽条目 → 生产的字面预去重 → P2 判重 → 按 {@code item} 挂回草稿 → 比对期望。
     *
     * <p>与生产对齐的两个细节：① 字面全等的条目在 P2 之前就被丢掉（生产如此），它的可观察结果是
     * **零写入**，这里记一条合成的 {@code skip} 结论，而不是算成「未抽出」；
     * ② 待判清单顺序固定「偏好在前、背景在后」，item 从 1 起。
     */
    private void scoreDedup(MemoryExtractor extractor, String id, JsonNode expect,
                            MemoryExtractionResult actual, List<ExistingMemory> existing,
                            DedupMetrics metrics, String p1Failure) {
        metrics.cases++;
        StringBuilder line = new StringBuilder();
        if (p1Failure != null) {
            line.append(id).append(" P1 失败：").append(p1Failure);
        }

        // 与生产共用同一个字面预去重函数：评估重现的是「生产怎么去重、怎么编号」，不另写一份。
        List<Memory> remembered = new ArrayList<>();
        for (ExistingMemory memory : existing) {
            Memory row = new Memory();
            row.setType(memory.type());
            row.setMkey(memory.key());
            row.setMvalue(memory.value());
            remembered.add(row);
        }
        MemoryDraftDeduper.Outcome<PreferenceDraft> keptPreferences =
                MemoryDraftDeduper.dedupePreferences(remembered, actual.preferences());
        MemoryDraftDeduper.Outcome<BackgroundDraft> keptBackgrounds =
                MemoryDraftDeduper.dedupeBackgrounds(remembered, actual.backgrounds());

        List<Draft> drafts = new ArrayList<>();
        Map<Draft, DedupDecision> decisions = new HashMap<>();
        for (PreferenceDraft preference : actual.preferences()) {
            drafts.add(Draft.of(MemoryType.PREFERENCE, preference.key(), preference.value()));
        }
        List<Draft> kept = new ArrayList<>();
        for (PreferenceDraft preference : keptPreferences.kept()) {
            kept.add(Draft.of(MemoryType.PREFERENCE, preference.key(), preference.value()));
        }
        for (PreferenceDraft preference : keptPreferences.dropped()) {
            // 与生效旧记忆字面全等：生产在 P2 之前就丢掉，可观察结果是零写入（等价 skip）
            decisions.put(Draft.of(MemoryType.PREFERENCE, preference.key(), preference.value()),
                    new DedupDecision(0, MemoryDedupAction.SKIP, null));
        }
        for (BackgroundDraft background : actual.backgrounds()) {
            drafts.add(Draft.of(backgroundType(background), background.key(), background.value()));
        }
        for (BackgroundDraft background : keptBackgrounds.kept()) {
            kept.add(Draft.of(backgroundType(background), background.key(), background.value()));
        }
        for (BackgroundDraft background : keptBackgrounds.dropped()) {
            decisions.put(Draft.of(backgroundType(background), background.key(), background.value()),
                    new DedupDecision(0, MemoryDedupAction.SKIP, null));
        }

        if (!kept.isEmpty() && !existing.isEmpty()) {
            List<DedupItem> items = kept.stream()
                    .map(d -> new DedupItem(d.type, d.key, d.value)).toList();
            try {
                for (DedupDecision decision : extractor.dedup(items, existing)) {
                    Draft draft = kept.get(decision.item() - 1);
                    decisions.putIfAbsent(draft, decision);
                }
            } catch (RuntimeException e) {
                line.append(" P2 失败：").append(e.getMessage());
            }
        }

        scoreDedupGroup(id, "偏好", expectList(expect, "preferences"),
                draftsOf(drafts, true), decisions, line, metrics);
        scoreDedupGroup(id, "背景", expectList(expect, "background"),
                draftsOf(drafts, false), decisions, line, metrics);
        if (line.length() > 0) {
            metrics.misses.add(line.toString().trim());
        }
    }

    private List<Draft> draftsOf(List<Draft> drafts, boolean preference) {
        return drafts.stream()
                .filter(d -> (d.type == MemoryType.PREFERENCE) == preference)
                .toList();
    }

    private void scoreDedupGroup(String id, String group, List<Expect> expected, List<Draft> actual,
                                 Map<Draft, DedupDecision> decisions, StringBuilder line,
                                 DedupMetrics metrics) {
        boolean[] used = new boolean[actual.size()];
        for (Expect e : expected) {
            int hit = -1;
            for (int i = 0; i < actual.size() && hit < 0; i++) {
                if (!used[i] && dedupValueMatches(e, actual.get(i).value)) {
                    hit = i;
                }
            }
            String want = e.action == null ? "" : e.action.toLowerCase(Locale.ROOT);
            metrics.actionExpected++;
            if (hit < 0) {
                line.append(' ').append(group).append('「').append(e.value).append("」未抽出");
                continue;
            }
            used[hit] = true;
            Draft draft = actual.get(hit);
            DedupDecision got = decisions.get(draft);
            String gotAction = got == null ? "无结论" : got.action().getCode();
            if (want.equals(gotAction)) {
                metrics.actionHit++;
            } else {
                line.append(' ').append(group).append('「').append(e.value)
                        .append("」期望 action=").append(want).append("，实际 ").append(gotAction);
            }
            if (MemoryDedupAction.UPDATE.getCode().equals(want)) {
                metrics.targetExpected++;
                boolean targetOk = got != null
                        && Objects.equals(e.target == null ? null : Integer.valueOf(e.target), got.target());
                if (targetOk) {
                    metrics.targetHit++;
                } else {
                    line.append(' ').append(group).append('「').append(e.value)
                            .append("」期望 target=").append(e.target)
                            .append("，实际 ").append(got == null ? "无结论" : got.target());
                }
            }
        }
    }

    /** 判重样本的值匹配比抽取宽一档：实际值**包含**期望值或任一 aliases 即算命中 */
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
        out.append("\n===== 长期记忆 gold set 评估 =====\n");
        out.append("抽取样本：").append(cases).append(" 条｜判重样本：").append(dedupCases)
                .append(" 条｜耗时 ").append(costMs).append(" ms\n");
        out.append(String.format(Locale.ROOT, "抽取总体：TP=%d FP=%d FN=%d｜P=%.3f R=%.3f F1=%.3f%n",
                total.tp, total.fp, total.fn, total.precision(), total.recall(), total.f1()));
        out.append("空样本准确率：").append(emptyPass).append('/').append(emptyCases)
                .append(emptyCases == 0 ? "（无空样本）" : "").append('\n');
        out.append("候选月份准确率：").append(monthHit).append('/').append(monthExpected).append('\n');
        out.append("背景类型准确率：").append(typeHit).append('/').append(typeExpected).append('\n');
        out.append("\n判重（两步链路，单列汇总、不入 P/R/F1；样本 ")
                .append(dedupCases).append(" 条，单条对错即 10–14pp）：\n");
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
        // 控制台可能不是 UTF-8；评估结果同时写 target 下的文件，便于 Windows 下读取。
        System.out.println(out);
        try {
            Path target = Paths.get("target", "memory-gold-set-eval.txt");
            Files.createDirectories(target.getParent());
            Files.writeString(target, out.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // 写不出文件不影响评估本身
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
        Map<String, Object> extract = map(prompts.get("memory-extract"));
        String system = string(extract.get("system"));
        String userTemplate = string(extract.get("user-template"));
        assertThat(system).as("prompts.memory-extract.system").isNotBlank();
        assertThat(userTemplate).as("prompts.memory-extract.user-template").isNotBlank();
        // 手工装配绕过了 PromptProperties 的 @PostConstruct 占位符校验，
        // 这条断言把「模板必须能被 extract() 渲染」钉在这里：P1 只认 {dialogue}。
        assertThat(userTemplate).as("prompts.memory-extract.user-template 必含 {dialogue}")
                .contains(PromptProperties.PLACEHOLDER_DIALOGUE)
                .doesNotContain("{remembered}");

        Map<String, Object> dedup = map(prompts.get("memory-dedup"));
        String dedupSystem = string(dedup.get("system"));
        String dedupUserTemplate = string(dedup.get("user-template"));
        assertThat(dedupSystem).as("prompts.memory-dedup.system").isNotBlank();
        assertThat(dedupUserTemplate).as("prompts.memory-dedup.user-template 必含两个清单占位符")
                .contains(PromptProperties.PLACEHOLDER_DEDUP_ITEMS)
                .contains(PromptProperties.PLACEHOLDER_DEDUP_MEMORIES);

        PromptProperties properties = new PromptProperties();
        properties.getMemoryExtract().setSystem(system);
        properties.getMemoryExtract().setUserTemplate(userTemplate);
        properties.getMemoryDedup().setSystem(dedupSystem);
        properties.getMemoryDedup().setUserTemplate(dedupUserTemplate);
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
            Map<String, Object> llm = map(map(yaml.get("llm")).get("deepseek"));
            if (apiKey.isBlank()) {
                apiKey = resolvePlaceholder(string(llm.get("api-key")));
            }
            if (System.getenv("MEMORY_EVAL_BASE_URL") == null) {
                String configured = resolvePlaceholder(string(llm.get("base-url")));
                if (!configured.isEmpty()) {
                    baseUrl = configured;
                }
            }
            if (System.getenv("MEMORY_EVAL_MODEL") == null) {
                String configured = resolvePlaceholder(string(llm.get("model")));
                if (!configured.isEmpty()) {
                    model = configured;
                }
            }
        }
        if (apiKey.isBlank() || apiKey.contains("${")) {
            throw new IllegalStateException(
                    "未找到可用的 DeepSeek Key：请设置 DEEPSEEK_API_KEY，或把 MEMORY_EVAL_CONFIG "
                            + "指向含 llm.deepseek.api-key 的 application-local.yml（不要提交密钥）");
        }
        LlmProperties properties = new LlmProperties();
        properties.getDeepseek().setApiKey(apiKey);
        properties.getDeepseek().setBaseUrl(baseUrl);
        properties.getDeepseek().setModel(model);
        properties.getDeepseek().setTemperature(0.3);
        return properties;
    }

    /**
     * 解析 {@code ${ENV:default}} 形式：环境变量优先，否则取默认值。
     *
     * <p>application-local.yml 里的 Key 常写成 {@code ${DEEPSEEK_API_KEY:sk-...}}（占位符 + 本地默认值），
     * 直接把原串当 Key 会被判定为「未配置」。这里按 Spring 的解析顺序取真实值；
     * 默认值只在本机测试进程里使用，不会写进任何输出。
     */
    private static String resolvePlaceholder(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        Matcher matcher = Pattern.compile("^\\$\\{([^:}]+)(?::([^}]*))?}$").matcher(value);
        if (!matcher.matches()) {
            return value;
        }
        String env = System.getenv(matcher.group(1));
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        return matcher.group(2) == null ? "" : matcher.group(2).trim();
    }

    private Path configPath(Path root) {
        String env = System.getenv("MEMORY_EVAL_CONFIG");
        if (env != null && !env.isBlank()) {
            return Paths.get(env);
        }
        Path local = root.resolve("backend/admin/src/main/resources/application-local.yml");
        return Files.exists(local) ? local : null;
    }

    private Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            if (Files.exists(dir.resolve("docs/memory-gold-set.jsonl"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("找不到仓库根（以 docs/memory-gold-set.jsonl 为锚点）");
    }

    private Path pathFromEnv(String name, Path fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : Paths.get(value);
    }

    private int intFromEnv(String name, int fallback) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Math.max(1, Integer.parseInt(value.trim()));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private String envOr(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /**
     * 读样本里的 {@code existing}：type 简写 health/background → 背景，other → 生活背景，
     * 缺省按 background_health；序号 = 数组下标 + 1。
     */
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

    /** 期望 target 只认整数；写坏了按「没有 target」处理，评估不中断 */
    private Integer parseIntOrNull(String raw) {
        try {
            return Integer.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 草稿 type 归一：只有 other 落 background_other，其余按 background_health（与生产同口径） */
    private MemoryType backgroundType(BackgroundDraft draft) {
        return "other".equalsIgnoreCase(draft.type())
                ? MemoryType.BACKGROUND_OTHER : MemoryType.BACKGROUND_HEALTH;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private String string(Object value) {
        return value == null ? "" : value.toString();
    }

    // ---------------- 内部类型 ----------------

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

    /** 判重打分的条目：P1 草稿归一后的形态（偏好 / 两类背景） */
    private record Draft(MemoryType type, String key, String value) {

        private static Draft of(MemoryType type, String key, String value) {
            return new Draft(type, key == null ? "" : key.trim(), value == null ? "" : value.trim());
        }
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
