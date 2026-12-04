package com.guide.chat.support;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 敏感词文本归一与变形词匹配（纯函数、无依赖）。
 *
 * <p>解决纯 {@code String.contains} 的三类绕过：
 * <ol>
 *   <li>大小写绕过（如 {@code FUCK} / {@code Fuck}）→ 转小写；</li>
 *   <li>全角与兼容字符绕过（如 {@code ｆｕｃｋ}）→ NFKC 归一；</li>
 *   <li>零宽不可见字符（如 {@code \u200B}）与中文词内插空格/符号绕过（如 {@code 骂.人} / {@code 骂 人}）
 *       → 去不可见格式字符；对含中文且长度 ≥ 2 的词额外比对去空白与标点后的紧凑串。</li>
 * </ol>
 *
 * <p><b>防误杀边界</b>：去空白/标点的紧凑串匹配只对「含中文且至少 2 字」的词启用，
 * 避免纯英文短词跨空格拼接误伤正常词句，也避免单字词跨标点误触发。
 */
public final class SensitiveTextNormalizer {

    /** 不可见格式字符（零宽空格、软连字符、BOM、方向控制符等） */
    private static final Pattern INVISIBLE_CHARS = Pattern.compile("\\p{Cf}+");

    /** 空白、标点与符号：用于中文多字敏感词的紧凑串比对 */
    private static final Pattern SEPARATORS = Pattern.compile("[\\s\\p{P}\\p{S}]+");

    private SensitiveTextNormalizer() {
    }

    /** 预计算患者输入的两种视图（归一串 + 去分隔符紧凑串），整轮词库扫描只做一次 */
    public static Prepared prepare(String content) {
        String normalized = normalize(content);
        String compact = compact(normalized);
        return new Prepared(normalized, compact);
    }

    /** NFKC（全角转半角）→ 去零宽不可见字符 → 转小写 */
    public static String normalize(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC);
        return INVISIBLE_CHARS.matcher(nfkc).replaceAll("").toLowerCase(Locale.ROOT);
    }

    /** 从已归一文本中去掉空白、标点与符号 */
    public static String compact(String normalized) {
        if (normalized == null || normalized.isEmpty()) {
            return "";
        }
        return SEPARATORS.matcher(normalized).replaceAll("");
    }

    /** 判断某条敏感词是否命中已预处理的患者输入 */
    public static boolean matches(Prepared input, String rawWord) {
        if (input == null || rawWord == null || rawWord.isBlank()) {
            return false;
        }
        String normalizedWord = normalize(rawWord);
        if (normalizedWord.isEmpty()) {
            return false;
        }
        if (input.normalized().contains(normalizedWord)) {
            return true;
        }
        String compactWord = compact(normalizedWord);
        if (compactWord.length() >= 2 && containsCjk(compactWord)) {
            return input.compact().contains(compactWord);
        }
        return false;
    }

    private static boolean containsCjk(String text) {
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if ((cp >= 0x4E00 && cp <= 0x9FFF) || (cp >= 0x3400 && cp <= 0x4DBF)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    public record Prepared(String normalized, String compact) {
    }
}
