package com.guide.memory.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.guide.auth.service.SysConfigService;
import com.guide.common.config.PromptProperties;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.memory.dto.MemoryExtractionResult;
import com.guide.memory.dto.MemoryExtractionResult.BackgroundDraft;
import com.guide.memory.dto.MemoryExtractionResult.PreferenceDraft;
import com.guide.memory.dto.MemoryExtractionResult.ProfileCandidateDraft;
import com.guide.memory.enums.MemoryDedupAction;
import com.guide.memory.enums.MemoryType;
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
import java.util.Set;

/**
 * 长期记忆抽取（P1）的模型调用与容错解析，以及判重（P2）的独立调用（参照链路 B 的 {@code TermExtractor}）。
 *
 * <p><b>两次调用各做一件事</b>（工单 02）：P1 只从对话里抽偏好 / 稳定背景 / 档案候选，
 * 不看旧记忆、不输出 {@code action} / {@code target}；P2 只把待判条目映射到生效旧记忆上，
 * 只回结论、不回写内容。
 *
 * <p><b>失败语义分两类</b>：
 * <ul>
 *   <li>P1 失败（模型调用失败 / 坏 JSON / 不可解析）→ 抛 {@link IllegalStateException}，
 *       编排层捕获后**整轮零写入**；合法空 JSON 仍是空结果。不要把故障伪装成「本轮没抽到」。</li>
 *   <li>P2 失败同样抛异常（见 {@link #dedup}）；单条结论非法只在解析层丢弃该条。</li>
 * </ul>
 *
 * <p><b>解析与校验分开</b>：这里只负责「把模型吐出来的东西读成结构化草稿」，
 * 「哪些草稿有资格落库」全部交给 {@link MemoryExtractValidator}（纯函数、可零 mock 测）。
 * 这样提示词不守协议时，代码仍然只有一套判定规则。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryExtractor {

    private final ChatModel chatModel;
    private final PromptProperties prompts;
    private final SysConfigService sysConfigService;

    /**
     * P1：从一段对话里抽取偏好、稳定背景与档案候选（**不含判重字段**）。
     *
     * <p>提示词只收到 {@code {dialogue}}，旧记忆不再进入 P1——判重是独立的 P2 调用。
     *
     * @param dialogue 已拼好的对话文本（患者 / 助手逐行）
     * @return 校验后的结果；合法空 JSON 返回 {@link MemoryExtractionResult#empty()}
     * @throws IllegalStateException 模型调用失败或输出不可解析（编排层据此整轮零写入）
     */
    public MemoryExtractionResult extract(String dialogue) {
        if (dialogue == null || dialogue.isBlank()) {
            return MemoryExtractionResult.empty();
        }
        String output;
        try {
            output = chatModel.chat(messages(dialogue));
        } catch (RuntimeException e) {
            throw new IllegalStateException("记忆抽取模型调用失败：" + e.getMessage(), e);
        }

        JsonNode root;
        try {
            root = MemoryJsonSupport.parseObject(output);
        } catch (RuntimeException e) {
            throw new IllegalStateException("记忆抽取输出不可解析：" + e.getMessage(), e);
        }
        List<PreferenceDraft> preferences = parsePreferences(root);
        List<BackgroundDraft> backgrounds = parseBackgrounds(root);
        List<ProfileCandidateDraft> candidates = parseCandidates(root);
        double minConfidence = sysConfigService.getDouble(
                SysConfigService.KEY_MEMORY_EXTRACT_CONFIDENCE_MIN,
                SysConfigService.DEFAULT_MEMORY_EXTRACT_CONFIDENCE_MIN);
        List<PreferenceDraft> validPreferences =
                MemoryExtractValidator.validPreferences(preferences, minConfidence, dialogue);
        List<BackgroundDraft> validBackgrounds =
                MemoryExtractValidator.validBackgrounds(backgrounds, minConfidence);
        List<ProfileCandidateDraft> validCandidates =
                CandidateValidator.validCandidates(candidates, minConfidence);
        log.info("记忆抽取完成：模型给出偏好 {} 条 / 背景 {} 条 / 档案候选 {} 条，"
                        + "校验后保留 {} 条 / {} 条 / {} 条",
                preferences.size(), backgrounds.size(), candidates.size(),
                validPreferences.size(), validBackgrounds.size(), validCandidates.size());
        return new MemoryExtractionResult(validPreferences, validBackgrounds, validCandidates);
    }

    /**
     * 偏好满额时的合并去重。
     *
     * <p><b>入参是「键：值」而不是只有值</b>：合并结果要带 key，若只喂值，模型只能凭空编一个键，
     * 编出来的键与患者原来那条对不上，「我记住的」里就会出现一条没人说过的偏好。
     *
     * <p><b>key 仍以输入为准</b>：模型给的 key 若能对上某个输入值的 key，用输入的那个
     * （见 {@link #keyFor}）——这一步只是不让模型的自由发挥落地，不改变合并结果本身。
     *
     * @param existing 已有的偏好（键 + 值）
     * @param incoming 本批新抽到的偏好（键 + 值）
     * @return 合并后的偏好（key/value）
     * @throws IllegalStateException 模型调用失败或输出不可解析——调用方据此**丢弃本批新偏好**，
     *                               而不是写一半或删旧偏好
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

    /**
     * 独立判重调用：把「刚抽到、已通过校验的条目」映射到「生效中的旧记忆」上。
     *
     * <p><b>两份清单分开编号</b>：{@code item} 指向待判条目（1..N），{@code target} 指向旧记忆（1..M）。
     * 模型只回结论、不回写内容——value 的唯一来源是抽取那一步，这里多读一个字段就多一处不一致。
     *
     * <p><b>白名单解析</b>：只认 {@code item} / {@code action} / {@code target}；{@code value}、
     * 未知字段、{@code decisions} 之外的数组一律忽略。单条结论不可用时**该条不返回**：
     * 缺 item、item 越界/重复、action 非法、update 缺合法 target（非整数/越界）、target 跨组。
     * 绝不静默补默认值，尤其**绝不默认成 new**（那等于把可能记错的内容写进患者记忆）。
     *
     * <p><b>整次失败抛异常</b>（与 {@link #merge} 同语义）：模型调用失败或 JSON 不可解析时，
     * 调用方应丢弃本批偏好与背景，而不是按 new 落库。
     *
     * @param items    待判条目（按列表顺序编号，从 1 起；type 用于同组校验）
     * @param existing 生效中的旧记忆（按列表顺序编号，从 1 起）
     * @return 可用的判重结论（按模型输出顺序）；不可用条目直接不出现在结果里
     * @throws IllegalStateException 模型调用失败或整体输出不可解析
     */
    public List<DedupDecision> dedup(List<DedupItem> items, List<ExistingMemory> existing) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<ExistingMemory> memories = existing == null ? List.of() : existing;
        List<ChatMsg> messages = List.of(
                ChatMsg.system(prompts.getMemoryDedup().getSystem()),
                ChatMsg.user(PromptProperties.render(prompts.getMemoryDedup().getUserTemplate(),
                        PromptProperties.PLACEHOLDER_DEDUP_ITEMS, numberedItemsText(items))
                        .replace(PromptProperties.PLACEHOLDER_DEDUP_MEMORIES, rememberedText(memories))));
        String output;
        try {
            output = chatModel.chat(messages);
        } catch (RuntimeException e) {
            throw new IllegalStateException("判重模型调用失败：" + e.getMessage(), e);
        }
        JsonNode root;
        try {
            root = MemoryJsonSupport.parseObject(output);
        } catch (RuntimeException e) {
            throw new IllegalStateException("判重输出不可解析：" + e.getMessage(), e);
        }
        JsonNode decisionsNode = root.get("decisions");
        if (decisionsNode == null || !decisionsNode.isArray()) {
            throw new IllegalStateException("判重输出不可解析：缺少 decisions 数组");
        }

        List<DedupDecision> decisions = new ArrayList<>();
        Set<Integer> seenItems = new HashSet<>();
        for (JsonNode node : decisionsNode) {
            DedupDecision decision = parseDecision(node, items, memories);
            // 同一批里 item 重复：只认第一条（模型对同一条给了两个结论时无法判断哪个作数）
            if (decision == null) {
                log.warn("单条判重结论不可用（缺 item / action 非法 / update 缺合法 target / 越界或跨组），已跳过：{}",
                        abbreviate(node == null ? "" : node.toString(), 200));
                continue;
            }
            if (!seenItems.add(decision.item())) {
                log.warn("单条判重结论的 item 重复，已跳过后一条：item={}", decision.item());
                continue;
            }
            decisions.add(decision);
        }
        log.info("记忆判重完成：待判 {} 条 / 旧记忆 {} 条 → 可用结论 {} 条",
                items.size(), memories.size(), decisions.size());
        return decisions;
    }

    /**
     * 单条结论的白名单解析：只读 {@code item} / {@code action} / {@code target}。
     *
     * <p>返回 {@code null} = 该条不可用（不补默认值、不降级成 new）。
     */
    private DedupDecision parseDecision(JsonNode node, List<DedupItem> items, List<ExistingMemory> memories) {
        JsonNode itemNode = node == null ? null : node.get("item");
        // 只认整数：2.5 / 越界 int 都可能被当成一个看似合法的序号
        if (itemNode == null || !itemNode.isIntegralNumber() || !itemNode.canConvertToInt()) {
            return null;
        }
        int item = itemNode.intValue();
        if (item < 1 || item > items.size()) {
            return null;
        }
        MemoryDedupAction action = MemoryDedupAction.fromCode(text(node, "action")).orElse(null);
        if (action == null) {
            return null;
        }
        if (action != MemoryDedupAction.UPDATE) {
            // new / skip 不需要 target；即使模型多写了，也不把它带出解析层
            return new DedupDecision(item, action, null);
        }
        JsonNode targetNode = node.get("target");
        if (targetNode == null || !targetNode.isIntegralNumber() || !targetNode.canConvertToInt()) {
            return null;
        }
        int target = targetNode.intValue();
        if (target < 1 || target > memories.size()) {
            return null;
        }
        if (!sameGroup(items.get(item - 1).type(), memories.get(target - 1).type())) {
            return null;
        }
        return new DedupDecision(item, action, target);
    }

    /** 偏好只能指偏好、背景只能指背景（两类背景之间可以互指） */
    private boolean sameGroup(MemoryType itemType, MemoryType existingType) {
        if (itemType == null || existingType == null) {
            return false;
        }
        return (itemType == MemoryType.PREFERENCE) == (existingType == MemoryType.PREFERENCE);
    }

    /** 「待判条目」段：1..N 编号，分 [偏好] / [背景]，无条目写「（无）」 */
    private String numberedItemsText(List<DedupItem> items) {
        if (items == null || items.isEmpty()) {
            return "（无）";
        }
        StringBuilder text = new StringBuilder();
        int index = 1;
        for (DedupItem item : items) {
            text.append(index++).append(". [").append(groupLabel(item.type())).append("] ")
                    .append(item.key()).append('：').append(item.value()).append('\n');
        }
        return text.toString().strip();
    }

    /** P1 的提示词只渲染 {@code {dialogue}}：旧记忆不再进入抽取。 */
    private List<ChatMsg> messages(String dialogue) {
        return List.of(
                ChatMsg.system(prompts.getMemoryExtract().getSystem()),
                ChatMsg.user(PromptProperties.render(prompts.getMemoryExtract().getUserTemplate(),
                        PromptProperties.PLACEHOLDER_DIALOGUE, dialogue)));
    }

    private List<PreferenceDraft> parsePreferences(JsonNode root) {
        List<PreferenceDraft> drafts = new ArrayList<>();
        for (JsonNode node : root.path("preferences")) {
            drafts.add(new PreferenceDraft(text(node, "key"), text(node, "value"),
                    text(node, "quote"), decimal(node, "confidence")));
        }
        return drafts;
    }

    private List<BackgroundDraft> parseBackgrounds(JsonNode root) {
        List<BackgroundDraft> drafts = new ArrayList<>();
        for (JsonNode node : root.path("background")) {
            drafts.add(new BackgroundDraft(text(node, "key"), text(node, "value"),
                    text(node, "type"), text(node, "quote"), decimal(node, "confidence"),
                    date(node, "validTo")));
        }
        return drafts;
    }

    /**
     * 档案候选：{@code profile_candidates} 缺失 / 不是数组时按空处理（老提示词、模型漏字段都不崩）。
     * 字段白名单、月份、否定句等判定统一交给 {@link CandidateValidator}。
     */
    private List<ProfileCandidateDraft> parseCandidates(JsonNode root) {
        List<ProfileCandidateDraft> drafts = new ArrayList<>();
        for (JsonNode node : root.path("profile_candidates")) {
            drafts.add(new ProfileCandidateDraft(text(node, "field"), text(node, "value"),
                    text(node, "occurredOn"), text(node, "quote"), decimal(node, "confidence")));
        }
        return drafts;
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

    /** 「已记住的记忆」段：按序号编号（模型不认 id），分 [偏好] / [背景]，无条目写「（无）」 */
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

    /** 「键：值」清单（合并提示词用）：只给值，模型就得自己编一个键 */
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

    /**
     * 合并结果的 key 以输入为准：模型给的 key 若对得上某个输入值，用那个输入的 key；
     * 对不上（模型编了一个新键）时退回模型给的 key——不因为一处对不上就丢掉整条合并结果。
     */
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

    private String abbreviate(String text, int max) {
        if (text == null) {
            return "";
        }
        String flat = text.replaceAll("\\s+", " ");
        return flat.length() > max ? flat.substring(0, max) + "…" : flat;
    }

    /** 合并结果的一条偏好（合并是系统整理，不携带新原话） */
    public record MergedPreference(String key, String value) {
    }

    /**
     * 一条「已记住的记忆」，喂给**判重（P2）**提示词供模型给 {@code target}。
     *
     * <p>**只传生效中的行**：过期/被删的旧说法不该参与判重，否则系统会拿患者已经放弃的说法去比。
     * 偏好与背景放在同一个清单里按序号编号（模型不认 id，只认序号），靠 {@code [偏好]} / {@code [背景]}
     * 标注分组——两类不会互相合并（「怎么回答我」与「我是谁」是两回事）。
     */
    public record ExistingMemory(MemoryType type, String key, String value) {
    }

    /**
     * 待判重的一条条目：类型参与**同组校验**（偏好只能指偏好、背景只能指背景），
     * key / value 只用于拼进提示词让模型认出说的是哪件事；序号由列表顺序决定（从 1 起）。
     */
    public record DedupItem(MemoryType type, String key, String value) {
    }

    /** 一条可用的判重结论：哪条待判条目、什么动作、指向旧清单第几条（非 update 时为 null） */
    public record DedupDecision(int item, MemoryDedupAction action, Integer target) {
    }

    /** 合并输入的一条偏好：key 与 value 一起送，模型不必凭空编 key */
    public record PreferenceItem(String key, String value) {
    }
}
