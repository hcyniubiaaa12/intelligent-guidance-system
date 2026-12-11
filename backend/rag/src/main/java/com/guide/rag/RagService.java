package com.guide.rag;

import com.guide.common.config.PromptProperties;
import com.guide.common.exception.BizException;
import com.guide.common.model.ChunkHit;
import com.guide.common.model.MemoryHit;
import com.guide.common.port.MemoryRecallPort;
import com.guide.common.util.EsChunkUtil;
import com.guide.common.util.PgVectorUtil;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.llm.client.EmbeddingModel;
import com.guide.llm.client.RerankModel;
import com.guide.rag.dto.ParentContextHit;
import com.guide.rag.dto.RagContext;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.dto.RagTurn;
import com.guide.rag.spi.ChunkTextProvider;
import com.guide.rag.support.PromptBuilder;
import com.guide.rag.support.RrfFuser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * RAG 检索层（技术核心）：查询改写 → 两路召回（主诉向量 + 主诉关键词）→ RRF 融合 → 精排 → Prompt 拼装。
 * 不感知业务状态（会话、用户）——科室范围、轮次约束与健康档案文本均由入参给定。
 * 降级策略：ES 不可用退化为向量单路；精排失败退化为 RRF 顺序；改写失败退回原查询。
 * 唯一不可降级的是 embedding——没有查询向量就没有召回，直接抛出由上层转 SSE error。
 *
 * <p>健康档案已退出检索层：它只经 {@code profileText} 进生成提示词，
 * 不产生召回通道，也没有排序话语权。检索固定两路，档案若被重新塞回来会先让
 * {@code RagServiceTest} 的调用次数断言变红。
 */
@Slf4j
@Service
public class RagService {

    /** 最近历史参与改写的条数上限（控制 token 与延迟） */
    private static final int REWRITE_HISTORY_LIMIT = 6;
    private static final int REWRITE_MAX_CHARS = 80;
    /** 第 2/3 层父块上下文保留上限（默认 Top-3，仅作背景上下文，不占引用注号） */
    private static final int DEFAULT_MAX_PARENT_CONTEXTS = 3;

    private final EmbeddingModel embeddingModel;
    private final RerankModel rerankModel;
    private final ChatModel chatModel;
    private final PgVectorUtil pgVectorUtil;
    private final EsChunkUtil esChunkUtil;
    private final ChunkTextProvider chunkTextProvider;
    private final PromptBuilder promptBuilder;
    private final PromptProperties prompts;

    public RagService(EmbeddingModel embeddingModel, RerankModel rerankModel, ChatModel chatModel,
                      PgVectorUtil pgVectorUtil, EsChunkUtil esChunkUtil,
                      ChunkTextProvider chunkTextProvider, PromptBuilder promptBuilder,
                      PromptProperties prompts) {
        this.embeddingModel = embeddingModel;
        this.rerankModel = rerankModel;
        this.chatModel = chatModel;
        this.pgVectorUtil = pgVectorUtil;
        this.esChunkUtil = esChunkUtil;
        this.chunkTextProvider = chunkTextProvider;
        this.promptBuilder = promptBuilder;
        this.prompts = prompts;
    }

    /**
     * 检索：产出送入 Prompt 的精排片段与证据素材。
     * 各阶段打 INFO 日志（召回条数与最高分、融合候选、精排结果与耗时），
     * 逐条明细走 DEBUG——检索质量要靠这些数据才观测得到。
     */
    public RagContext retrieve(RagRequest request) {
        long start = System.currentTimeMillis();
        log.info("检索开始：多轮={} topK={} topN={}｜输入={}", request.multiTurn(), request.topK(), request.topN(),
                abbreviate(request.query(), 60));

        String query = rewriteQuery(request);
        if (!query.equals(request.query())) {
            log.info("查询改写：{} → {}", abbreviate(request.query(), 40), abbreviate(query, 40));
        }

        long embedStart = System.currentTimeMillis();
        float[] queryVector = embeddingModel.embed(query);
        long embedMs = System.currentTimeMillis() - embedStart;

        // 记忆召回复用**已算好的 query 向量**（端口签名就是为此设计的）：不额外 embedding，
        // 也仍然不知道 userId。记忆是旁路——端口异常只 WARN，检索照常往下走。
        List<MemoryHit> memoryHits = recallMemory(request.memoryRecallPort(), query, queryVector);
        // 实际注入的记忆段文本在这里定稿：prompt 与证据快照都写这一份，不各自再拼一遍。
        // 即使没有命中也要算（偏好段可能仍会注入）；快照只在有背景命中时才落 memory 节点。
        String memoryText = promptBuilder.memoryBlock(request, memoryHits);

        long recallStart = System.currentTimeMillis();
        List<ChunkHit> vectorHits = pgVectorUtil.searchChunks(queryVector, request.topK());
        List<ChunkHit> esHits = esChunkUtil.searchChunks(query, request.topK());
        long recallMs = System.currentTimeMillis() - recallStart;
        log.info("双路召回：向量 {} 条{}｜关键词 {} 条{}｜embedding {} ms 召回 {} ms",
                vectorHits.size(), topScore(vectorHits), esHits.size(), topScore(esHits), embedMs, recallMs);
        log.debug("向量路明细：{}", hitSummary(vectorHits));
        log.debug("关键词路明细：{}", hitSummary(esHits));

        // 排名列表固定两路：主诉向量 + 主诉关键词；RrfFuser 吃「一个排名列表的列表」
        List<List<ChunkHit>> rankedLists = new ArrayList<>(2);
        rankedLists.add(vectorHits);
        rankedLists.add(esHits);

        List<RrfFuser.FusedHit> fusedHits = RrfFuser.fuseWithChannels(rankedLists, RrfFuser.DEFAULT_K);
        List<FilledChild> filled = fillTexts(fusedHits);
        if (filled.isEmpty()) {
            log.info("检索结束：无命中（检查知识库是否有切片 / 索引是否建好）｜总耗时 {} ms",
                    System.currentTimeMillis() - start);
            return new RagContext(request.query(), query, List.of(), vectorHits.size(), esHits.size(),
                    memoryHits, memoryText, query, request.memoryThreshold(), List.of());
        }
        List<ChunkHit> fused = filled.stream().map(FilledChild::chunk).toList();
        log.info("RRF 融合：{} 个排名列表 → 候选 {} 条（主诉双路同时命中 {} 条）｜Top3 {}",
                rankedLists.size(), fused.size(), bothPathCount(vectorHits, esHits), rrfSummary(fused, 3));

        // 第 2 层（Rerank 之前）：仅当请求启用父块背景时，基于 RRF 融合后的有效子块按 parentId 提权聚合算分，
        // 确保高相关父块在支撑子块被精排裁掉前拉出分差；**只有子块送入精排**。
        List<ParentCandidate> parentCandidates = request.includeParentContexts()
                ? elevateParentCandidates(filled)
                : List.of();

        long rerankStart = System.currentTimeMillis();
        // 精排 query 只来自主诉改写串——这是「推荐科室只由主诉决定」在检索层的结构性保证。
        // 档案等其它上下文没有召回通道，自然也无法把「与主诉无关」的切片送进前 N。
        List<ChunkHit> chunks = rerank(query, fused, request.topN());
        long rerankMs = System.currentTimeMillis() - rerankStart;

        // 第 3 层：精排后执行子父内容冗余过滤（跳过单子块、全覆盖、同文父块）后取 Top-M
        List<ParentContextHit> parentContexts = request.includeParentContexts()
                ? selectNonRedundantParents(parentCandidates, filled, chunks)
                : List.of();
        if (!request.includeParentContexts()) {
            log.info("父块提权已按开关关闭：仅返回精排子块");
        } else if (!parentCandidates.isEmpty()) {
            log.info("父块提权：候选 {} 个 → 冗余过滤后入选 {} 个", parentCandidates.size(), parentContexts.size());
        }

        log.info("精排完成：{} 条候选 → Top{}｜精排 {} ms｜检索总耗时 {} ms",
                fused.size(), chunks.size(), rerankMs, System.currentTimeMillis() - start);
        for (int i = 0; i < chunks.size(); i++) {
            ChunkHit hit = chunks.get(i);
            log.info("  精排 #{} score={} chunkId={} 《{}》", i + 1, format(hit.score()), hit.chunkId(), hit.title());
            log.debug("  精排 #{} 正文：{}", i + 1, abbreviate(hit.content(), 200));
        }
        return new RagContext(request.query(), query, chunks, vectorHits.size(), esHits.size(),
                memoryHits, memoryText, query, request.memoryThreshold(), parentContexts);
    }

    /**
     * 稳定背景召回（可选）。端口由 chat 按「用户 + 会话」构造，rag 只把 query 与**已算好的向量**交给它。
     * 返回 null / 空 / 抛异常一律按「无命中」处理——记忆是增强，不是检索的前置条件。
     */
    private List<MemoryHit> recallMemory(MemoryRecallPort port, String query, float[] queryVector) {
        if (port == null) {
            return List.of();
        }
        try {
            List<MemoryHit> hits = port.recall(query, queryVector);
            if (hits == null || hits.isEmpty()) {
                return List.of();
            }
            log.info("记忆召回：{} 条命中｜最高分 {}", hits.size(), format(hits.get(0).score()));
            return hits;
        } catch (RuntimeException e) {
            log.warn("记忆召回失败，本轮按无命中处理（不影响检索主流程）：{}", e.getMessage());
            return List.of();
        }
    }

    /** 召回最高分：向量路是余弦相似度，关键词路是 BM25 分（量纲不同，只作观测） */
    private String topScore(List<ChunkHit> hits) {
        return hits.isEmpty() ? "（空）" : "（最高 " + format(hits.get(0).score()) + "）";
    }

    private String hitSummary(List<ChunkHit> hits) {
        return hits.stream()
                .map(hit -> format(hit.score()) + "#" + hit.chunkId())
                .collect(Collectors.joining(" "));
    }

    private String rrfSummary(List<ChunkHit> fused, int limit) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(limit, fused.size()); i++) {
            ChunkHit hit = fused.get(i);
            sb.append('[').append(i + 1).append(']').append(format(hit.score()))
                    .append('#').append(abbreviate(hit.title(), 24)).append(' ');
        }
        return sb.toString().trim();
    }

    private long bothPathCount(List<ChunkHit> vectorHits, List<ChunkHit> esHits) {
        Set<String> esIds = esHits.stream().map(ChunkHit::chunkId).collect(Collectors.toSet());
        return vectorHits.stream().filter(hit -> esIds.contains(hit.chunkId())).count();
    }

    private String format(double score) {
        return String.format("%.4f", score);
    }

    private String abbreviate(String text, int max) {
        if (text == null) {
            return "";
        }
        String flat = text.replaceAll("\\s+", " ");
        return flat.length() > max ? flat.substring(0, max) + "…" : flat;
    }

    /**
     * 回填切片正文与所属父块 id（MySQL 事实源）。向量路只回 id，正文必须现取；
     * 顺带丢弃「向量在库、元数据已删」的脏命中，保证 Prompt 里的片段与父块提权都基于有效切片。
     */
    private List<FilledChild> fillTexts(List<RrfFuser.FusedHit> fused) {
        if (fused.isEmpty()) {
            return List.of();
        }
        Set<String> chunkIds = fused.stream().map(fh -> fh.hit().chunkId()).collect(Collectors.toSet());
        Map<String, ChunkTextProvider.ChunkText> texts = chunkTextProvider.loadTexts(chunkIds);
        List<FilledChild> filled = new ArrayList<>(fused.size());
        for (RrfFuser.FusedHit fh : fused) {
            ChunkHit hit = fh.hit();
            ChunkTextProvider.ChunkText text = texts.get(hit.chunkId());
            if (text != null) {
                ChunkHit populated = new ChunkHit(hit.chunkId(), hit.deptId(), text.title(), text.content(), hit.score());
                filled.add(new FilledChild(populated, text.parentId(), fh.channelMask()));
            } else {
                log.warn("命中片段在 MySQL 已不存在，已丢弃：chunkId={}", hit.chunkId());
            }
        }
        return filled;
    }

    /**
     * 第 2 层：Rerank 之前按 {@code parentId} 对 RRF 有效子块聚合提权，
     * 公式：{@code bestChildScore * (1 + min(0.36, (hitChildCount - 1) * 0.12) + (bothChannels ? 0.10 : 0))}。
     */
    private List<ParentCandidate> elevateParentCandidates(List<FilledChild> filled) {
        Map<String, ParentAccumulator> grouped = new LinkedHashMap<>();
        for (FilledChild item : filled) {
            String parentId = item.parentId();
            if (parentId == null || parentId.isBlank()) {
                continue;
            }
            grouped.computeIfAbsent(parentId, ParentAccumulator::new)
                    .record(item.chunk().score(), item.channelMask());
        }
        if (grouped.isEmpty()) {
            return List.of();
        }
        List<ParentCandidate> candidates = new ArrayList<>(grouped.size());
        for (ParentAccumulator acc : grouped.values()) {
            candidates.add(acc.toCandidate());
        }
        candidates.sort(Comparator.comparingDouble(ParentCandidate::score).reversed());
        return candidates;
    }

    /**
     * 第 3 层：精排产出子块 Top-N 后做子父内容冗余过滤（跳过单子块、全覆盖、同文父块），取 Top-M。
     */
    private List<ParentContextHit> selectNonRedundantParents(List<ParentCandidate> candidates,
                                                             List<FilledChild> filled,
                                                             List<ChunkHit> selectedChildren) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<String> parentIds = candidates.stream().map(ParentCandidate::parentId).toList();
        Map<String, ChunkTextProvider.ParentBlockText> parentTexts = chunkTextProvider.loadParentTexts(parentIds);
        if (parentTexts == null || parentTexts.isEmpty()) {
            return List.of();
        }

        Map<String, String> parentIdByChunkId = new HashMap<>();
        for (FilledChild item : filled) {
            if (item.parentId() != null && !item.parentId().isBlank()) {
                parentIdByChunkId.put(item.chunk().chunkId(), item.parentId());
            }
        }
        Map<String, Integer> selectedCountByParent = new HashMap<>();
        Set<String> selectedNormalizedContents = new HashSet<>();
        for (ChunkHit selected : selectedChildren) {
            String normalized = normalizeForRedundancy(selected.content());
            if (!normalized.isEmpty()) {
                selectedNormalizedContents.add(normalized);
            }
            String pid = parentIdByChunkId.get(selected.chunkId());
            if (pid != null) {
                selectedCountByParent.merge(pid, 1, Integer::sum);
            }
        }

        List<ParentContextHit> result = new ArrayList<>(DEFAULT_MAX_PARENT_CONTEXTS);
        for (ParentCandidate candidate : candidates) {
            ChunkTextProvider.ParentBlockText text = parentTexts.get(candidate.parentId());
            if (text == null || text.content() == null || text.content().isBlank()) {
                continue;
            }
            if (text.childCount() <= 1) {
                continue;
            }
            if (selectedCountByParent.getOrDefault(candidate.parentId(), 0) >= text.childCount()) {
                continue;
            }
            if (selectedNormalizedContents.contains(normalizeForRedundancy(text.content()))) {
                continue;
            }
            result.add(new ParentContextHit(text.parentId(), text.docId(), text.title(), text.content(),
                    candidate.score(), candidate.hitChildCount(), text.childCount()));
            if (result.size() >= DEFAULT_MAX_PARENT_CONTEXTS) {
                break;
            }
        }
        return List.copyOf(result);
    }

    private static String normalizeForRedundancy(String text) {
        return text == null ? "" : text.strip();
    }

    private record FilledChild(ChunkHit chunk, String parentId, int channelMask) {
    }

    private record ParentCandidate(String parentId, double score, int hitChildCount) {
    }

    private static final class ParentAccumulator {
        private final String parentId;
        private double bestChildScore;
        private int hitChildCount;
        private int combinedChannelMask;

        private ParentAccumulator(String parentId) {
            this.parentId = parentId;
        }

        private void record(double childScore, int channelMask) {
            if (hitChildCount == 0 || childScore > bestChildScore) {
                bestChildScore = childScore;
            }
            hitChildCount++;
            combinedChannelMask |= channelMask;
        }

        private ParentCandidate toCandidate() {
            boolean bothChannels = Integer.bitCount(combinedChannelMask) >= 2;
            double bonus = Math.min(0.36, (hitChildCount - 1) * 0.12) + (bothChannels ? 0.10 : 0.0);
            return new ParentCandidate(parentId, bestChildScore * (1.0 + bonus), hitChildCount);
        }
    }

    /**
     * 流式生成：拼 Prompt（知识片段 + 历史 + 本轮输入）后调模型逐段回调。
     * 这是 chat 侧唯一的生成入口——chat 不直连 LLM，只经 rag → llm（见 CLAUDE.md 依赖规范）。
     *
     * @return 拼接后的完整输出（含结论 JSON 部分，由 {@link AnswerParser} 解析）
     */
    public String streamAnswer(RagRequest request, RagContext context, Consumer<String> onDelta) {
        List<ChatMsg> messages = promptBuilder.build(request, context);
        if (log.isDebugEnabled()) {
            log.debug("Prompt 组装：system {} 字｜历史 {} 条｜知识片段 {} 条｜本轮输入 {} 字",
                    messages.get(0).content().length(), request.history().size(), context.chunks().size(),
                    request.query().length());
        }
        return chatModel.chatStream(messages, onDelta);
    }

    /**
     * 查询改写：多轮对话时把「它/还有/那个」等指代还原为独立可检索的查询。
     * 失败（模型不可用）不阻断主流程，退回患者原话。
     */
    private String rewriteQuery(RagRequest request) {
        if (!request.multiTurn()) {
            return request.query();
        }
        try {
            StringBuilder dialogue = new StringBuilder();
            List<RagTurn> history = request.history();
            int from = Math.max(0, history.size() - REWRITE_HISTORY_LIMIT);
            for (RagTurn msg : history.subList(from, history.size())) {
                dialogue.append("assistant".equals(msg.role()) ? "助手：" : "患者：")
                        .append(msg.content()).append('\n');
            }
            dialogue.append("患者：").append(request.query());

            // 提示词来自 prompts.yml（rewrite.system / rewrite.user-template）
            String rewritten = chatModel.chat(List.of(
                    ChatMsg.system(prompts.getRewrite().getSystem()),
                    ChatMsg.user(PromptProperties.render(prompts.getRewrite().getUserTemplate(),
                            PromptProperties.PLACEHOLDER_DIALOGUE, dialogue.toString()))));
            String cleaned = cleanup(rewritten);
            if (!StringUtils.hasText(cleaned)) {
                return request.query();
            }
            log.debug("查询改写：{} → {}", request.query(), cleaned);
            return cleaned;
        } catch (BizException e) {
            log.warn("查询改写失败，使用患者原话检索：{}", e.getMessage());
            return request.query();
        }
    }

    /** 清理改写结果：去引号/换行/前缀说明，超长截断 */
    private String cleanup(String rewritten) {
        if (!StringUtils.hasText(rewritten)) {
            return "";
        }
        String cleaned = rewritten.trim()
                .replaceAll("^[\"'「『]|[\"'」』]$", "")
                .replaceAll("^(改写后|改写结果|查询)[:：]", "")
                .replaceAll("\\s+", " ")
                .trim();
        return cleaned.length() > REWRITE_MAX_CHARS ? cleaned.substring(0, REWRITE_MAX_CHARS) : cleaned;
    }

    /** 精排 Top-N；失败退化为 RRF 顺序，保证导诊不中断 */
    private List<ChunkHit> rerank(String query, List<ChunkHit> fused, int topN) {
        List<String> documents = fused.stream()
                .map(hit -> (hit.title() == null ? "" : hit.title() + "。") + hit.content())
                .toList();
        try {
            List<RerankModel.RerankHit> hits = rerankModel.rerank(query, documents, topN);
            List<ChunkHit> ranked = hits.stream()
                    .filter(hit -> hit.index() >= 0 && hit.index() < fused.size())
                    .map(hit -> withScore(fused.get(hit.index()), hit.score()))
                    .toList();
            return ranked.isEmpty() ? fused.stream().limit(topN).toList() : ranked;
        } catch (BizException e) {
            log.warn("精排失败，退化为 RRF 融合顺序——注意此后片段分数是 RRF 分（量级 ~0.01，"
                    + "不是 0–1 相关度），Prompt 里的「相关度」与证据快照的 score 含义随之变化：{}", e.getMessage());
            return fused.stream().limit(topN).toList();
        }
    }

    private ChunkHit withScore(ChunkHit hit, double score) {
        return new ChunkHit(hit.chunkId(), hit.deptId(), hit.title(), hit.content(), score);
    }
}
