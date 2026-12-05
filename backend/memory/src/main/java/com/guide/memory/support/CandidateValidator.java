package com.guide.memory.support;

import com.guide.memory.dto.MemoryReconcileResult.ProfileAdd;
import com.guide.memory.enums.CandidateField;
import com.guide.memory.enums.CandidateRelation;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 档案候选 {@code add} 的**纯函数**校验：模型说什么是模型的事，能不能进「待确认」由这里判定。
 *
 * <ol>
 *   <li>field 必须在白名单（allergy / medication / surgery）；</li>
 *   <li>quote 非空且真实出现在本轮患者发言中；</li>
 *   <li>confidence ≥ 配置阈值（不补默认值）；</li>
 *   <li>value 非空且 ≤ 60 字；</li>
 *   <li>occurredOn 空 = 未填；否则必须是 {@code YYYY-MM} 且不是未来月份；</li>
 *   <li>否定句丢弃（「我没有青霉素过敏」不是过敏）；</li>
 *   <li>档案为空时强制设为 {@link CandidateRelation#NEW}；档案非空且缺失/非法 relation 直接跳过，绝不降级成 new；</li>
 *   <li>同一次输出里按 {@code (field, value)} 去重。</li>
 * </ol>
 */
public final class CandidateValidator {

    /** 与 user_memory 的值列宽、患者端输入框上限保持一致 */
    public static final int MAX_VALUE_LENGTH = 60;

    /** 哨兵：区分「未填（null）」与「格式非法 / 未来（丢弃）」 */
    public static final String INVALID_MONTH = "\u0000invalid";

    private static final Pattern MONTH_PATTERN = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])$");

    private static final DateTimeFormatter MONTH_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM").withResolverStyle(ResolverStyle.STRICT);

    private CandidateValidator() {
    }

    /** 生产入口：按系统当前月份判未来。 */
    public static List<ProfileAdd> validAdds(List<ProfileAdd> adds, double minConfidence,
                                             String dialogue, boolean profileEmpty) {
        return validAdds(adds, minConfidence, dialogue, profileEmpty, YearMonth.now());
    }

    /**
     * 可注入当前月份的校验入口（测试用固定月份，避免跨月边界让「未来月份」断言漂移）。
     */
    public static List<ProfileAdd> validAdds(List<ProfileAdd> adds, double minConfidence,
                                             String dialogue, boolean profileEmpty, YearMonth now) {
        List<ProfileAdd> result = new ArrayList<>();
        if (adds == null) {
            return result;
        }
        Set<String> seen = new HashSet<>();
        for (ProfileAdd add : adds) {
            if (add == null || add.field() == null) {
                continue;
            }
            CandidateField field = add.field();
            String value = trim(add.value());
            String quote = trim(add.quote());
            if (value == null || value.isEmpty() || value.length() > MAX_VALUE_LENGTH) {
                continue;
            }
            if (quote == null || quote.isEmpty()) {
                continue;
            }
            BigDecimal confidence = add.confidence();
            if (confidence == null || confidence.doubleValue() < minConfidence) {
                continue;
            }
            if (!MemoryExtractValidator.quoteInPatientDialogue(quote, dialogue)) {
                continue;
            }
            String occurredOn = normalizeMonthOrInvalid(add.occurredOn(), now);
            if (INVALID_MONTH.equals(occurredOn)) {
                continue;
            }
            if (MemoryExtractValidator.negated(quote, value)) {
                continue;
            }
            CandidateRelation relation = profileEmpty ? CandidateRelation.NEW : add.relation();
            if (relation == null) {
                continue;
            }
            if (seen.add(field.getCode() + '\u0000' + value)) {
                result.add(new ProfileAdd(field, value, relation, occurredOn,
                        trim(add.reason()), quote, confidence));
            }
        }
        return result;
    }

    /** 归一化发生月份：空 = null；合法 YYYY-MM 且非未来月份返回标准串；否则返回 {@link #INVALID_MONTH} */
    public static String normalizeMonthOrInvalid(String raw, YearMonth now) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (!MONTH_PATTERN.matcher(value).matches()) {
            return INVALID_MONTH;
        }
        YearMonth month = YearMonth.parse(value, MONTH_FORMAT);
        if (month.isAfter(now)) {
            return INVALID_MONTH;
        }
        return month.format(MONTH_FORMAT);
    }

    private static String trim(String text) {
        return text == null ? null : text.trim();
    }
}
