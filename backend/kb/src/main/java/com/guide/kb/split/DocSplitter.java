package com.guide.kb.split;

import com.guide.common.model.LayoutBlock;
import com.guide.common.model.MarkdownTable;
import com.guide.kb.dto.ChunkInput;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 切分：把版面块变成 chunk。完整对齐参考项目（{@code DocumentStrategyServiceImpl}）的四类策略：
 * <ol>
 *   <li><b>结构切（STRUCTURE）</b>：以 {@code TITLE} 作为小节边界并保留独立标题片；{@code TABLE}/{@code FIGURE}/
 *       {@code IMAGE}/{@code CODE}/{@code FORMULA} 独立成片；关闭后不按标题切分父块窗口。</li>
 *   <li><b>模型切（LLM）</b>：开启时对无标题且达到 {@code modelMinLength} 的长正文出场；超 {@code llmMaxChars}
 *       先递归预拆再逐段调模型给边界，仍保留逐字覆盖校验。</li>
 *   <li><b>语义切（SEMANTIC）</b>：开启时按句切分，使用「英文小写词 + 汉字单字」集合 Jaccard 相似度判定主题断点；
 *       达到 {@code semanticMinChars} 且相似度低于 {@code semanticSimilarityThreshold} 或超 {@code semanticMaxChars}
 *       处断开，<b>切完不补重叠</b>。</li>
 *   <li><b>递归切（RECURSIVE，无条件兜底）</b>：按「段落 → 行 → 句 → 分句 → 词 → 滑窗」降级，
 *       并在相邻子块间追加参考项目风格的尾部重叠（前缀长度受 {@code min(overlap, max - currLen - 1)} 限制）。</li>
 * </ol>
 *
 * <p><b>保留现有跨页表格能力</b>：上游 {@code CrossPageTableMerger} 原样保留；
 * 超长合并表格走 {@link #splitTablePiece} 按完整数据行 + 自动重复首表表头拆分，不进入语义/模型/重叠逻辑。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocSplitter {

    /** kb_chunk.title 是 VARCHAR(255)，超长会被 MySQL 截断或直接报错——在这里截干净 */
    private static final int TITLE_MAX = 255;

    /**
     * 递归切的分隔符优先级：段落 → 行 → 句 → 分句 → 词 → 硬切/滑窗。
     * 用 lookbehind 切分，让分隔符留在前一段尾部——未启用重叠时拼回去与原文一字不差。
     */
    private static final List<String> SEPARATORS = List.of("\n\n", "\n", "。", "；", "！", "？", "，", "、", " ");

    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[。！？!?；;\\.])");
    private static final Pattern ENGLISH_WORD_PATTERN = Pattern.compile("[A-Za-z0-9]{2,}");

    private final ModelSplitter modelSplitter;

    /**
     * @param blocks   版面块（已按阅读顺序排好）
     * @param params   切分参数
     * @param docTitle 文档标题——仅作无标题文本的 title 回落
     * @return 切片（seq 从 1 连续编号）
     */
    public List<ChunkInput> split(List<LayoutBlock> blocks, SplitParams params, String docTitle) {
        if (blocks == null || blocks.isEmpty()) {
            return List.of();
        }
        List<ChunkInput> chunks = new ArrayList<>();
        for (Piece piece : structureSplit(blocks, params.structureEnabled())) {
            chunks.addAll(pieceChunks(piece, params, docTitle));
        }
        return renumber(chunks);
    }

    /**
     * 两层切分：先按四策略产出有序子块序列；开启父子块时：
     * <ul>
     *   <li>{@code structureEnabled=true}：在同一标题小节内按 {@code parentMaxLength}（及开启语义时的
     *       {@code parentSemanticMinChars}/{@code parentSemanticMaxChars}/{@code semanticSimilarityThreshold}）
     *       聚合非标题子块为父块窗口。</li>
     *   <li>{@code structureEnabled=false}：不按标题断开，全篇连续按父块窗口聚合。</li>
     * </ul>
     *
     * <p><b>TITLE 标题片始终不进父块（{@code parentSeq = null}）且不计入 {@code childCount}</b>，
     * 保持检索层过滤契约不变。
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

        if (params.structureEnabled()) {
            String currentSectionTitle = null;
            List<ChunkInput> sectionBuffer = new ArrayList<>();
            for (Piece piece : structureSplit(blocks, true)) {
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
        } else {
            // 关闭结构分块：保留标题片在原阅读顺序且 parentSeq=null，其余非标题子块跨标题连续按父块窗口聚合
            List<Integer> bodyIndices = new ArrayList<>();
            for (Piece piece : structureSplit(blocks, false)) {
                if (piece.type() == LayoutBlock.BlockType.TITLE) {
                    rawChunks.add(toChunk(piece.title(), piece.text(), docTitle, LayoutBlock.BlockType.TITLE));
                    rawParentSeqs.add(null);
                } else {
                    for (ChunkInput child : pieceChunks(piece, params, docTitle)) {
                        bodyIndices.add(rawChunks.size());
                        rawChunks.add(child);
                        rawParentSeqs.add(null);
                    }
                }
            }
            packParentsInPlace(parents, rawChunks, rawParentSeqs, bodyIndices, docTitle, params);
        }

        return new SplitOutput(List.copyOf(parents), renumber(rawChunks), Collections.unmodifiableList(rawParentSeqs));
    }

    private List<ChunkInput> pieceChunks(Piece piece, SplitParams params, String docTitle) {
        // 标题整块入片、不再切
        if (piece.type() == LayoutBlock.BlockType.TITLE) {
            return List.of(toChunk(piece.title(), piece.text(), docTitle, piece.type()));
        }
        // 表格走保留的跨页合并后行级拆表逻辑（自动重复首表表头）
        if (piece.table()) {
            return splitTablePiece(piece, params, docTitle);
        }
        // 图表、图片、代码、公式各自独立成片
        if (piece.type() == LayoutBlock.BlockType.FIGURE
                || piece.type() == LayoutBlock.BlockType.IMAGE
                || piece.type() == LayoutBlock.BlockType.CODE
                || piece.type() == LayoutBlock.BlockType.FORMULA) {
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
        int semanticMaxLen = Math.min(maxLen, params.parentSemanticMaxChars());
        List<ChunkInput> window = new ArrayList<>();
        Set<String> windowTokens = new LinkedHashSet<>();
        int windowLen = 0;
        boolean prevParentEndedWithProse = false;

        for (ChunkInput child : sectionBuffer) {
            String childText = child.content() == null ? "" : child.content();
            int childLen = childText.length();
            int sepLen = window.isEmpty() ? 0 : 2; // "\n\n"
            boolean proseChild = isProseType(child.type());
            Set<String> childTokens = params.semanticEnabled() && proseChild ? extractTokens(childText) : Set.of();

            boolean exceedMax = !window.isEmpty() && windowLen + sepLen + childLen > maxLen;
            boolean semanticBreak = false;
            if (params.semanticEnabled() && !window.isEmpty() && proseChild && !windowTokens.isEmpty()) {
                double similarity = jaccard(windowTokens, childTokens);
                boolean exceedSemanticMax = windowLen + sepLen + childLen > semanticMaxLen;
                boolean topicShift = windowLen >= params.parentSemanticMinChars()
                        && similarity < params.semanticSimilarityThreshold();
                semanticBreak = exceedSemanticMax || topicShift;
            }

            if (!window.isEmpty() && (exceedMax || semanticBreak)) {
                prevParentEndedWithProse = emitParentWindow(parents, rawChunks, rawParentSeqs, window,
                        sectionTitle, docTitle, params.parentOverlapChars(), maxLen, prevParentEndedWithProse);
                window.clear();
                windowTokens.clear();
                windowLen = 0;
                sepLen = 0;
            }
            window.add(child);
            if (params.semanticEnabled() && proseChild) {
                windowTokens.addAll(childTokens);
            }
            windowLen += sepLen + childLen;
        }
        if (!window.isEmpty()) {
            emitParentWindow(parents, rawChunks, rawParentSeqs, window,
                    sectionTitle, docTitle, params.parentOverlapChars(), maxLen, prevParentEndedWithProse);
        }
        sectionBuffer.clear();
    }

    private boolean emitParentWindow(List<ParentDraft> parents, List<ChunkInput> rawChunks,
                                     List<Integer> rawParentSeqs, List<ChunkInput> window,
                                     String sectionTitle, String docTitle,
                                     int parentOverlapChars, int parentMaxLength, boolean prevEndedWithProse) {
        int parentSeq = parents.size() + 1;
        String parentTitle = resolveTitle(sectionTitle, docTitle);
        String content = window.stream()
                .map(ChunkInput::content)
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n\n"));
        if (parentOverlapChars > 0 && prevEndedWithProse && !parents.isEmpty()
                && isProseType(window.get(0).type())) {
            ParentDraft prev = parents.get(parents.size() - 1);
            if (Objects.equals(prev.title(), parentTitle)) {
                String prefix = buildOverlapPrefix(prev.content(), content, parentMaxLength, parentOverlapChars);
                if (!prefix.isEmpty() && !content.startsWith(prefix)) {
                    content = prefix + "\n" + content;
                }
            }
        }
        parents.add(new ParentDraft(parentSeq, parentTitle, content, window.size()));
        for (ChunkInput child : window) {
            rawChunks.add(child);
            rawParentSeqs.add(parentSeq);
        }
        return isProseType(window.get(window.size() - 1).type());
    }

    /** 关闭结构分块时，保持标题片原位且 parentSeq=null，仅按父块窗口回填非标题子块的 parentSeq */
    private void packParentsInPlace(List<ParentDraft> parents, List<ChunkInput> rawChunks,
                                    List<Integer> rawParentSeqs, List<Integer> bodyIndices,
                                    String docTitle, SplitParams params) {
        if (bodyIndices.isEmpty()) {
            return;
        }
        int maxLen = params.parentMaxLength();
        int semanticMaxLen = Math.min(maxLen, params.parentSemanticMaxChars());
        List<Integer> windowIdx = new ArrayList<>();
        Set<String> windowTokens = new LinkedHashSet<>();
        int windowLen = 0;
        boolean prevEndedWithProse = false;

        for (int idx : bodyIndices) {
            ChunkInput child = rawChunks.get(idx);
            String childText = child.content() == null ? "" : child.content();
            int childLen = childText.length();
            int sepLen = windowIdx.isEmpty() ? 0 : 2;
            boolean proseChild = isProseType(child.type());
            Set<String> childTokens = params.semanticEnabled() && proseChild ? extractTokens(childText) : Set.of();

            boolean exceedMax = !windowIdx.isEmpty() && windowLen + sepLen + childLen > maxLen;
            boolean semanticBreak = false;
            if (params.semanticEnabled() && !windowIdx.isEmpty() && proseChild && !windowTokens.isEmpty()) {
                double similarity = jaccard(windowTokens, childTokens);
                boolean exceedSemanticMax = windowLen + sepLen + childLen > semanticMaxLen;
                boolean topicShift = windowLen >= params.parentSemanticMinChars()
                        && similarity < params.semanticSimilarityThreshold();
                semanticBreak = exceedSemanticMax || topicShift;
            }

            if (!windowIdx.isEmpty() && (exceedMax || semanticBreak)) {
                prevEndedWithProse = commitInPlaceWindow(parents, rawChunks, rawParentSeqs, windowIdx, docTitle,
                        params.parentOverlapChars(), maxLen, prevEndedWithProse);
                windowIdx.clear();
                windowTokens.clear();
                windowLen = 0;
                sepLen = 0;
            }
            windowIdx.add(idx);
            if (params.semanticEnabled() && proseChild) {
                windowTokens.addAll(childTokens);
            }
            windowLen += sepLen + childLen;
        }
        if (!windowIdx.isEmpty()) {
            commitInPlaceWindow(parents, rawChunks, rawParentSeqs, windowIdx, docTitle,
                    params.parentOverlapChars(), maxLen, prevEndedWithProse);
        }
    }

    private boolean commitInPlaceWindow(List<ParentDraft> parents, List<ChunkInput> rawChunks,
                                        List<Integer> rawParentSeqs, List<Integer> windowIdx, String docTitle,
                                        int parentOverlapChars, int parentMaxLength, boolean prevEndedWithProse) {
        int parentSeq = parents.size() + 1;
        String content = windowIdx.stream()
                .map(i -> rawChunks.get(i).content())
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n\n"));
        if (parentOverlapChars > 0 && prevEndedWithProse && !parents.isEmpty()
                && isProseType(rawChunks.get(windowIdx.get(0)).type())) {
            ParentDraft prev = parents.get(parents.size() - 1);
            String prefix = buildOverlapPrefix(prev.content(), content, parentMaxLength, parentOverlapChars);
            if (!prefix.isEmpty() && !content.startsWith(prefix)) {
                content = prefix + "\n" + content;
            }
        }
        parents.add(new ParentDraft(parentSeq, resolveTitle(null, docTitle), content, windowIdx.size()));
        for (int idx : windowIdx) {
            rawParentSeqs.set(idx, parentSeq);
        }
        return isProseType(rawChunks.get(windowIdx.get(windowIdx.size() - 1)).type());
    }

    // ---------- 第一层：结构切（STRUCTURE）----------

    private List<Piece> structureSplit(List<LayoutBlock> blocks, boolean structureEnabled) {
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
                        pieces.add(new Piece(title, title, false, LayoutBlock.BlockType.TITLE));
                    }
                    // 关闭结构分块时，不再把标题作为小节归属边界（仍保留标题片避免丢字）
                    currentTitle = structureEnabled ? title : null;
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
                case FIGURE, IMAGE, CODE, FORMULA -> {
                    flush(pieces, currentTitle, buffer, bufferType);
                    String content = block.markdown() == null || block.markdown().isBlank()
                            ? block.text().strip() : block.markdown().strip();
                    if (!content.isEmpty()) {
                        pieces.add(new Piece(currentTitle, content, false, block.type()));
                    }
                    bufferType = LayoutBlock.BlockType.UNKNOWN;
                }
                case TEXT, UNKNOWN, HEADER, FOOTER -> {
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

    private boolean isProseType(LayoutBlock.BlockType type) {
        return type == LayoutBlock.BlockType.TEXT
                || type == LayoutBlock.BlockType.UNKNOWN
                || type == LayoutBlock.BlockType.HEADER
                || type == LayoutBlock.BlockType.FOOTER;
    }

    // ---------- 第二层：模型切（LLM）→ 语义切（SEMANTIC）→ 递归切兜底（RECURSIVE）----------

    private List<String> splitText(String title, String text, SplitParams params) {
        // ② 模型切（只在无标题且够长且开启时出场；超 llmMaxChars 先递归预拆，对齐参考项目 applyLlmChunking）
        if (params.llmEnabled() && title == null && text.length() >= params.modelMinLength()) {
            List<String> preSplits = text.length() > params.llmMaxChars()
                    ? recursiveSplit(text, params.llmMaxChars(), 0)
                    : List.of(text);
            List<String> out = new ArrayList<>();
            for (String segment : preSplits) {
                List<String> modelChunks = modelSplitter.split(segment, params);
                validateModelChunks(segment, modelChunks, params);
                for (String modelChunk : modelChunks) {
                    out.addAll(semanticThenRecursive(modelChunk, params));
                }
            }
            return out;
        }
        return semanticThenRecursive(text, params);
    }

    private List<String> semanticThenRecursive(String text, SplitParams params) {
        if (params.semanticEnabled() && text.length() > params.semanticMinChars()) {
            List<String> semanticChunks = semanticSplit(
                    text,
                    params.semanticMinChars(),
                    params.semanticMaxChars(),
                    params.semanticSimilarityThreshold());
            if (semanticChunks.size() > 1) {
                // 对齐参考项目：语义切完不补重叠，仅对仍超 maxLength 的块做无重叠递归控长
                List<String> out = new ArrayList<>();
                for (String semanticChunk : semanticChunks) {
                    if (semanticChunk.length() > params.maxLength()) {
                        out.addAll(recursiveSplit(semanticChunk, params, 0));
                    } else {
                        out.add(semanticChunk);
                    }
                }
                return out;
            }
        }
        return recursiveSplit(text, params, params.overlapLength());
    }

    /**
     * 语义切分（照搬参考项目 {@code DocumentStrategyServiceImpl.semanticSplit}）：
     * 按句读入，{@code extractTokens} = 英文/数字词（≥2） + 每个汉字单字，
     * 使用 {@code jaccard(currentTokenSet, sentenceTokenSet)} 判定主题断点。
     * 切点 = 拼接后超 {@code semanticMaxChars}，或 {@code 当前块长 >= semanticMinChars 且 sim < threshold}。
     */
    List<String> semanticSplit(String text, int semanticMinChars, int semanticMaxChars, double similarityThreshold) {
        List<String> sentenceList = splitSentences(text);
        if (sentenceList.size() <= 1) {
            return List.of(text);
        }
        List<String> resultList = new ArrayList<>();
        StringBuilder currentChunk = new StringBuilder();
        Set<String> currentTokenSet = new LinkedHashSet<>();

        for (String sentence : sentenceList) {
            Set<String> sentenceTokenSet = extractTokens(sentence);
            boolean exceedMaxChars = currentChunk.length() + sentence.length() > semanticMaxChars;
            double similarity = currentTokenSet.isEmpty() ? 1.0 : jaccard(currentTokenSet, sentenceTokenSet);
            boolean semanticBreak = currentChunk.length() >= semanticMinChars && similarity < similarityThreshold;

            if (currentChunk.length() > 0 && (exceedMaxChars || semanticBreak)) {
                resultList.add(currentChunk.toString().strip());
                currentChunk.setLength(0);
                currentTokenSet.clear();
            }
            currentChunk.append(sentence);
            currentTokenSet.addAll(sentenceTokenSet);
        }
        if (currentChunk.length() > 0) {
            resultList.add(currentChunk.toString().strip());
        }
        return resultList.stream().filter(s -> !s.isBlank()).toList();
    }

    private List<String> splitSentences(String text) {
        return Arrays.stream(SENTENCE_SPLIT.split(text))
                .filter(s -> !s.isBlank())
                .toList();
    }

    private Set<String> extractTokens(String text) {
        LinkedHashSet<String> tokenSet = new LinkedHashSet<>();
        Matcher matcher = ENGLISH_WORD_PATTERN.matcher(text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            tokenSet.add(matcher.group());
        }
        for (int i = 0; i < text.length(); i++) {
            char current = text.charAt(i);
            if (current >= '\u4e00' && current <= '\u9fa5') {
                tokenSet.add(String.valueOf(current));
            }
        }
        return tokenSet;
    }

    private double jaccard(Set<String> left, Set<String> right) {
        if (left.isEmpty() || right.isEmpty()) {
            return 0.0;
        }
        Set<String> union = new LinkedHashSet<>(left);
        union.addAll(right);
        Set<String> intersection = new LinkedHashSet<>(left);
        intersection.retainAll(right);
        return union.isEmpty() ? 0.0 : (double) intersection.size() / (double) union.size();
    }

    // ---------- 模型切产出校验 ----------

    private void validateModelChunks(String origin, List<String> chunks, SplitParams params) {
        if (chunks == null || chunks.isEmpty()) {
            throw new SplitValidationException("切分结果为空：模型未返回任何切片，请重新处理");
        }
        String joined = squeeze(String.join("", chunks));
        String source = squeeze(origin);
        if (!joined.equals(source)) {
            throw new SplitValidationException("切分结果未通过校验：拼接后与原文不一致（原文 %d 字，切分拼回 %d 字），请重新处理"
                    .formatted(source.length(), joined.length()));
        }
        if (chunks.size() < 2) {
            throw new SplitValidationException("切分结果未通过校验：模型未给出切分（只返回 1 块），请重新处理");
        }
        for (String chunk : chunks) {
            if (squeeze(chunk).length() < params.minChunkLength()) {
                throw new SplitValidationException("切分结果未通过校验：存在过碎切片（不足 %d 字），请调整切分参数后重新处理"
                        .formatted(params.minChunkLength()));
            }
        }
    }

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

    // ---------- 第四层：递归切（RECURSIVE，无条件兜底）----------

    private List<String> recursiveSplit(String text, SplitParams params, int overlapChars) {
        List<String> raw = recursive(text, 0, params.targetLength(), params.maxLength(), overlapChars);
        return applyOverlap(raw, params.maxLength(), overlapChars);
    }

    private List<String> recursiveSplit(String text, int maxLength, int overlapChars) {
        List<String> raw = recursive(text, 0, maxLength, maxLength, overlapChars);
        return applyOverlap(raw, maxLength, overlapChars);
    }

    /**
     * 尾部重叠后处理（照搬参考项目 {@code applyOverlap} / {@code buildOverlapPrefix}）：
     * 从第 2 块起前置原始前块的尾部，长度受 {@code min(overlapChars, maxLength - currLen - 1)} 限制，
     * 不滚雪球、不突破 {@code maxLength}。
     */
    private List<String> applyOverlap(List<String> chunks, int maxLength, int overlapChars) {
        if (chunks.size() <= 1 || overlapChars <= 0) {
            return chunks;
        }
        List<String> out = new ArrayList<>(chunks.size());
        out.add(chunks.get(0));
        for (int i = 1; i < chunks.size(); i++) {
            String prev = chunks.get(i - 1);
            String curr = chunks.get(i);
            String tail = buildOverlapPrefix(prev, curr, maxLength, overlapChars);
            if (tail.isEmpty() || curr.startsWith(tail)) {
                out.add(curr);
            } else {
                out.add(tail + "\n" + curr);
            }
        }
        return out;
    }

    private String buildOverlapPrefix(String previous, String current, int maxLength, int overlapChars) {
        if (previous == null || previous.isBlank() || current == null || current.isBlank() || overlapChars <= 0) {
            return "";
        }
        int allowed = Math.min(overlapChars, Math.max(0, maxLength - current.length() - 1));
        if (allowed <= 0) {
            return "";
        }
        return previous.length() <= allowed
                ? previous.strip()
                : previous.substring(previous.length() - allowed).strip();
    }

    private List<String> recursive(String text, int separatorIndex, int targetLength,
                                   int maxLength, int overlapChars) {
        if (text.length() <= maxLength) {
            return List.of(text);
        }
        if (separatorIndex >= SEPARATORS.size()) {
            return slidingWindowSplit(text, maxLength, overlapChars);
        }
        String separator = SEPARATORS.get(separatorIndex);
        List<String> parts = splitKeepingSeparator(text, separator);
        if (parts.size() <= 1) {
            return recursive(text, separatorIndex + 1, targetLength, maxLength, overlapChars);
        }
        List<String> out = new ArrayList<>();
        for (String merged : merge(parts, targetLength, maxLength)) {
            if (merged.length() > maxLength) {
                out.addAll(recursive(merged, separatorIndex + 1, targetLength, maxLength, overlapChars));
            } else {
                out.add(merged);
            }
        }
        return out;
    }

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

    private List<String> merge(List<String> parts, int targetLength, int maxLength) {
        List<String> merged = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String part : parts) {
            if (current.length() > 0
                    && (current.length() >= targetLength
                        || current.length() + part.length() > maxLength)) {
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

    /** 最后手段：没有任何分隔符可用时按滑窗切分（参考项目 {@code step = max(1, maxChars - overlapChars)}） */
    private List<String> slidingWindowSplit(String text, int maxLength, int overlapChars) {
        List<String> pieces = new ArrayList<>();
        int start = 0;
        int step = Math.max(1, maxLength - Math.max(0, overlapChars));
        while (start < text.length()) {
            int end = Math.min(text.length(), start + maxLength);
            pieces.add(text.substring(start, end));
            if (end >= text.length()) {
                break;
            }
            start += step;
        }
        return pieces;
    }

    // ---------- 收尾 ----------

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

    private List<ChunkInput> renumber(List<ChunkInput> chunks) {
        List<ChunkInput> out = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            ChunkInput chunk = chunks.get(i);
            out.add(new ChunkInput(chunk.title(), chunk.content(), i + 1,
                    chunk.type(), chunk.parentId()));
        }
        return out;
    }

    private record Piece(String title, String text, boolean table, LayoutBlock.BlockType type) {
    }

    public record ParentDraft(int seq, String title, String content, int childCount) {
    }

    public record SplitOutput(List<ParentDraft> parents, List<ChunkInput> chunks, List<Integer> chunkParentSeqs) {
    }
}
