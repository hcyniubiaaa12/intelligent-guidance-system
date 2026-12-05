package com.guide.memory.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.guide.auth.service.SysConfigService;
import com.guide.common.config.PromptProperties;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.memory.dto.MemoryReconcileResult;
import com.guide.memory.dto.MemoryReconcileResult.MemoryAdd;
import com.guide.memory.dto.MemoryReconcileResult.MemoryExpire;
import com.guide.memory.dto.MemoryReconcileResult.MemoryUpdate;
import com.guide.memory.dto.MemoryReconcileResult.ProfileAdd;
import com.guide.memory.dto.MemoryReconcileResult.ProfileRemove;
import com.guide.memory.enums.CandidateField;
import com.guide.memory.enums.CandidateRelation;
import com.guide.memory.enums.MemoryType;
import com.guide.memory.service.ProfileCandidateService.ProfileFactItem;
import com.guide.memory.service.ProfileCandidateService.ProfileSnapshot;
import com.guide.memory.support.CandidateValidator;
import com.guide.memory.support.MemoryExtractValidator;
import com.guide.memory.support.MemoryJsonSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 单次状态对账（{@code memory-reconcile}）与偏好满额合并（{@code memory-merge}）的模型调用与防线解析层。
 *
 * <p><b>「记错记忆不如不记住」零写入契约</b>：模型调用失败、JSON 不可解析、或缺少必填顶层数组
 * {@code memory_ops} / {@code profile_ops} 时，直接抛出 {@link IllegalStateException}，
 * 编排层捕获后执行全批零写入并置位失败标记。单条操作越界、跨组、无患者原话、极性反转、
 * 纯疑问句或低置信度仅在解析层丢弃该条，绝不默认降级为 {@code new}。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryExtractor {

    /** 候选对照说明的最大长度（与 profile_candidate.compare_note 及卡片展示一致） */
    public static final int MAX_COMPARE_NOTE_LENGTH = 40;

    private final ChatModel chatModel;
    private final PromptProperties prompts;
    private final SysConfigService sysConfigService;

    /** 生产入口：使用系统当前月份校验新增候选的 {@code occurredOn} */
    public MemoryReconcileResult reconcile(String dialogue, List<ExistingMemory> existing,
                                           ProfileSnapshot profile) {
        return reconcile(dialogue, existing, profile, YearMonth.now());
    }

    /**
     * 单次状态对账：一次模型调用同时对照「最近对话」「生效旧记忆(1..M)」「当前健康档案(1..K)」，
     * 输出校验后的 {@code memory_ops} 与 {@code profile_ops} 增量变更单。
     *
     * @param now 可注入当前月份（测试固定月份，消除跨月抖动）
     * @throws IllegalStateException 模型调用失败、坏 JSON 或缺 {@code memory_ops}/{@code profile_ops} 数组
     */
    public MemoryReconcileResult reconcile(String dialogue, List<ExistingMemory> existing,
                                           ProfileSnapshot profile, YearMonth now) {
        if (dialogue == null || dialogue.isBlank()) {
            return MemoryReconcileResult.empty();
        }
        List<ExistingMemory> memories = existing == null ? List.of() : existing;
        ProfileSnapshot snapshot = profile == null ? ProfileSnapshot.empty() : profile;

        String userPrompt = PromptProperties.render(prompts.getMemoryReconcile().getUserTemplate(),
                        PromptProperties.PLACEHOLDER_DIALOGUE, dialogue)
                .replace(PromptProperties.PLACEHOLDER_MEMORIES, rememberedText(memories))
                .replace(PromptProperties.PLACEHOLDER_PROFILE, snapshot.formatForPrompt());
        List<ChatMsg> messages = List.of(
                ChatMsg.system(prompts.getMemoryReconcile().getSystem()),
                ChatMsg.user(userPrompt));

        String output;
        try {
            output = chatModel.chat(messages);
        } catch (RuntimeException e) {
            throw new IllegalStateException("状态对账模型调用失败：" + e.getMessage(), e);
        }

        JsonNode root;
        try {
            root = MemoryJsonSupport.parseObject(output);
        } catch (RuntimeException e) {
            throw new IllegalStateException("状态对账输出不可解析：" + e.getMessage(), e);
        }

        JsonNode memoryOpsNode = root.get("memory_ops");
        JsonNode profileOpsNode = root.get("profile_ops");
        if (memoryOpsNode == null || !memoryOpsNode.isArray()
                || profileOpsNode == null || !profileOpsNode.isArray()) {
            throw new IllegalStateException("状态对账输出不可解析：缺少 memory_ops 或 profile_ops 数组");
        }

        double minConfidence = sysConfigService.getDouble(
                SysConfigService.KEY_MEMORY_EXTRACT_CONFIDENCE_MIN,
                SysConfigService.DEFAULT_MEMORY_EXTRACT_CONFIDENCE_MIN);

        ParsedMemoryOps memoryOps = parseAndValidateMemoryOps(memoryOpsNode, memories, dialogue, minConfidence);
        ParsedProfileOps profileOps = parseAndValidateProfileOps(
                profileOpsNode, snapshot, dialogue, minConfidence, now);

        log.info("单次状态对账完成：memory(add={} update={} expire={})｜profile(add={} remove={})",
                memoryOps.adds().size(), memoryOps.updates().size(), memoryOps.expires().size(),
                profileOps.adds().size(), profileOps.removes().size());

        return new MemoryReconcileResult(
                memoryOps.adds(), memoryOps.updates(), memoryOps.expires(),
                profileOps.adds(), profileOps.removes());
    }

    private ParsedMemoryOps parseAndValidateMemoryOps(JsonNode memoryOpsNode, List<ExistingMemory> memories,
                                                      String dialogue, double minConfidence) {
        List<MemoryAdd> rawAdds = new ArrayList<>();
        List<MemoryUpdate> updates = new ArrayList<>();
        List<MemoryExpire> expires = new ArrayList<>();
        Set<Integer> seenTargets = new HashSet<>();

        for (JsonNode node : memoryOpsNode) {
            if (node == null || !node.isObject()) {
                continue;
            }
            String op = text(node, "op").toLowerCase(Locale.ROOT);
            String quote = text(node, "quote");
            BigDecimal confidence = decimal(node, "confidence");
            if (confidence == null || confidence.doubleValue() < minConfidence) {
                continue;
            }
            if (!MemoryExtractValidator.quoteInPatientDialogue(quote, dialogue)) {
                continue;
            }

            switch (op) {
                case "add" -> {
                    MemoryType type = parseMemoryType(text(node, "type"));
                    if (type == null) {
                        continue;
                    }
                    rawAdds.add(new MemoryAdd(type, text(node, "key"), text(node, "value"),
                            quote, confidence, date(node, "validTo")));
                }
                case "update" -> {
                    Integer target = parseTarget(node.get("target"), memories.size());
                    if (target == null) {
                        continue;
                    }
                    MemoryType targetType = memories.get(target - 1).type();
                    String declaredTypeRaw = text(node, "type");
                    if (!declaredTypeRaw.isEmpty()) {
                        MemoryType declaredType = parseMemoryType(declaredTypeRaw);
                        if (declaredType == null || !sameGroup(declaredType, targetType)) {
                            continue;
                        }
                    }
                    String key = text(node, "key");
                    String value = text(node, "value");
                    if (!MemoryExtractValidator.validCommon(key, value, quote, confidence, minConfidence)) {
                        continue;
                    }
                    if (targetType != MemoryType.PREFERENCE) {
                        if (MemoryExtractValidator.negated(quote, value)
                                || !MemoryExtractValidator.supportedByQuote(quote, value)
                                || MemoryExtractValidator.looksLikeCurrentComplaint(value, quote)
                                || MemoryExtractValidator.looksLikeProfileFact(value, quote)) {
                            continue;
                        }
                    }
                    if (seenTargets.add(target)) {
                        updates.add(new MemoryUpdate(target, key, value, quote, confidence));
                    }
                }
                case "expire" -> {
                    Integer target = parseTarget(node.get("target"), memories.size());
                    if (target == null) {
                        continue;
                    }
                    if (MemoryExtractValidator.isPureQuestion(quote)) {
                        log.debug("expire 命中纯疑问句，已拦截：target={} quote={}", target, quote);
                        continue;
                    }
                    if (seenTargets.add(target)) {
                        expires.add(new MemoryExpire(target, quote, confidence));
                    }
                }
                default -> log.debug("忽略未知 memory_ops 操作：op={}", op);
            }
        }

        List<MemoryAdd> validAdds = MemoryExtractValidator.validAdds(rawAdds, minConfidence, dialogue);
        return new ParsedMemoryOps(validAdds, updates, expires);
    }

    private ParsedProfileOps parseAndValidateProfileOps(JsonNode profileOpsNode, ProfileSnapshot snapshot,
                                                        String dialogue, double minConfidence, YearMonth now) {
        List<ProfileAdd> rawAdds = new ArrayList<>();
        List<ProfileRemove> removes = new ArrayList<>();
        Set<Integer> seenRemoveTargets = new HashSet<>();
        Set<String> seenRemoveFacts = new HashSet<>();

        for (JsonNode node : profileOpsNode) {
            if (node == null || !node.isObject()) {
                continue;
            }
            String op = text(node, "op").toLowerCase(Locale.ROOT);
            String quote = text(node, "quote");
            BigDecimal confidence = decimal(node, "confidence");
            if (confidence == null || confidence.doubleValue() < minConfidence) {
                continue;
            }
            if (!MemoryExtractValidator.quoteInPatientDialogue(quote, dialogue)) {
                continue;
            }

            switch (op) {
                case "add" -> {
                    CandidateField field = CandidateField.fromCode(text(node, "field").toLowerCase(Locale.ROOT));
                    CandidateRelation relation = CandidateRelation.fromCode(
                            text(node, "relation").toLowerCase(Locale.ROOT));
                    rawAdds.add(new ProfileAdd(
                            field,
                            text(node, "value"),
                            relation,
                            text(node, "occurredOn"),
                            sanitizeReason(text(node, "reason")),
                            quote,
                            confidence));
                }
                case "remove" -> {
                    Integer target = parseTarget(node.get("target"), snapshot.items().size());
                    if (target == null) {
                        continue;
                    }
                    if (MemoryExtractValidator.isPureQuestion(quote)) {
                        log.debug("remove 命中纯疑问句，已拦截：target={} quote={}", target, quote);
                        continue;
                    }
                    ProfileFactItem item = snapshot.items().get(target - 1);
                    String factKey = item.field().getCode() + '\u0000' + item.value();
                    if (seenRemoveTargets.add(target) && seenRemoveFacts.add(factKey)) {
                        removes.add(new ProfileRemove(
                                target,
                                item.field(),
                                item.value(),
                                sanitizeReason(text(node, "reason")),
                                quote,
                                confidence));
                    }
                }
                default -> log.debug("忽略非法或未知 profile_ops 操作：op={}", op);
            }
        }

        List<ProfileAdd> validAdds = CandidateValidator.validAdds(
                rawAdds, minConfidence, dialogue, snapshot.isEmpty(), now);
        return new ParsedProfileOps(validAdds, removes);
    }

    /**
     * 偏好满额时的合并去重（兜底整理）。
     *
     * @throws IllegalStateException 模型调用失败或输出不可解析——调用方据此**丢弃本批新偏好**
     */
    public List<MergedPreference> merge(List<PreferenceItem> existing, List<PreferenceItem> incoming) {
        List<ChatMsg> messages = List.of(
                ChatMsg.system(prompts.getMemoryMerge().getSystem()),
                ChatMsg.user(PromptProperties.render(prompts.getMemoryMerge().getUserTemplate(),
                        PromptProperties.PLACEHOLDER_EXISTING, itemText(existing))
                        .replace(PromptProperties.PLACEHOLDER_INCOMING, itemText(incoming))));
        String output;
        try {
            output = chatModel.chat(messages);
        } catch (RuntimeException e) {
            throw new IllegalStateException("合并模型调用失败：" + e.getMessage(), e);
        }
        try {
            JsonNode root = MemoryJsonSupport.parseObject(output);
            List<MergedPreference> merged = new ArrayList<>();
            for (JsonNode node : root.path("preferences")) {
                String key = text(node, "key");
                String value = text(node, "value");
                if (key.isBlank() || value.isBlank()) {
                    continue;
                }
                if (key.length() > MemoryExtractValidator.MAX_KEY_LENGTH
                        || value.length() > MemoryExtractValidator.MAX_VALUE_LENGTH) {
                    continue;
                }
                merged.add(new MergedPreference(keyFor(key, value, existing, incoming), value));
            }
            log.info("偏好合并完成：旧 {} 条 + 新 {} 条 → {} 条", size(existing), size(incoming), merged.size());
            return merged;
        } catch (RuntimeException e) {
            throw new IllegalStateException("合并输出不可解析：" + e.getMessage(), e);
        }
    }

    private MemoryType parseMemoryType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return MemoryType.fromCode(raw.trim().toLowerCase(Locale.ROOT));
    }

    private Integer parseTarget(JsonNode targetNode, int maxTarget) {
        if (maxTarget <= 0 || targetNode == null
                || !targetNode.isIntegralNumber() || !targetNode.canConvertToInt()) {
            return null;
        }
        int target = targetNode.intValue();
        return (target >= 1 && target <= maxTarget) ? target : null;
    }

    /** 偏好只能指偏好、背景只能指背景（两类背景之间可以互指） */
    private boolean sameGroup(MemoryType first, MemoryType second) {
        if (first == null || second == null) {
            return false;
        }
        return (first == MemoryType.PREFERENCE) == (second == MemoryType.PREFERENCE);
    }

    private String sanitizeReason(String raw) {
        if (raw == null) {
            return null;
        }
        String flat = raw.replaceAll("\\s+", " ").trim();
        if (flat.isEmpty()) {
            return null;
        }
        return flat.length() > MAX_COMPARE_NOTE_LENGTH
                ? flat.substring(0, MAX_COMPARE_NOTE_LENGTH) : flat;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? "" : value.asText("").trim();
    }

    /** 非数值或缺失一律当「没有置信度」（后续校验会丢弃，不补默认值） */
    private BigDecimal decimal(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull() || !value.isNumber()) {
            return null;
        }
        return value.decimalValue();
    }

    private LocalDate date(JsonNode node, String field) {
        String text = text(node, field);
        if (text.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(text);
        } catch (RuntimeException ignored) {
            try {
                return YearMonth.parse(text).atDay(1);
            } catch (RuntimeException ignoredAgain) {
                return null;
            }
        }
    }

    /** 「生效旧记忆清单」段：按 1..M 编号（模型不认 id），分 [偏好] / [背景]，无条目写「（无）」 */
    private String rememberedText(List<ExistingMemory> values) {
        if (values == null || values.isEmpty()) {
            return "（无）";
        }
        StringBuilder text = new StringBuilder();
        int index = 1;
        for (ExistingMemory value : values) {
            text.append(index++).append(". [").append(groupLabel(value.type())).append("] ")
                    .append(value.key()).append('：').append(value.value()).append('\n');
        }
        return text.toString().strip();
    }

    /** 「键：值」清单（合并提示词用） */
    private String itemText(List<PreferenceItem> items) {
        if (items == null || items.isEmpty()) {
            return "（无）";
        }
        StringBuilder text = new StringBuilder();
        for (PreferenceItem item : items) {
            text.append("- ").append(item.key()).append('：').append(item.value()).append('\n');
        }
        return text.toString().strip();
    }

    private String groupLabel(MemoryType type) {
        return type == MemoryType.PREFERENCE ? "偏好" : "背景";
    }

    private String keyFor(String key, String value, List<PreferenceItem> existing, List<PreferenceItem> incoming) {
        for (List<PreferenceItem> group : List.of(existing, incoming)) {
            if (group == null) {
                continue;
            }
            for (PreferenceItem item : group) {
                if (value.equals(item.value())) {
                    return item.key();
                }
            }
        }
        return key;
    }

    private int size(List<?> values) {
        return values == null ? 0 : values.size();
    }

    private record ParsedMemoryOps(List<MemoryAdd> adds, List<MemoryUpdate> updates, List<MemoryExpire> expires) {
    }

    private record ParsedProfileOps(List<ProfileAdd> adds, List<ProfileRemove> removes) {
    }

    /** 合并结果的一条偏好（合并是系统整理，不携带新原话） */
    public record MergedPreference(String key, String value) {
    }

    /** 一条「生效旧记忆」，喂给单次对账提示词供模型给出 {@code target} */
    public record ExistingMemory(MemoryType type, String key, String value) {
    }

    /** 合并输入的一条偏好：key 与 value 一起送，模型不必凭空编 key */
    public record PreferenceItem(String key, String value) {
    }
}
