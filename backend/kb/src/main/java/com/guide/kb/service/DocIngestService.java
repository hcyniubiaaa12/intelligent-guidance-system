package com.guide.kb.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.guide.auth.service.SysConfigService;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.common.model.LayoutBlock;
import com.guide.common.util.MinioUtil;
import com.guide.kb.dto.ChunkInput;
import com.guide.kb.entity.KbDoc;
import com.guide.kb.entity.KbParentBlock;
import com.guide.kb.parse.DocFormat;
import com.guide.kb.parse.HtmlLayoutParser;
import com.guide.kb.parse.LayoutParser;
import com.guide.kb.parse.ParseSession;
import com.guide.kb.parse.PlainTextLayoutParser;
import com.guide.kb.split.DocSplitter;
import com.guide.kb.split.SplitParams;
import com.guide.kb.split.SplitValidationException;
import com.guide.llm.client.DocParseException;
import com.guide.llm.client.DocParseModel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析与切分的编排（链路 B 的领域逻辑，回流合成 chunk 复用同一套切分）。
 *
 * <p>格式分流在这里落地：`pdf`/`docx`/`png` 走 DocumentMind（唯一路径，**不降级**）；
 * `txt`/`md` 原生读；`html` 走 Tika——**Tika 不得接 pdf/docx**，那条刚被否掉的降级路径
 * 会顺着依赖慢慢爬回来（依赖层面也做了限制：kb 只引了 Tika 的 html 模块）。
 *
 * <p>两段式编排留出的接口就是这三个方法：{@link #beginParse}（起手）、
 * {@link #loadBlocks}（取块，重启后重入也走它）、{@link #splitAndIndex}（切分入库）。
 * 线程池、任务表、轮询都在 async，这里不碰。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocIngestService {

    static final int INDEX_BATCH_SIZE = 20;

    /** 产出异常的判据：全文抽出不足这么多字，基本可以断定是解析没干活（扫描件/加密件） */
    private static final int MIN_USABLE_CHARS = 20;

    /** 单张内嵌 Base64 图片上传上限（防止异常大 HTML 撑爆内存） */
    private static final int MAX_INLINE_IMAGE_BYTES = 5 * 1024 * 1024;

    private static final Pattern MD_DATA_IMAGE = Pattern.compile(
            "!\\[([^\\]]*)\\]\\(data:(image/(png|jpeg|jpg|gif|webp));base64,([A-Za-z0-9+/=\\s]+)\\)");

    private final KbDocService kbDocService;
    private final DocSplitter docSplitter;
    private final ChunkIndexService chunkIndexService;
    private final PlainTextLayoutParser plainTextLayoutParser;
    private final HtmlLayoutParser htmlLayoutParser;
    private final DocParseModel docParseModel;
    private final MinioUtil minioUtil;
    private final SysConfigService sysConfigService;

    // ---------- 第一段：起手 ----------

    /**
     * 起手解析：外部格式只提交（拿到任务号就结束，不让线程池干等），本地格式直接解出来。
     */
    public ParseSession beginParse(String docId) {
        KbDoc doc = kbDocService.require(docId);
        DocFormat format = requireFormat(doc);
        if (!format.external()) {
            return new ParseSession.Parsed(parseLocally(doc, format));
        }
        InputStream in = minioUtil.download(doc.getFileUrl());
        try {
            String jobId = docParseModel.submit(in, DocFormat.baseName(doc.getFileUrl()), format.getExtension());
            return new ParseSession.Submitted(jobId);
        } finally {
            closeQuietly(in, docId);
        }
    }

    /**
     * 轮询外部解析进度。放在 kb 而不是让 async 直接调 llm：**问 DocumentMind 状态**属于
     * 解析这件事的领域知识（processing 是 0–100、success 是小写状态值这些都在这一层），
     * async 只管"什么时候问、问完怎么推进任务表"。
     */
    public DocParseModel.ParseStatus pollParse(String externalJobId) {
        return docParseModel.status(externalJobId);
    }

    // ---------- 第二段：取块 ----------

    /**
     * 取版面块。**外部格式必须带任务号**——重新解析要重新付费，所以宁可失败也不偷偷重来；
     * 本地格式反过来，重解一次不花钱，直接重来即可（这正是它能撑住"重启后接着跑"的原因）。
     */
    public List<LayoutBlock> loadBlocks(String docId, String externalJobId) {
        KbDoc doc = kbDocService.require(docId);
        DocFormat format = requireFormat(doc);
        List<LayoutBlock> blocks;
        if (format.external()) {
            if (!StringUtils.hasText(externalJobId)) {
                throw new DocParseException(DocParseException.Kind.DEPENDENCY,
                        "解析任务号丢失，无法取回解析结果，请重新处理", null);
            }
            blocks = docParseModel.fetchBlocks(externalJobId);
        } else {
            blocks = parseLocally(doc, format);
        }
        return requireUsableBlocks(blocks, doc, format);
    }

    // ---------- 第三段：切分 + 入库 ----------

    /**
     * 切分并分批入库。
     *
     * <p>两个回调分别对应两件**不同的事实**，不能合成一个：{@code onTotal} 是**切分的结果**
     * （切完才知道会有多少片），{@code onProgress} 是**已经写进去的**。
     * 进度要显示真实量，就不能拿推算出来的总数去凑一根连续的进度条。
     *
     * @param onTotal    切分完成、开始写入前回调一次：切片总数
     * @param onProgress 每批入库后回调：已写入的切片数
     * @param lockForWrite 在每批写事务内核对本次运行，已超时或被删除时立即中断
     * @return 切片总数
     */
    public int splitAndIndex(String docId, List<LayoutBlock> blocks, IntConsumer onTotal,
                             IntConsumer onProgress, Runnable lockForWrite) {
        KbDoc doc = kbDocService.require(docId);
        List<LayoutBlock> preparedBlocks = externalizeInlineImages(docId, blocks);
        SplitParams params = SplitParams.from(sysConfigService);
        DocSplitter.SplitOutput splitOutput = docSplitter.splitWithParents(preparedBlocks, params, doc.getTitle());
        List<ChunkInput> rawChunks = splitOutput.chunks();
        if (rawChunks.isEmpty()) {
            throw new SplitValidationException("切分结果为空：这份文档没有可用的文字内容，请检查原件");
        }
        onTotal.accept(rawChunks.size());
        List<ChunkInput> indexed = bindParentBlocks(docId, splitOutput, lockForWrite);
        int done = 0;
        for (int from = 0; from < indexed.size(); from += INDEX_BATCH_SIZE) {
            // 防线①**每批复查一次**：写入是分批的，中途被删的文档不能再往下写。
            // 只在起手查一次的话，删掉文档之后剩下的批照样写三处——那些切片在 MySQL 里活着、
            // 检索也命中，而文档行已经没了，页面上再也找不到它们，也没地方清理
            requireDocAlive(docId);
            List<ChunkInput> batch = indexed.subList(from, Math.min(from + INDEX_BATCH_SIZE, indexed.size()));
            chunkIndexService.indexChunks(docId, doc.getDeptId(), batch, lockForWrite);
            done += batch.size();
            onProgress.accept(done);
        }
        log.info("切分入库完成：docId={} 块 {} → 父块 {} 个 / 切片 {} 条（目标 {} 字 / 上限 {} 字 / 父块开关={}）",
                docId, blocks.size(), splitOutput.parents().size(), indexed.size(),
                params.targetLength(), params.maxLength(), params.parentEnabled());
        return indexed.size();
    }

    /** 先校验文档仍存在，再落库父块并将生成的主键绑定回对应子块 */
    private List<ChunkInput> bindParentBlocks(String docId, DocSplitter.SplitOutput splitOutput,
                                               Runnable lockForWrite) {
        List<DocSplitter.ParentDraft> parents = splitOutput.parents();
        List<ChunkInput> chunks = splitOutput.chunks();
        if (parents == null || parents.isEmpty()) {
            return chunks;
        }
        requireDocAlive(docId);
        Map<Integer, String> parentIdBySeq = new HashMap<>(parents.size());
        List<KbParentBlock> rows = new ArrayList<>(parents.size());
        for (DocSplitter.ParentDraft draft : parents) {
            String parentId = IdWorker.getIdStr();
            KbParentBlock entity = new KbParentBlock();
            entity.setId(parentId);
            entity.setDocId(docId);
            entity.setSeq(draft.seq());
            entity.setTitle(draft.title());
            entity.setContent(draft.content());
            entity.setChildCount(draft.childCount());
            rows.add(entity);
            parentIdBySeq.put(draft.seq(), parentId);
        }
        kbDocService.saveParentBlocks(rows, lockForWrite);
        List<Integer> parentSeqs = splitOutput.chunkParentSeqs();
        List<ChunkInput> bound = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            ChunkInput chunk = chunks.get(i);
            Integer parentSeq = i < parentSeqs.size() ? parentSeqs.get(i) : null;
            String parentId = parentSeq == null ? null : parentIdBySeq.get(parentSeq);
            bound.add(parentId == null ? chunk : chunk.withParentId(parentId));
        }
        return bound;
    }

    // ---------- 内部 ----------

    private List<LayoutBlock> parseLocally(KbDoc doc, DocFormat format) {
        LayoutParser parser = switch (format.getRoute()) {
            case TIKA -> htmlLayoutParser;
            case LOCAL_TEXT -> plainTextLayoutParser;
            // 外部格式不走这里：留个明确的分支，将来有人误加格式时会立刻炸在编译期/启动期
            case DOCMIND -> throw new IllegalStateException("外部解析格式不应走本地解析：" + format);
        };
        InputStream in = minioUtil.download(doc.getFileUrl());
        try {
            return parser.parse(in, DocFormat.baseName(doc.getFileUrl()));
        } finally {
            closeQuietly(in, doc.getId());
        }
    }

    /**
     * 关流失败只记一条日志：**不能把它变成一次假失败**——解析已经拿到了结果，
     * 因为关闭一个连接出错就把整份文档判 failed，管理员会拿着一条莫名其妙的失败原因
     * 去查原件，而原件什么毛病都没有。
     */
    private void closeQuietly(InputStream in, String docId) {
        try {
            in.close();
        } catch (IOException e) {
            log.warn("关闭原文流失败（不影响解析结果）：docId={} {}", docId, e.getMessage());
        }
    }

    /**
     * 产出校验（解析这一侧的）：拿到结果但不合格 → **retryable**，不是 done + 0 片。
     *
     * <p>人话里带数字判据（几页、多少字），它们是可行动的——管理员看一眼就知道该去检查原件。
     */
    private List<LayoutBlock> requireUsableBlocks(List<LayoutBlock> blocks, KbDoc doc, DocFormat format) {
        int chars = blocks.stream().mapToInt(b -> b.text() == null ? 0 : b.text().length()).sum();
        if (chars >= MIN_USABLE_CHARS) {
            return blocks;
        }
        int pages = blocks.stream().mapToInt(b -> b.pageNum() == null ? 0 : b.pageNum()).max().orElse(0);
        String scope = pages > 0 ? pages + " 页" : "该文档";
        String reason = "解析产出异常：" + scope + "仅抽出 " + chars + " 字，请检查原件";
        log.warn("解析产出异常：docId={} 格式={} 块数={} 字数={}", doc.getId(), format.getExtension(), blocks.size(), chars);
        throw new DocParseException(DocParseException.Kind.DEPENDENCY, reason, null);
    }

    /**
     * 把 HTML 中抽出的 {@code data:image/...;base64,...} 图片转存 MinIO，
     * 切片正文里只留短路径 {@code ![图注](/api/admin/kb/docs/{docId}/images/{idx}.{ext})}——
     * 避免动辄数百 KB 的 Base64 撑爆 MySQL、ES、pgvector 与 LLM 证据桶。
     */
    private List<LayoutBlock> externalizeInlineImages(String docId, List<LayoutBlock> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return blocks;
        }
        int seq = 0;
        List<LayoutBlock> out = null;
        for (int i = 0; i < blocks.size(); i++) {
            LayoutBlock block = blocks.get(i);
            if (block == null || (block.type() != LayoutBlock.BlockType.IMAGE
                    && block.type() != LayoutBlock.BlockType.FIGURE)) {
                if (out != null) {
                    out.add(block);
                }
                continue;
            }
            String md = block.markdown();
            if (!StringUtils.hasText(md)) {
                if (out != null) {
                    out.add(block);
                }
                continue;
            }
            Matcher matcher = MD_DATA_IMAGE.matcher(md);
            if (!matcher.find()) {
                if (out != null) {
                    out.add(block);
                }
                continue;
            }
            if (out == null) {
                out = new ArrayList<>(blocks.size());
                out.addAll(blocks.subList(0, i));
            }
            String alt = matcher.group(1).strip();
            String mime = matcher.group(2).toLowerCase(Locale.ROOT);
            String ext = "jpeg".equals(matcher.group(3).toLowerCase(Locale.ROOT)) ? "jpg"
                    : matcher.group(3).toLowerCase(Locale.ROOT);
            String base64 = matcher.group(4).replaceAll("\\s+", "");
            try {
                byte[] bytes = Base64.getDecoder().decode(base64);
                if (bytes.length == 0 || bytes.length > MAX_INLINE_IMAGE_BYTES) {
                    log.warn("内嵌图片体积异常已跳过上传：docId={} size={}", docId, bytes.length);
                    out.add(new LayoutBlock(block.type(), block.text(), null, block.pageNum(),
                            block.bbox(), block.numCol(), block.endPage(), block.endBbox()));
                    continue;
                }
                seq++;
                String fileName = seq + "." + ext;
                String objectKey = "kb/" + docId + "/images/" + fileName;
                requireDocAlive(docId);
                minioUtil.upload(objectKey, new ByteArrayInputStream(bytes), bytes.length, mime);
                String safeAlt = alt.isEmpty() ? "图片" : alt;
                String rewritten = "![" + safeAlt + "](/api/admin/kb/docs/" + docId + "/images/" + fileName + ")";
                out.add(new LayoutBlock(block.type(), block.text(), rewritten, block.pageNum(),
                        block.bbox(), block.numCol(), block.endPage(), block.endBbox()));
            } catch (IllegalArgumentException e) {
                log.warn("内嵌图片 Base64 解码失败已退回纯图注：docId={} {}", docId, e.getMessage());
                out.add(new LayoutBlock(block.type(), block.text(), null, block.pageNum(),
                        block.bbox(), block.numCol(), block.endPage(), block.endBbox()));
            }
        }
        if (out != null && seq > 0) {
            log.info("HTML 内嵌图片已转存 MinIO：docId={} 共 {} 张", docId, seq);
        }
        return out == null ? blocks : out;
    }

    /** 防线①：处理中被删的文档不再写向量与 ES（写入分批进行，所以每批都要问一次） */
    private void requireDocAlive(String docId) {
        if (!kbDocService.exists(docId)) {
            throw new BizException(ErrorCode.DOC_NOT_FOUND.getCode(), "文档已删除");
        }
    }

    private DocFormat requireFormat(KbDoc doc) {
        DocFormat format = DocFormat.fromFileName(doc.getFileUrl());
        if (format == null) {
            // 上传时就该拦下的（白名单），走到这里说明库里的数据被改过或迁移过
            throw new DocParseException(DocParseException.Kind.INPUT, DocFormat.unsupportedMessage(), null);
        }
        return format;
    }

}
