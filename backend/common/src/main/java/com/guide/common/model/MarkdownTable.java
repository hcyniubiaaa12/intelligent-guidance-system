package com.guide.common.model;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 纯 JDK Markdown 表格解析与表头指纹工具（供 {@code llm} 跨页合并与 {@code kb} 超长表拆分共用）。
 *
 * <p>零外部依赖，规则与前端 {@code markdownTable.js} 对齐：
 * <ul>
 *   <li>转义竖线 {@code \|} 先掩码再按 {@code |} 切列，还原时保留字面 {@code |}；</li>
 *   <li>规范表头为「表头行 + 分隔行 + 数据行」；</li>
 *   <li>跨页断表残段「孤行 + 尾分隔行且无正文续行」（如 #8）按 {@code headless=true} 处理，
 *       首行归入数据行、不计算 {@code headerHash}。</li>
 * </ul>
 */
public record MarkdownTable(
        List<String> headerCols,
        String headerLine,
        String separatorLine,
        List<List<String>> dataRows,
        List<String> rawDataLines,
        int colCount,
        boolean headless,
        String headerHash
) {

    private static final String ESCAPED_PIPE = "\u0000";
    private static final String HASH_SEPARATOR = "\u001F";
    private static final Pattern SEP_CELL = Pattern.compile("^:?-{1,}:?$");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern ESCAPED_PIPE_REGEX = Pattern.compile("\\\\\\|");

    public static final MarkdownTable EMPTY =
            new MarkdownTable(null, null, null, List.of(), List.of(), 0, true, null);

    public boolean hasHeader() {
        return !headless && headerCols != null && !headerCols.isEmpty() && separatorLine != null;
    }

    /** 解析单个表格块的 Markdown 文本；非表格或空文本返回 {@link #EMPTY} */
    public static MarkdownTable parse(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return EMPTY;
        }
        List<String> nonEmptyLines = new ArrayList<>();
        for (String line : markdown.split("\\r?\\n")) {
            String trimmed = line.strip();
            if (!trimmed.isEmpty()) {
                nonEmptyLines.add(trimmed);
            }
        }
        if (nonEmptyLines.isEmpty()) {
            return EMPTY;
        }

        // 标准形态：首行 + 分隔行
        if (nonEmptyLines.size() >= 2) {
            List<String> firstCells = splitCells(nonEmptyLines.get(0), false);
            List<String> secondCells = splitCells(nonEmptyLines.get(1), false);
            if (firstCells != null && secondCells != null
                    && secondCells.size() == firstCells.size()
                    && isSeparatorRow(secondCells)) {
                List<List<String>> bodyRows = new ArrayList<>();
                List<String> rawLines = new ArrayList<>();
                int maxCols = firstCells.size();
                for (int i = 2; i < nonEmptyLines.size(); i++) {
                    String line = nonEmptyLines.get(i);
                    List<String> cells = splitCells(line, true);
                    if (cells == null || isSeparatorRow(cells)) {
                        continue;
                    }
                    bodyRows.add(cells);
                    rawLines.add(line);
                    if (cells.size() > maxCols) {
                        maxCols = cells.size();
                    }
                }
                // #8 跨页残段：仅「数据行 + 尾分隔行」，无后续数据行 → 视为无表头数据行
                if (bodyRows.isEmpty()) {
                    return new MarkdownTable(
                            null, null, null,
                            List.of(firstCells),
                            List.of(nonEmptyLines.get(0)),
                            firstCells.size(),
                            true,
                            null
                    );
                }
                return new MarkdownTable(
                        List.copyOf(firstCells),
                        nonEmptyLines.get(0),
                        nonEmptyLines.get(1),
                        List.copyOf(bodyRows),
                        List.copyOf(rawLines),
                        maxCols,
                        false,
                        computeHeaderHash(firstCells)
                );
            }
        }

        // 无分隔线的多行管道表片段
        List<List<String>> headlessRows = new ArrayList<>();
        List<String> rawLines = new ArrayList<>();
        int maxCols = 0;
        for (String line : nonEmptyLines) {
            List<String> cells = splitCells(line, true);
            if (cells == null || isSeparatorRow(cells)) {
                continue;
            }
            headlessRows.add(cells);
            rawLines.add(line);
            if (cells.size() > maxCols) {
                maxCols = cells.size();
            }
        }
        if (headlessRows.isEmpty() || maxCols < 2) {
            return EMPTY;
        }
        return new MarkdownTable(
                null, null, null,
                List.copyOf(headlessRows),
                List.copyOf(rawLines),
                maxCols,
                true,
                null
        );
    }

    /** 切分一行 Markdown 表格单元格；非表格行返回 null */
    public static List<String> splitCells(String line, boolean allowSingleCol) {
        if (line == null) {
            return null;
        }
        String trimmed = line.strip();
        if (trimmed.isEmpty() || !trimmed.contains("|")) {
            return null;
        }
        String masked = ESCAPED_PIPE_REGEX.matcher(trimmed).replaceAll(ESCAPED_PIPE);
        if (!masked.contains("|")) {
            return null;
        }
        int pipes = 0;
        for (int i = 0; i < masked.length(); i++) {
            if (masked.charAt(i) == '|') {
                pipes++;
            }
        }
        if (!masked.startsWith("|") && pipes < 2) {
            return null;
        }
        String raw = masked;
        if (raw.startsWith("|")) {
            raw = raw.substring(1);
        }
        if (raw.endsWith("|")) {
            raw = raw.substring(0, raw.length() - 1);
        }
        String[] parts = raw.split("\\|", -1);
        int minCols = allowSingleCol && masked.startsWith("|") ? 1 : 2;
        if (parts.length < minCols) {
            return null;
        }
        List<String> cells = new ArrayList<>(parts.length);
        for (String part : parts) {
            cells.add(part.replace(ESCAPED_PIPE, "|").strip());
        }
        return cells;
    }

    /** 是否为 Markdown 表格分隔行（例如 {@code | --- | :---: |}） */
    public static boolean isSeparatorRow(List<String> cells) {
        if (cells == null || cells.isEmpty()) {
            return false;
        }
        for (String cell : cells) {
            if (!SEP_CELL.matcher(cell).matches()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 计算表头 SHA-256 指纹：逐列 NFKC 全角转半角 + 压缩空白 + 小写，保留括号/单位/数字，
     * 使用不可见单元分隔符 {@code \u001F} 拼接，避免 {@code ["a|b","c"]} 与 {@code ["a","b|c"]} 碰撞。
     */
    public static String computeHeaderHash(List<String> headerCols) {
        if (headerCols == null || headerCols.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < headerCols.size(); i++) {
            if (i > 0) {
                sb.append(HASH_SEPARATOR);
            }
            sb.append(normalizeHeaderCell(headerCols.get(i)));
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 缺少 SHA-256 实现", e);
        }
    }

    /** 规范化单个表头列名：NFKC + 压缩空白 + 小写（保留单位/括号/数字语义） */
    public static String normalizeHeaderCell(String cell) {
        if (cell == null) {
            return "";
        }
        String nfkc = Normalizer.normalize(cell, Normalizer.Form.NFKC);
        return MULTI_SPACE.matcher(nfkc).replaceAll(" ").strip().toLowerCase(Locale.ROOT);
    }

    /** 用表头行、分隔行和数据行重新拼装为 Markdown 表格文本 */
    public static String render(String headerLine, String separatorLine, List<String> rawDataLines) {
        StringBuilder sb = new StringBuilder();
        if (headerLine != null && !headerLine.isBlank()) {
            sb.append(headerLine);
            if (separatorLine != null && !separatorLine.isBlank()) {
                sb.append('\n').append(separatorLine);
            }
        }
        for (String line : rawDataLines) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
        }
        return sb.toString();
    }
}
