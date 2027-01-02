package com.guide.kb.support;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 切片派生统计助手（零落库）：与参考项目 {@code document_parser.py} 同口径估算 Token 与字符数，
 * 供管理端「切块详情」与顶部统计条展示。
 */
public final class ChunkMetadataHelper {

    private static final Pattern CJK_CHAR = Pattern.compile("[\\u4e00-\\u9fff]");
    private static final Pattern EN_WORD = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{1,}");
    private static final Pattern MD_IMAGE = Pattern.compile("!\\[([^\\]]*)\\]\\([^)]+\\)");

    private ChunkMetadataHelper() {
    }

    /** 估算 Token 数：中文按字 + 英文按词 + 其余字符折算（与参考项目 document_parser.py 同口径） */
    public static int estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        String clean = stripMarkdownImageUrls(text);
        if (clean.isBlank()) {
            return 0;
        }
        int zhCount = 0;
        Matcher zhMatcher = CJK_CHAR.matcher(clean);
        while (zhMatcher.find()) {
            zhCount++;
        }
        int enCount = 0;
        Matcher enMatcher = EN_WORD.matcher(clean);
        while (enMatcher.find()) {
            enCount++;
        }
        int rem = Math.max(0, clean.length() - zhCount);
        return zhCount + enCount + Math.max(clean.isEmpty() ? 0 : 1, rem / 4);
    }

    /** 统计可读字符数 */
    public static int charCount(String text) {
        return text == null ? 0 : text.length();
    }

    private static String stripMarkdownImageUrls(String text) {
        if (text == null || !text.contains("![")) {
            return text == null ? "" : text;
        }
        return MD_IMAGE.matcher(text).replaceAll("$1");
    }
}
