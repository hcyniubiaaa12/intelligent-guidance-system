package com.guide.llm.client;

import com.guide.common.model.LayoutBlock;
import com.guide.common.model.MarkdownTable;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 跨页表格合并器（纯函数，挂在 {@code DocMindParseModel.fetchBlocks()} 全部翻页拼完之后）。
 *
 * <p>合并策略（逐级短路，零误并优先）：
 * <ol>
 *   <li><b>阻断规则</b>：跳过 {@code HEADER}/{@code FOOTER}（保留在原位置）；遇到
 *       {@code TITLE}/{@code TEXT}/{@code FIGURE}/{@code IMAGE}/{@code FORMULA}/{@code CODE}/{@code UNKNOWN}
 *       立即断开待续表。</li>
 *   <li><b>闸 ① 页码连续</b>：PDF 需满足 {@code next.pageNum == pending.endPage + 1}；
 *       {@code docx}（{@code pageNum} 恒为 0）仅允许走轨 A（无间隔 + 列数一致 + 表头哈希一致）。</li>
 *   <li><b>闸 ② 列数相同（硬门槛）</b>：无论哪条轨道，{@code colCount} 必须 {@code > 0} 且相等。</li>
 *   <li><b>闸 ③ 双轨判定</b>：
 *     <ul>
 *       <li><b>轨 A（表头哈希相同 · 重复表头续表）</b>：丢弃续表表头行与分隔行，仅追加数据行；
 *           若双方都有坐标，额外校验水平对齐，防双栏独立小表误并。</li>
 *       <li><b>轨 B（表头哈希不同或无表头残段 · 无重复表头续表）</b>：仅限 PDF 连续页且双方都有坐标；
 *           要求上表下边界贴近页底、下表上边界贴近页顶、水平对齐；合并时保留续表首行作为数据行
 *           （自动丢弃分隔行，兼容 #8 孤行 + 尾分隔行形态）。</li>
 *     </ul>
 *   </li>
 *   <li><b>闸 ④ 链式滚动</b>：永远锁定首表表头/列数/哈希，滚动更新 {@code endPage} 与 {@code endBbox}
 *       以支持 3 页及以上的连续长表。</li>
 * </ol>
 */
@Slf4j
final class CrossPageTableMerger {

    /** 上表下边界至少到达页高的该比例才视为“可能跨页延续” */
    private static final double BOTTOM_RATIO_MIN = 0.70;
    /** 下表上边界至多位于页高的该比例才视为“紧接页顶续表” */
    private static final double TOP_RATIO_MAX = 0.30;
    /** 轨 B 水平左边界与宽度相对容差（按两表最大宽度） */
    private static final double TRACK_B_HORIZ_TOL_RATIO = 0.15;
    /** 轨 A（已有表头哈希保护）水平左边界与宽度相对容差（防双栏并排误并） */
    private static final double TRACK_A_HORIZ_TOL_RATIO = 0.25;
    /** 水平对齐的最小绝对像素容差，容纳扫描件轻微抖动 */
    private static final double MIN_HORIZ_TOL_PX = 24.0;

    private CrossPageTableMerger() {
    }

    static List<LayoutBlock> merge(List<LayoutBlock> blocks) {
        return merge(blocks, Map.of());
    }

    /**
     * @param blocks      已按 {@code (pageNum, index)} 排好序的全篇版面块
     * @param pageHeights 显式页高映射（{@code pageNum -> height}）；缺省按该页所有块的最大 {@code y1} 估算
     */
    static List<LayoutBlock> merge(List<LayoutBlock> blocks, Map<Integer, Double> pageHeights) {
        if (blocks == null || blocks.isEmpty()) {
            return List.of();
        }
        Map<Integer, Double> inferredMaxY = inferPageMaxY(blocks);
        List<LayoutBlock> result = new ArrayList<>(blocks.size());
        PendingTable pending = null;

        for (LayoutBlock block : blocks) {
            if (block == null) {
                continue;
            }
            LayoutBlock.BlockType type = block.type();
            if (type == LayoutBlock.BlockType.HEADER || type == LayoutBlock.BlockType.FOOTER) {
                // 页眉/页脚不阻断跨页表格，但保留在输出列表的原位置
                result.add(block);
                continue;
            }
            if (type != LayoutBlock.BlockType.TABLE) {
                pending = null;
                result.add(block);
                continue;
            }

            String content = contentOf(block);
            MarkdownTable table = MarkdownTable.parse(content);
            int colCount = resolveColCount(block, table);
            if (pending == null) {
                LayoutBlock cleaned = dedupInternalHeaders(block, table);
                int idx = result.size();
                result.add(cleaned);
                MarkdownTable cleanTable = cleaned == block ? table : MarkdownTable.parse(contentOf(cleaned));
                pending = PendingTable.start(idx, cleaned, cleanTable, colCount);
                continue;
            }

            Decision decision = decide(pending, block, table, colCount, pageHeights, inferredMaxY);
            if (decision.action == Action.SKIP) {
                log.debug("跨页表比对跳过：{}→{}｜colCount={}/{}｜hash={}/{}｜原因={}",
                        pending.endPage, block.pageNum(),
                        pending.colCount, colCount,
                        shortHash(pending.headerHash), shortHash(table.headerHash()),
                        decision.reason);
                LayoutBlock cleaned = dedupInternalHeaders(block, table);
                int idx = result.size();
                result.add(cleaned);
                MarkdownTable cleanTable = cleaned == block ? table : MarkdownTable.parse(contentOf(cleaned));
                pending = PendingTable.start(idx, cleaned, cleanTable, colCount);
                continue;
            }

            List<String> appendedRows = extractRowsToAppend(table, decision.action);
            List<String> combinedRows = new ArrayList<>(pending.rawDataLines.size() + appendedRows.size());
            combinedRows.addAll(pending.rawDataLines);
            combinedRows.addAll(appendedRows);

            String mergedMarkdown = MarkdownTable.render(pending.headerLine, pending.separatorLine, combinedRows);
            Integer newEndPage = block.effectiveEndPage();
            LayoutBlock.BBox newEndBbox = block.effectiveEndBbox();
            LayoutBlock merged = LayoutBlock.table(
                    mergedMarkdown,
                    pending.startPage,
                    pending.startBbox,
                    pending.colCount,
                    newEndPage,
                    newEndBbox
            );
            result.set(pending.resultIndex, merged);

            log.debug("跨页表已合并（{}）：{}→{}｜colCount={}｜hash={}/{}｜新增 {} 行｜累计 {} 行",
                    decision.action, pending.endPage, newEndPage,
                    pending.colCount,
                    shortHash(pending.headerHash), shortHash(table.headerHash()),
                    appendedRows.size(), combinedRows.size());

            // 闸 ④：锁定首表表头/列数/哈希，仅滚动更新末页码与末坐标
            pending = pending.advance(combinedRows, newEndPage, newEndBbox);
        }
        return result;
    }

    private static Decision decide(PendingTable pending, LayoutBlock next, MarkdownTable nextTable,
                                   int nextColCount, Map<Integer, Double> pageHeights,
                                   Map<Integer, Double> inferredMaxY) {
        Integer prevEnd = pending.endPage;
        Integer nextStart = next.pageNum();
        if (prevEnd == null || nextStart == null || prevEnd < 0 || nextStart < 0) {
            return Decision.skip("PAGE_UNKNOWN");
        }
        boolean pdfContiguous = nextStart == prevEnd + 1;
        boolean docxZeroSame = prevEnd == 0 && nextStart == 0;
        if (!pdfContiguous && !docxZeroSame) {
            return Decision.skip("PAGE_GAP");
        }

        // 闸 ②：列数硬门槛
        if (pending.colCount <= 0 || nextColCount <= 0 || pending.colCount != nextColCount) {
            return Decision.skip("COL_MISMATCH");
        }

        // 闸 ③ 轨 A：表头哈希一致（重复表头）
        if (pending.headerHash != null && pending.headerHash.equals(nextTable.headerHash())) {
            if (pending.endBbox != null && next.bbox() != null
                    && !horizontalAligned(pending.endBbox, next.bbox(), TRACK_A_HORIZ_TOL_RATIO)) {
                return Decision.skip("TRACK_A_HORIZ_MISMATCH");
            }
            return new Decision(Action.MERGE_A, "HEADER_HASH_MATCH");
        }

        // 闸 ③ 轨 B：表头不同或无表头残段（仅限 PDF 连续页 + 完整坐标）
        if (!pdfContiguous) {
            return Decision.skip("DOCX_NO_HEADER_MATCH");
        }
        if (pending.endBbox == null || next.bbox() == null) {
            return Decision.skip("NO_BBOX");
        }
        Double prevHeight = pageHeightOf(prevEnd, pageHeights, inferredMaxY);
        Double nextHeight = pageHeightOf(nextStart, pageHeights, inferredMaxY);
        if (prevHeight == null || nextHeight == null || prevHeight <= 0 || nextHeight <= 0) {
            return Decision.skip("NO_PAGE_HEIGHT");
        }
        double prevBottomRatio = pending.endBbox.y1() / prevHeight;
        double nextTopRatio = next.bbox().y0() / nextHeight;
        if (prevBottomRatio < BOTTOM_RATIO_MIN || nextTopRatio > TOP_RATIO_MAX) {
            return Decision.skip(String.format("VERTICAL_GAP(%.2f,%.2f)", prevBottomRatio, nextTopRatio));
        }
        if (!horizontalAligned(pending.endBbox, next.bbox(), TRACK_B_HORIZ_TOL_RATIO)) {
            return Decision.skip("TRACK_B_HORIZ_MISMATCH");
        }
        return new Decision(Action.MERGE_B, "BBOX_CONTIGUOUS");
    }

    /**
     * 去除单块表格内部残留的跨页重复表头行。
     *
     * <p>实测（DocumentMind 2027-01-02）：三页重复表头 PDF 会被服务端合并成单个 TABLE 块，
     * 但第 2、3 页的重复表头仍会作为普通数据行留在 {@code markdownContent} 里；
     * 按 {@code headerHash} 精确去重即可还原真实数据行数。
     */
    private static LayoutBlock dedupInternalHeaders(LayoutBlock block, MarkdownTable table) {
        if (!table.hasHeader() || table.headerHash() == null || table.rawDataLines().isEmpty()) {
            return block;
        }
        List<String> kept = new ArrayList<>(table.rawDataLines().size());
        int removed = 0;
        for (int i = 0; i < table.rawDataLines().size(); i++) {
            List<String> cells = table.dataRows().get(i);
            String rowHash = MarkdownTable.computeHeaderHash(cells);
            if (table.headerHash().equals(rowHash)) {
                removed++;
                continue;
            }
            kept.add(table.rawDataLines().get(i));
        }
        if (removed == 0) {
            return block;
        }
        log.debug("单表内部剔除重复表头 {} 行（page={}｜hash={}）",
                removed, block.pageNum(), shortHash(table.headerHash()));
        String cleanedMd = MarkdownTable.render(table.headerLine(), table.separatorLine(), kept);
        return LayoutBlock.table(cleanedMd, block.pageNum(), block.bbox(), block.numCol(),
                block.effectiveEndPage(), block.effectiveEndBbox());
    }

    private static List<String> extractRowsToAppend(MarkdownTable table, Action action) {
        if (action == Action.MERGE_A) {
            return table.rawDataLines();
        }
        // 轨 B：若 DocumentMind 把续表第一行数据误认作表头，合并时保留该首行作数据行，仅丢弃分隔行
        if (table.hasHeader()) {
            List<String> out = new ArrayList<>(1 + table.rawDataLines().size());
            out.add(table.headerLine());
            out.addAll(table.rawDataLines());
            return out;
        }
        return table.rawDataLines();
    }

    private static int resolveColCount(LayoutBlock block, MarkdownTable table) {
        int mdCols = table.colCount();
        Integer declared = block.numCol();
        if (declared != null && declared > 0 && mdCols > 0 && declared != mdCols) {
            log.debug("表格 numCol 与 Markdown 列数不一致（page={}）：numCol={} mdCols={}，按 mdCols 处理",
                    block.pageNum(), declared, mdCols);
        }
        return mdCols > 0 ? mdCols : (declared != null && declared > 0 ? declared : 0);
    }

    private static boolean horizontalAligned(LayoutBlock.BBox a, LayoutBlock.BBox b, double ratio) {
        if (!a.isValid() || !b.isValid()) {
            return false;
        }
        double maxWidth = Math.max(a.width(), b.width());
        double tol = Math.max(MIN_HORIZ_TOL_PX, maxWidth * ratio);
        return Math.abs(a.x0() - b.x0()) <= tol && Math.abs(a.width() - b.width()) <= tol;
    }

    private static Map<Integer, Double> inferPageMaxY(List<LayoutBlock> blocks) {
        Map<Integer, Double> maxY = new HashMap<>();
        for (LayoutBlock block : blocks) {
            if (block == null || block.bbox() == null || !block.bbox().isValid() || block.pageNum() == null) {
                continue;
            }
            maxY.merge(block.pageNum(), block.bbox().y1(), Math::max);
            Integer endPage = block.effectiveEndPage();
            LayoutBlock.BBox endBbox = block.effectiveEndBbox();
            if (endPage != null && endBbox != null && endBbox.isValid()) {
                maxY.merge(endPage, endBbox.y1(), Math::max);
            }
        }
        return maxY;
    }

    private static Double pageHeightOf(Integer page, Map<Integer, Double> explicit, Map<Integer, Double> inferred) {
        if (explicit != null) {
            Double height = explicit.get(page);
            if (height != null && height > 0) {
                return height;
            }
        }
        return inferred.get(page);
    }

    private static String contentOf(LayoutBlock block) {
        if (block.markdown() != null && !block.markdown().isBlank()) {
            return block.markdown();
        }
        return block.text();
    }

    private static String shortHash(String hash) {
        if (hash == null || hash.isEmpty()) {
            return "-";
        }
        return hash.length() <= 8 ? hash : hash.substring(0, 8);
    }

    private enum Action {
        MERGE_A,
        MERGE_B,
        SKIP
    }

    private record Decision(Action action, String reason) {
        static Decision skip(String reason) {
            return new Decision(Action.SKIP, reason);
        }
    }

    private record PendingTable(
            int resultIndex,
            Integer startPage,
            LayoutBlock.BBox startBbox,
            String headerLine,
            String separatorLine,
            String headerHash,
            int colCount,
            List<String> rawDataLines,
            Integer endPage,
            LayoutBlock.BBox endBbox
    ) {
        static PendingTable start(int resultIndex, LayoutBlock block, MarkdownTable table, int colCount) {
            if (colCount <= 0) {
                return null;
            }
            return new PendingTable(
                    resultIndex,
                    block.pageNum(),
                    block.bbox(),
                    table.headerLine(),
                    table.separatorLine(),
                    table.headerHash(),
                    colCount,
                    table.rawDataLines(),
                    block.effectiveEndPage(),
                    block.effectiveEndBbox()
            );
        }

        PendingTable advance(List<String> combinedRows, Integer newEndPage, LayoutBlock.BBox newEndBbox) {
            return new PendingTable(
                    resultIndex, startPage, startBbox,
                    headerLine, separatorLine, headerHash, colCount,
                    combinedRows, newEndPage, newEndBbox
            );
        }
    }
}
