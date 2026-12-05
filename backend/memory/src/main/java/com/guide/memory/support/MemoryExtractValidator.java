package com.guide.memory.support;

import com.guide.memory.dto.MemoryReconcileResult.MemoryAdd;
import com.guide.memory.enums.MemoryType;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 单次对账记忆侧与公共防线的**纯函数**校验：模型不管说什么，能不能落库由这里判定。
 *
 * <p>涵盖：
 * <ol>
 *   <li>患者原话精准溯源：提取患者角色行做去空白子串比对，助手追问不算患者陈述；</li>
 *   <li>正负物理隔离：所有 {@code add} 拦截紧邻否定词，{@code expire}/{@code remove} 拦截纯疑问句；</li>
 *   <li>置信度、长度上限（key ≤ 8、value ≤ 60）；</li>
 *   <li>背景专项防线：原话支撑/稳定标记、非本次纯主诉、非档案事实关键字；</li>
 *   <li>检索扩展文本清理（供 {@code MemoryEnricher} 复用）。</li>
 * </ol>
 */
@Slf4j
public final class MemoryExtractValidator {

    public static final int MAX_KEY_LENGTH = 8;
    public static final int MAX_VALUE_LENGTH = 60;
    public static final int MAX_RETRIEVAL_TEXT_LENGTH = 120;

    /** 否定词：出现在 value 紧邻位置时，这一条是在说「没有」，不能记成肯定事实 */
    private static final List<String> NEGATIONS = List.of(
            "没有", "不是", "不过敏", "没做过", "没吃", "未做过", "未吃", "没", "未");

    /** 稳定标记：有这些词才说明是长期事实，而不是本次主诉或模型的归纳 */
    private static final Pattern STABLE_MARKER = Pattern.compile(
            "(?:^|[^没未])有(?!点|些|时|的|人|一|两|几|多|少|无)|患有|长期|一直|平时|慢性|既往|家族");

    /** 症状词：背景值像一次主诉时，不满足稳定标记就丢 */
    private static final List<String> SYMPTOM_WORDS = List.of(
            "疼", "痛", "闷", "痒", "晕", "麻", "酸", "胀", "恶心", "呕吐", "发热", "发烧",
            "咳嗽", "咳痰", "腹泻", "便秘", "心慌", "气短", "乏力", "出血", "失眠", "反酸");

    /** 用药动词：紧挨在背景值前面时，这个值本身就是药名（应走档案候选） */
    private static final Pattern MEDICATION_VERB = Pattern.compile("(?:吃|服用|服|用|打|注射|输)\\s*$");
    private static final int MEDICATION_VERB_WINDOW = 4;

    /** 纯疑问句判定用的常见疑问结构（按长到短匹配） */
    private static final List<String> QUESTION_PATTERNS = List.of(
            "有没有做过", "有没有吃过", "是不是", "有没有", "过不过敏", "吃没吃", "做没做", "用没用", "服没服");

    /** 去除疑问词后若存在明确否定/停药词，则不视为纯疑问句 */
    private static final List<String> EXPLICIT_DENIAL_OR_STOP = List.of(
            "没有", "不是", "不过敏", "没过敏", "没做过", "没做", "停药", "停了", "不吃", "没吃", "未", "并非", "记错", "填错");

    private static final Set<String> RETRIEVAL_PLACEHOLDERS = Set.of(
            "无", "暂无", "没有", "不知道", "未知", "null", "none", "n/a", "na", "-", "—");

    private MemoryExtractValidator() {
    }

    /**
     * 校验记忆 {@code add} 列表：逐条过滤并按 {@code (type, key, value)} 去重。
     */
    public static List<MemoryAdd> validAdds(List<MemoryAdd> adds, double minConfidence, String dialogue) {
        List<MemoryAdd> result = new ArrayList<>();
        if (adds == null) {
            return result;
        }
        Set<String> seen = new HashSet<>();
        for (MemoryAdd add : adds) {
            if (add == null || add.type() == null) {
                continue;
            }
            String key = trim(add.key());
            String value = trim(add.value());
            String quote = trim(add.quote());
            if (!validCommon(key, value, quote, add.confidence(), minConfidence)) {
                continue;
            }
            if (!quoteInPatientDialogue(quote, dialogue)) {
                log.debug("记忆原话未命中本轮患者发言，已丢弃：quote={}｜value={}", quote, value);
                continue;
            }
            if (negated(quote, value)) {
                continue;
            }
            if (add.type() != MemoryType.PREFERENCE) {
                if (!supportedByQuote(quote, value)
                        || looksLikeCurrentComplaint(value, quote)) {
                    continue;
                }
                if (looksLikeProfileFact(value, quote)) {
                    log.warn("背景抽取命中了档案事实关键词，已丢弃（应走档案候选）：value={}｜quote={}",
                            value, quote);
                    continue;
                }
            }
            if (seen.add(key(add.type().getCode(), key, value))) {
                result.add(new MemoryAdd(add.type(), key, value, quote, add.confidence(), add.validTo()));
            }
        }
        return result;
    }

    public static boolean validCommon(String key, String value, String quote,
                                      BigDecimal confidence, double minConfidence) {
        if (key == null || key.isBlank() || value == null || value.isBlank()) {
            return false;
        }
        if (quote == null || quote.isBlank()) {
            return false;
        }
        if (key.length() > MAX_KEY_LENGTH || value.length() > MAX_VALUE_LENGTH) {
            return false;
        }
        return confidence != null && confidence.doubleValue() >= minConfidence;
    }

    /**
     * 否定判定：只看 value 在原话里的**紧邻位置**（前后各 6 个字）。
     */
    public static boolean negated(String quote, String value) {
        if (quote == null || value == null || value.isBlank()) {
            return false;
        }
        int index = quote.indexOf(value);
        if (index < 0) {
            return false;
        }
        String before = quote.substring(Math.max(0, index - 6), index);
        int afterEnd = Math.min(quote.length(), index + value.length() + 6);
        String after = quote.substring(index + value.length(), afterEnd);
        for (String negation : NEGATIONS) {
            if (before.contains(negation) || after.contains(negation)) {
                return true;
            }
        }
        return false;
    }

    /** 禁止推断（只用于背景）：原话含 value，或含稳定标记，才算「患者说过」 */
    public static boolean supportedByQuote(String quote, String value) {
        return quote.contains(value) || STABLE_MARKER.matcher(quote).find();
    }

    /**
     * 从对话文本中提取**仅患者本人发言**：
     * 若含角色前缀（{@code 患者：}/{@code 助手：}），只保留患者行并剥去前缀；
     * 若无任何角色前缀，则视为纯患者文本直接返回。
     */
    public static String extractPatientDialogue(String dialogue) {
        if (dialogue == null || dialogue.isBlank()) {
            return "";
        }
        String[] lines = dialogue.split("\\r?\\n");
        boolean hasRolePrefix = false;
        for (String raw : lines) {
            String line = raw.stripLeading();
            if (isPatientLine(line) || isAssistantLine(line)) {
                hasRolePrefix = true;
                break;
            }
        }
        if (!hasRolePrefix) {
            return dialogue;
        }
        StringBuilder patient = new StringBuilder();
        boolean inPatient = false;
        for (String raw : lines) {
            String line = raw.stripLeading();
            if (isPatientLine(line)) {
                inPatient = true;
                patient.append(line.substring(3)).append('\n');
            } else if (isAssistantLine(line)) {
                inPatient = false;
            } else if (inPatient) {
                patient.append(raw).append('\n');
            }
        }
        return patient.toString().strip();
    }

    /**
     * 原话溯源校验：去除空白后，{@code quote} 必须真实出现在本轮**患者本人发言**中。
     * 助手的追问或解释不算患者陈述。
     */
    public static boolean quoteInPatientDialogue(String quote, String dialogue) {
        String said = compact(quote);
        if (said.isEmpty()) {
            return false;
        }
        String patientOnly = compact(extractPatientDialogue(dialogue));
        return !patientOnly.isEmpty() && patientOnly.contains(said);
    }

    /**
     * 纯疑问句拦截（用于 {@code expire} / {@code remove}）：
     * 结尾为问号，或含「是不是 / 有没有 / 过不过敏 / 吃没吃 / 做没做」及句尾「吗」且未给出明确否定/停药陈述时返回 true。
     */
    public static boolean isPureQuestion(String quote) {
        if (quote == null || quote.isBlank()) {
            return false;
        }
        String compacted = stripTrailingQuotes(quote.replaceAll("\\s+", ""));
        if (compacted.isEmpty()) {
            return false;
        }
        if (compacted.endsWith("?") || compacted.endsWith("？")) {
            return true;
        }
        boolean hasQuestionCue = false;
        String masked = compacted;
        for (String pattern : QUESTION_PATTERNS) {
            if (masked.contains(pattern)) {
                hasQuestionCue = true;
                masked = masked.replace(pattern, " ");
            }
        }
        String withoutEndPunct = stripTrailingSentencePunct(masked);
        if (withoutEndPunct.endsWith("吗")) {
            hasQuestionCue = true;
            masked = withoutEndPunct.substring(0, withoutEndPunct.length() - 1);
        }
        if (!hasQuestionCue) {
            return false;
        }
        for (String denial : EXPLICIT_DENIAL_OR_STOP) {
            if (masked.contains(denial)) {
                return false;
            }
        }
        return true;
    }

    /** 背景值像档案事实（过敏 / 手术 / 药名）⇒ 它应走档案候选，不能以背景身份注入 */
    public static boolean looksLikeProfileFact(String value, String quote) {
        String fact = value == null ? "" : value;
        String said = quote == null ? "" : quote;
        if (fact.contains("过敏") || fact.contains("切除术") || fact.contains("手术")
                || said.contains("过敏") || said.contains("切除术") || said.contains("手术")) {
            return true;
        }
        for (String marker : List.of("服用", "服药", "吃药", "用药")) {
            if (fact.contains(marker)) {
                return true;
            }
        }
        if (!fact.isEmpty() && said.contains(fact)) {
            int at = said.indexOf(fact);
            int from = Math.max(0, at - MEDICATION_VERB_WINDOW);
            if (MEDICATION_VERB.matcher(said.substring(from, at)).find()) {
                return true;
            }
        }
        return false;
    }

    /** 背景值像症状、且原话没有稳定标记 ⇒ 它是本次主诉，不是长期背景 */
    public static boolean looksLikeCurrentComplaint(String value, String quote) {
        if (STABLE_MARKER.matcher(quote).find()) {
            return false;
        }
        for (String symptom : SYMPTOM_WORDS) {
            if (value.contains(symptom)) {
                return true;
            }
        }
        return false;
    }

    /** 检索扩展文本的清理：空 / 占位词 / 过短 / 超长 ⇒ null（回退 value） */
    public static String cleanRetrievalText(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            return null;
        }
        if (RETRIEVAL_PLACEHOLDERS.contains(text.toLowerCase(Locale.ROOT))) {
            log.warn("检索扩展文本是占位词（{}），按没有扩写处理", text);
            return null;
        }
        if (text.length() < 2) {
            log.warn("检索扩展文本过短（{}），按没有扩写处理", text);
            return null;
        }
        if (text.length() > MAX_RETRIEVAL_TEXT_LENGTH) {
            log.warn("检索扩展文本超长（{} > {}），按没有扩写处理：{}",
                    text.length(), MAX_RETRIEVAL_TEXT_LENGTH, abbreviate(text));
            return null;
        }
        return text;
    }

    private static boolean isPatientLine(String line) {
        return line.startsWith("患者：") || line.startsWith("患者:");
    }

    private static boolean isAssistantLine(String line) {
        return line.startsWith("助手：") || line.startsWith("助手:");
    }

    private static String stripTrailingQuotes(String s) {
        int end = s.length();
        while (end > 0) {
            char c = s.charAt(end - 1);
            if (c == '"' || c == '\'' || c == '”' || c == '’' || c == '」' || c == '』') {
                end--;
            } else {
                break;
            }
        }
        return s.substring(0, end);
    }

    private static String stripTrailingSentencePunct(String s) {
        int end = s.length();
        while (end > 0) {
            char c = s.charAt(end - 1);
            if (c == '。' || c == '！' || c == '!' || c == '.' || c == '，' || c == ',') {
                end--;
            } else {
                break;
            }
        }
        return s.substring(0, end);
    }

    private static String compact(String text) {
        return text == null ? "" : text.replaceAll("\\s+", "");
    }

    private static String abbreviate(String text) {
        return text.length() > 40 ? text.substring(0, 40) + "…" : text;
    }

    private static String trim(String text) {
        return text == null ? null : text.trim();
    }

    private static String key(String type, String key, String value) {
        return type + '\u0000' + key + '\u0000' + value;
    }
}
