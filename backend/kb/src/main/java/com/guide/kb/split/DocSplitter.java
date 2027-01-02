package com.guide.kb.split;

import com.guide.common.model.LayoutBlock;
import com.guide.common.model.MarkdownTable;
import com.guide.kb.dto.ChunkInput;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 切分：把版面块变成 chunk。三层**自上而下**，每层的触发条件互不重叠——
 * 「结构切（有标题）／模型切（无标题且够长）／递归切（超长，无条件）」。
 *
 * <p>三层不是"三个并列的策略"。并列写法有个覆盖漏洞：三个条件**都不满足**时无策略可走
 * （800 字无标题纯文本就是反例）。所以递归切是**无条件兜底**——任何 > {@code maxLength}
 * 的块，不管是结构切还是模型切产出的，最后都要过它一遍。
 *
 * <p>顺序上有一处与文档的字面顺序不同，值得写清楚：文档把三层列成
 * 「结构切 → 递归切 → 模型切」，而实现是「结构切 → （无标题部分）模型切 → 递归切兜底」。
 * 因为递归切若先无条件把长文本切碎，模型切面对的就已经是碎块，"给边界"这件事无从谈起——
 * 模型切正是用来**替代**结构切给不出边界的那个角色，它必须在机械切分之前出场。
 * 硬约束（递归切无条件兜底、模型切只在无标题处、模型切只给边界）三条都仍然成立。
 *
 * <p>表格块**作为一整块入 chunk，不参与正文切分**：它是解析层给出的完整语义单元，
 * 一行「症状｜科室｜鉴别方向」本身就是一条可被患者主诉命中的知识。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocSplitter {

    /** kb_chunk.title 是 VARCHAR(255)，超长会被 MySQL 截断或直接报错——在这里截干净 */
    private static final int TITLE_MAX = 255;

    /**
     * 递归切的分隔符优先级：段落 → 行 → 句 → 分句 → 词 → 硬切。
     * 用 lookbehind 切分，让分隔符**留在前一段尾部**——切完再拼回去要和原文一字不差。
     */
    private static final List<String> SEPARATORS = List.of("\n\n", "\n", "。", "；", "！", "？", "，", "、", " ");

    private final ModelSplitter modelSplitter;

    /**
     * @param blocks   版面块（已按阅读顺序排好；DocumentMind 的 index 是服务端排的，不需要自己排）
     * @param params   切分参数
     * @param docTitle 文档标题——**仅作无标题文本的 title 回落**，见 {@link #resolveTitle}
     * @return 切片（seq 从 1 连续编号）
     */
    public List<ChunkInput> split(List<LayoutBlock> blocks, SplitParams params, String docTitle) {
        if (blocks == null || blocks.isEmpty()) {
            return List.of();
        }
        List<ChunkInput> chunks = new ArrayList<>();
        for (Piece piece : structureSplit(blocks)) {
            chunks.addAll(pieceChunks(piece, params, docTitle));
        }
        return renumber(chunks);
    }

    /**
     * 两层切分：先沿用三层规则产出完全一致的子块序列；开启父子块时，在**同一标题小节内**
     * 按 {@code params.parentMaxLength()} 贪心打包相邻非标题子块为父块窗口。
     *
     * <p><b>TITLE 标题片不进父块（{@code parentSeq = null}）且不计入 {@code childCount}</b>：
     * 标题片已被检索层排除出召回，若算入子块数会导致第 3 层单子块/全覆盖过滤失效。
     */
    public SplitOutput splitWithParents(List<LayoutBlock> blocks, SplitParams params, String docTitle) {
        if (blocks == null || blocks.isEmpty()) {
            return new SplitOutput(List.of(), List.of(), List.of());
        }
        if (!params.parentEnabled()) {
            List<ChunkInput> flat = split(blocks, params, docTitle);
            List<Integer> nullParents = new ArrayList<>(Collections.nCopies(flat.size(), null));
            return new SplitOutput(List.of(), flat, Collections.unmodifiableList(nullParents));
        }

        List<ParentDraft> parents = new ArrayList<>();
        List<ChunkInput> rawChunks = new ArrayList<>();
        List<Integer> rawParentSeqs = new ArrayList<>();

        String currentSectionTitle = null;
        List<ChunkInput> sectionBuffer = new ArrayList<>();
        for (Piece piece : structureSplit(blocks)) {
            if (piece.type() == LayoutBlock.BlockType.TITLE) {
                flushSection(parents, rawChunks, rawParentSeqs, sectionBuffer, currentSectionTitle, docTitle, params);
                rawChunks.add(toChunk(piece.title(), piece.text(), docTitle, LayoutBlock.BlockType.TITLE));
                rawParentSeqs.add(null);
                currentSectionTitle = piece.title();
            } else {
                sectionBuffer.addAll(pieceChunks(piece, params, docTitle));
            }
        }
        flushSection(parents, rawChunks, rawParentSeqs, sectionBuffer, currentSectionTitle, docTitle, params);

        return new SplitOutput(List.copyOf(parents), renumber(rawChunks), Collections.unmodifiableList(rawParentSeqs));
    }

    private List<ChunkInput> pieceChunks(Piece piece, SplitParams params, String docTitle) {
        // 标题整块入片、不再切：超长标题（> 上限）本来就属异常数据，宁可它一片偏长，也不要变成两片都不是标题
        if (piece.type() == LayoutBlock.BlockType.TITLE) {
            return List.of(toChunk(piece.title(), piece.text(), docTitle, piece.type()));
        }
        if (piece.table()) {
            return splitTablePiece(piece, params, docTitle);
        }
        if ((piece.type() == LayoutBlock.BlockType.FIGURE || piece.type() == LayoutBlock.BlockType.IMAGE)
                && piece.text().contains("![")) {
            return List.of(toChunk(piece.title(), piece.text(), docTitle, piece.type()));
        }
        List<ChunkInput> out = new ArrayList<>();
        for (String text : splitText(piece.title(), piece.text(), params)) {
            out.add(toChunk(piece.title(), text, docTitle, piece.type()));
        }
        return out;
    }

    /**
     * 短表格保持整块 1 片不变；跨页合并后的超长表格（> {@code maxLength}）按「完整数据行 + 自动重复首表表头」
     * 拆分，保证既不腰斩单行、也不撑爆 embedding 或链路 A 的 5k 证据桶。
     */
    private List<ChunkInput> splitTablePiece(Piece piece, SplitParams params, String docTitle) {
        String text = piece.text();
        if (text.length() <= params.maxLength()) {
            return List.of(toChunk(piece.title(), text, docTitle, piece.type()));
        }
        MarkdownTable table = MarkdownTable.parse(text);
        if (!table.hasHeader() || table.rawDataLines().isEmpty()) {
            return List.of(toChunk(piece.title(), text, docTitle, piece.type()));
        }
        String prefix = table.headerLine() + "\n" + table.separatorLine();
        List<ChunkInput> out = new ArrayList<>();
        List<String> window = new ArrayList<>();
        int windowLen = prefix.length();
        for (String rowLine : table.rawDataLines()) {
            int addLen = 1 + rowLine.length();
            if (!window.isEmpty() && windowLen + addLen > params.maxLength()) {
                out.add(toChunk(piece.title(), MarkdownTable.render(table.headerLine(), table.separatorLine(), window),
                        docTitle, piece.type()));
                window.clear();
                windowLen = prefix.length();
            }
            window.add(rowLine);
            windowLen += addLen;
        }
        if (!window.isEmpty()) {
            out.add(toChunk(piece.title(), MarkdownTable.render(table.headerLine(), table.separatorLine(), window),
                    docTitle, piece.type()));
        }
        return out;
    }

    private void flushSection(List<ParentDraft> parents, List<ChunkInput> rawChunks, List<Integer> rawParentSeqs,
                              List<ChunkInput> sectionBuffer, String sectionTitle, String docTitle,
                              SplitParams params) {
        if (sectionBuffer.isEmpty()) {
            return;
        }
        int maxLen = params.parentMaxLength();
        List<ChunkInput> window = new ArrayList<>();
        int windowLen = 0;
        for (ChunkInput child : sectionBuffer) {
            int childLen = child.content() == null ? 0 : child.content().length();
            int sepLen = window.isEmpty() ? 0 : 2; // "\n\n"
            if (!window.isEmpty() && windowLen + sepLen + childLen > maxLen) {
                emitParentWindow(parents, rawChunks, rawParentSeqs, window, sectionTitle, docTitle);
                window.clear();
                windowLen = 0;
                sepLen = 0;
            }
            window.add(child);
            windowLen += sepLen + childLen;
        }
        if (!window.isEmpty()) {
            emitParentWindow(parents, rawChunks, rawParentSeqs, window, sectionTitle, docTitle);
        }
        sectionBuffer.clear();
    }

    private void emitParentWindow(List<ParentDraft> parents, List<ChunkInput> rawChunks, List<Integer> rawParentSeqs,
                                  List<ChunkInput> window, String sectionTitle, String docTitle) {
        int parentSeq = parents.size() + 1;
        String parentTitle = resolveTitle(sectionTitle, docTitle);
        String content = window.stream()
                .map(ChunkInput::content)
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n\n"));
        parents.add(new ParentDraft(parentSeq, parentTitle, content, window.size()));
        for (ChunkInput child : window) {
            rawChunks.add(child);
            rawParentSeqs.add(parentSeq);
        }
    }

    // ---------- 第一层：结构切 ----------

    /**
     * 结构切：`type=title` 的块 = 切分边界，`title` 取最近的标题块。**不建层级树**——
     * 切分只需要边界、不需要层级：字号确实推得出层级（实测 H1=15 / H2=14 / 正文=12），
     * 但那是"能不能"不是"要不要"，而猜层级猜错只会把内容切得更碎。
     *
     * <p><b>标题自己也是一条切片</b>（2026-09-30 改，用户定案）：外部组件既然认出这是标题，
     * 这份识别结果就该落进切片里（`chunk_type=title`），而不是只当边界用掉。三个理由：
     * <ol>
     *   <li>**可查**：否则"标题有没有被认出来"在库里查不到——每片的 `chunk_type` 都是它正文的来源类型</li>
     *   <li>**可检索**：标题本身是完整语义单元（"四、响应等级表"这种），患者主诉可能直接命中它</li>
     *   <li>**不丢字**：标题文字只存在一处（这一片里），不必再靠"没人承接就补一块"的兜底去救</li>
     * </ol>
     * `title` 列继续负责**归属**：其后的正文片带着它（`resolveTitle`），但正文里**不再重复**
     * 这段标题文字——向量化文本本来就是「标题 + 正文」，正文里再留一份只是重复。
     */
    private List<Piece> structureSplit(List<LayoutBlock> blocks) {
        List<Piece> pieces = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        LayoutBlock.BlockType bufferType = LayoutBlock.BlockType.UNKNOWN;
        String currentTitle = null;
        for (LayoutBlock block : blocks) {
            if (block == null) {
                continue;
            }
            switch (block.type()) {
                case TITLE -> {
                    flush(pieces, currentTitle, buffer, bufferType);
                    String title = block.text().strip();
                    if (!title.isEmpty()) {
                        // 标题片：标题即正文（内容与 title 列同值，语义上"这一片就是这个小节标题"）
                        pieces.add(new Piece(title, title, false, LayoutBlock.BlockType.TITLE));
                    }
                    currentTitle = title;
                    bufferType = LayoutBlock.BlockType.UNKNOWN;
                }
                case TABLE -> {
                    flush(pieces, currentTitle, buffer, bufferType);
                    String markdown = block.markdown() == null || block.markdown().isBlank()
                            ? block.text().strip() : block.markdown().strip();
                    if (!markdown.isEmpty()) {
                        pieces.add(new Piece(currentTitle, markdown, true, LayoutBlock.BlockType.TABLE));
                    }
                    bufferType = LayoutBlock.BlockType.UNKNOWN;
                }
                // 图片 / 图表独立成片：保留各自 chunk_type（不与前后正文合并、不被后续正文覆盖类型），
                // 携带 markdown（如 HTML 抽出的 `![图注](地址)`）时优先存 markdown，否则存 OCR 文本。
                case FIGURE, IMAGE -> {
                    flush(pieces, currentTitle, buffer, bufferType);
                    String content = block.markdown() == null || block.markdown().isBlank()
                            ? block.text().strip() : block.markdown().strip();
                    if (!content.isEmpty()) {
                        pieces.add(new Piece(currentTitle, content, false, block.type()));
                    }
                    bufferType = LayoutBlock.BlockType.UNKNOWN;
                }
                // 除标题、表格、图片/图表外**一律进正文**：TEXT / UNKNOWN / FORMULA / CODE / HEADER / FOOTER。
                // 它们**必须逐一点名**而不是写 default——枚举加了新值而这里没跟上时，
                // switch 语句不会报错，那块内容会被静默丢掉
                case TEXT, UNKNOWN, FORMULA, CODE, HEADER, FOOTER -> {
                    if (!block.text().isBlank()) {
                        if (bufferType != block.type()) {
                            bufferType = block.type();
                        }
                        buffer.append(block.text().strip()).append('\n');
                    }
                }
            }
        }
        flush(pieces, currentTitle, buffer, bufferType);
        return pieces;
    }

    private void flush(List<Piece> pieces, String title, StringBuilder buffer, LayoutBlock.BlockType type) {
        String text = buffer.toString().strip();
        buffer.setLength(0);
        if (!text.isEmpty()) {
            pieces.add(new Piece(title, text, false, type));
        }
    }

    // ---------- 第二层：模型切（只在无标题处）----------

    /**
     * 无标题的连续正文达到 {@code modelMinLength} 才值得花模型调用——**触发条件是
     * 「无标题但文本干净」，不是「质量低」**：质量低意味着解析出了问题，模型拿到的也是烂文本，
     * 拿最贵的手段去处理最该被拒绝的输入是反的。
     *
     * <p>模型切给出的是边界，所以结果仍要过**产出校验**（{@link #validateModelChunks}），
     * 且切出的块还要再走一次递归切（它可能给超长块）。
     */
    private List<String> splitText(String title, String text, SplitParams params) {
        if (title == null && text.length() >= params.modelMinLength()) {
            List<String> modelChunks = modelSplitter.split(text, params);
            validateModelChunks(text, modelChunks, params);
            List<String> out = new ArrayList<>();
            for (String chunk : modelChunks) {
                out.addAll(recursiveSplit(chunk, params));
            }
            return out;
        }
        return recursiveSplit(text, params);
    }

    /**
     * 产出校验：**不能寄望"模型切不出来就返回空"**——模型不会说自己切不出来，
     * 它会编一个看起来合理的切分。校验不过 → 抛（上层把文档标 failed，不是"done + 0 片"）。
     */
    private void validateModelChunks(String origin, List<String> chunks, SplitParams params) {
        if (chunks == null || chunks.isEmpty()) {
            throw new SplitValidationException("切分结果为空：模型未返回任何切片，请重新处理");
        }
        // ① 覆盖率：拼接后必须原样覆盖原文（丢字检测）。只忽略空白差异，其余一字不许改
        String joined = squeeze(String.join("", chunks));
        String source = squeeze(origin);
        if (!joined.equals(source)) {
            throw new SplitValidationException("切分结果未通过校验：拼接后与原文不一致（原文 %d 字，切分拼回 %d 字），请重新处理"
                    .formatted(source.length(), joined.length()));
        }
        // ② 块数：只有一块 = 它没有切
        if (chunks.size() < 2) {
            throw new SplitValidationException("切分结果未通过校验：模型未给出切分（只返回 1 块），请重新处理");
        }
        // ③ 过碎：低于下限说明语义已被切断，比不切更糟
        for (String chunk : chunks) {
            if (squeeze(chunk).length() < params.minChunkLength()) {
                throw new SplitValidationException("切分结果未通过校验：存在过碎切片（不足 %d 字），请调整切分参数后重新处理"
                        .formatted(params.minChunkLength()));
            }
        }
    }

    /**
     * 去掉全部空白再比对：模型重排换行不该算丢字，改了字才算。
     *
     * <p><b>不能用 {@code \s}</b>：Java 的 {@code \s} 只认 ASCII 空白，全角空格（U+3000，
     * 中文报刊的段首缩进）与不换行空格（U+00A0）都不在其中。真机上一份 1170 字的文档
     * 因为模型没保留 6 个全角空格被判「拼回 1164 字」——那是空白差异，不是丢字。
     * 零宽字符（U+200B–U+200D）与 BOM（U+FEFF）肉眼不可见，模型丢掉同样不该判失败。
     */
    private String squeeze(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().forEach(cp -> {
            boolean invisible = Character.isWhitespace(cp) || Character.isSpaceChar(cp)
                    || (cp >= 0x200B && cp <= 0x200D) || cp == 0xFEFF;
            if (!invisible) {
                out.appendCodePoint(cp);
            }
        });
        return out.toString();
    }

    // ---------- 第三层：递归切（无条件兜底）----------

    /**
     * 递归切：任何超过 {@code maxLength} 的块**必走**，不管它是结构切还是模型切产出的。
     * 按分隔符优先级逐层降级，每层贪心合并到尽量靠近 {@code targetLength}。
     */
    private List<String> recursiveSplit(String text, SplitParams params) {
        return recursive(text, 0, params);
    }

    private List<String> recursive(String text, int separatorIndex, SplitParams params) {
        if (text.length() <= params.maxLength()) {
            return List.of(text);
        }
        if (separatorIndex >= SEPARATORS.size()) {
            return hardSplit(text, params.maxLength());
        }
        String separator = SEPARATORS.get(separatorIndex);
        List<String> parts = splitKeepingSeparator(text, separator);
        if (parts.size() <= 1) {
            // 这一层分不开（整段没有该分隔符），降级到下一层
            return recursive(text, separatorIndex + 1, params);
        }
        List<String> out = new ArrayList<>();
        for (String merged : merge(parts, params)) {
            if (merged.length() > params.maxLength()) {
                // 单段本身就超长（没有更细的分隔符可用）→ 用下一层继续切
                out.addAll(recursive(merged, separatorIndex + 1, params));
            } else {
                out.add(merged);
            }
        }
        return out;
    }

    /** 用 lookbehind 切分，分隔符留在前一段尾部 */
    private List<String> splitKeepingSeparator(String text, String separator) {
        String[] parts = text.split("(?<=" + Pattern.quote(separator) + ")", -1);
        List<String> kept = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (!part.isEmpty()) {
                kept.add(part);
            }
        }
        return kept;
    }

    /** 贪心合并：不超过 max，且尽量凑到 target 就断开 */
    private List<String> merge(List<String> parts, SplitParams params) {
        List<String> merged = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String part : parts) {
            if (current.length() > 0
                    && (current.length() >= params.targetLength()
                        || current.length() + part.length() > params.maxLength())) {
                merged.add(current.toString());
                current.setLength(0);
            }
            current.append(part);
        }
        if (current.length() > 0) {
            merged.add(current.toString());
        }
        return merged;
    }

    /** 最后手段：没有任何分隔符可用时按 max 硬切（只在整段是无标点的长串时才会走到） */
    private List<String> hardSplit(String text, int maxLength) {
        List<String> pieces = new ArrayList<>();
        for (int i = 0; i < text.length(); i += maxLength) {
            pieces.add(text.substring(i, Math.min(text.length(), i + maxLength)));
        }
        return pieces;
    }

    // ---------- 收尾 ----------

    /**
     * title 回落：结构切给不出标题时用**文档标题**。它不是模型编的（是上传时管理员填的、
     * 与原件同名），溯源指向仍然真实；留空则推荐卡的「判断依据」会是一条没有出处的引用。
     */
    private String resolveTitle(String title, String docTitle) {
        String resolved = title != null && !title.isBlank() ? title.strip() : docTitle;
        if (resolved == null) {
            return null;
        }
        return resolved.length() <= TITLE_MAX ? resolved : resolved.substring(0, TITLE_MAX);
    }

    private ChunkInput toChunk(String title, String text, String docTitle, LayoutBlock.BlockType type) {
        return new ChunkInput(resolveTitle(title, docTitle), text, 0,
                type == null ? LayoutBlock.BlockType.UNKNOWN : type);
    }

    /** seq 从 1 连续编号：它是切片在文档内的位置，回放与排查都按它排 */
    private List<ChunkInput> renumber(List<ChunkInput> chunks) {
        List<ChunkInput> out = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            ChunkInput chunk = chunks.get(i);
            out.add(new ChunkInput(chunk.title(), chunk.content(), i + 1,
                    chunk.type(), chunk.parentId()));
        }
        return out;
    }

    /** 结构切的产物：一段正文（或一张表）＋它继承的标题 */
    private record Piece(String title, String text, boolean table, LayoutBlock.BlockType type) {
    }

    /** 父块草稿：等待落库分配 id */
    public record ParentDraft(int seq, String title, String content, int childCount) {
    }

    /** 两层切分结果：父块列表、有序子块列表，以及与子块逐下标对齐的所属父块序号（无父块为 null） */
    public record SplitOutput(List<ParentDraft> parents, List<ChunkInput> chunks, List<Integer> chunkParentSeqs) {
    }
}
