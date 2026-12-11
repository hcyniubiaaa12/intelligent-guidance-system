package com.guide.chat.support;

import com.guide.chat.tool.RagSearchResult;
import com.guide.common.model.ChunkHit;
import com.guide.common.model.MemoryHit;
import com.guide.rag.dto.RagContext;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 当前轮证据预算（只约束本轮新检索，历史轮不计入）。
 *
 * <p>采用**双独立预算桶**：
 * <ul>
 *   <li>子块证据 + 长期背景记忆主预算（默认 5,000 Token）：每次最多纳入 5 条子块、跨调用按 {@code chunkId} 去重、
 *       超限时只在尾部截断并置位 {@code truncated}，统一分配 {@code 注1..注N}，且全量未截断进 {@code rawChunks}
 *       供健康档案硬警报扫描；</li>
 *   <li>父块背景上下文独立预算（默认 8,000 Token）：跨调用按 {@code parentId} 独立去重、仅作背景理解不占注号；
 *       超限时仅截断父块本身并置位 {@code parentTruncated}，**绝不置位主 {@code truncated}**，避免阻断后续子块检索。</li>
 * </ul>
 *
 * <p>token 估算没有引入分词器依赖：中文（CJK）按 1 token，其余按 4 字符 ≈ 1 token。
 * 它是**确定性口径**，只用于预算取舍，不用于计费。
 *
 * <p>本类不感知会话/用户；rag 仍只吃 {@link RagContext}。
 */
public final class EvidenceBudget {

    /** 截断提示：一字不改，评测与测试都按它判别 */
    public static final String TRUNCATION_MARKER = "……（后续证据因上下文预算已裁剪）";

    /** 父块背景预算触顶截断提示语；与主预算严格隔离 */
    public static final String PARENT_TRUNCATION_MARKER = "……（后续背景上下文因预算已裁剪）";

    /** 父块背景预算默认上限（与主子块预算物理隔离） */
    public static final int DEFAULT_PARENT_TOKEN_BUDGET = 8000;

    /** Agent 工具消息中给模型的父块角色声明 */
    public static final String PARENT_CONTEXT_NOTICE =
            "以下背景上下文仅助理解，不占引用注号，不可写入 cites";

    /** 单次工具调用最多纳入的片段数 */
    public static final int MAX_HITS_PER_CALL = 5;

    private final int tokenBudget;
    private final int parentTokenBudget;
    private final List<Entry> entries = new ArrayList<>();
    /** 本轮召回的未截断片段（按 chunkId 去重）：只服务档案硬警报检测，不进模型上下文、不进注号 */
    private final List<ChunkHit> rawChunks = new ArrayList<>();
    private final List<MemoryHit> memoryHits = new ArrayList<>();
    private final List<ParentEntry> parentEntries = new ArrayList<>();
    private final Set<String> seenChunkIds = new HashSet<>();
    private final Set<String> seenRawChunkIds = new HashSet<>();
    private final Set<String> seenMemoryIds = new HashSet<>();
    private final Set<String> seenParentIds = new HashSet<>();
    private int usedTokens;
    private int usedParentTokens;
    private boolean truncated;
    private boolean parentTruncated;
    private String lastQuery;

    public EvidenceBudget(int tokenBudget) {
        this(tokenBudget, DEFAULT_PARENT_TOKEN_BUDGET);
    }

    public EvidenceBudget(int tokenBudget, int parentTokenBudget) {
        this.tokenBudget = Math.max(1, tokenBudget);
        this.parentTokenBudget = Math.max(1, parentTokenBudget);
    }

    /**
     * 纳入一次 rag_search 的结果，返回**本次调用**给模型看的渲染视图。
     *
     * @param result 工具结构化结果（完整内容；本方法负责去重/编号/截断）
     */
    public CallView add(RagSearchResult result) {
        lastQuery = result.query();
        // 先收录全部未截断片段供档案硬警报扫描：即使尾部片段因 7k 预算被裁掉，
        // 过敏 / 用药 / 手术冲突也不该被静默漏报（不改变模型上下文与注号口径）。
        int rawCount = 0;
        for (RagSearchResult.RagHit hit : result.hits()) {
            if (rawCount >= MAX_HITS_PER_CALL) {
                break;
            }
            rawCount++;
            if (hit.chunkId() == null || seenRawChunkIds.add(hit.chunkId())) {
                rawChunks.add(new ChunkHit(hit.chunkId(), hit.deptId(), hit.title(), hit.content(), hit.score()));
            }
        }
        List<RenderedHit> renderedHits = new ArrayList<>();
        int addedThisCall = 0;
        for (RagSearchResult.RagHit hit : result.hits()) {
            if (truncated || addedThisCall >= MAX_HITS_PER_CALL) {
                break;
            }
            if (hit.chunkId() != null && !seenChunkIds.add(hit.chunkId())) {
                // 跨调用去重：同一个片段只纳一次，重复的不再占预算、不再给注号
                continue;
            }
            int no = entries.size() + 1;
            String prefix = "注" + no + "（相关度 " + String.format("%.2f", hit.score()) + "）"
                    + (hit.title() == null || hit.title().isBlank() ? "" : "《" + hit.title() + "》") + "：";
            int fullTokens = estimateTokens(prefix + hit.content());
            int remaining = tokenBudget - usedTokens;
            if (fullTokens <= remaining) {
                addEntry(no, hit, hit.content(), fullTokens);
                renderedHits.add(new RenderedHit(no, hit.chunkId(), hit.title(), hit.score(),
                        prefix + hit.content()));
                addedThisCall++;
                continue;
            }
            // 超出：在本条尾部截断，追加固定提示；后续条目作为尾部整体不再纳入
            int contentBudget = remaining - estimateTokens(prefix) - estimateTokens(TRUNCATION_MARKER);
            String cut = contentBudget > 0 ? truncateToTokens(hit.content(), contentBudget) : "";
            String truncatedContent = cut + TRUNCATION_MARKER;
            int used = Math.max(0, remaining);
            addEntry(no, hit, truncatedContent, used);
            renderedHits.add(new RenderedHit(no, hit.chunkId(), hit.title(), hit.score(),
                    prefix + truncatedContent));
            truncated = true;
            addedThisCall++;
        }

        List<String> renderedMemory = new ArrayList<>();
        for (RagSearchResult.MemoryItem item : result.memory()) {
            if (truncated) {
                break;
            }
            String key = item.id() != null && !item.id().isBlank() ? item.id() : item.value();
            if (key == null || !seenMemoryIds.add(key)) {
                continue;
            }
            String line = "- 患者长期背景：" + item.value();
            int tokens = estimateTokens(line);
            int remaining = tokenBudget - usedTokens;
            if (tokens <= remaining) {
                usedTokens += tokens;
                memoryHits.add(new MemoryHit(item.id(), item.type(), item.key(), item.value(),
                        item.score(), null, null));
                renderedMemory.add(item.value());
                continue;
            }
            if (!truncated) {
                int contentBudget = remaining - estimateTokens("- 患者长期背景：")
                        - estimateTokens(TRUNCATION_MARKER);
                String cut = contentBudget > 0 ? truncateToTokens(item.value(), contentBudget) : "";
                String value = cut + TRUNCATION_MARKER;
                usedTokens = Math.max(usedTokens, tokenBudget);
                memoryHits.add(new MemoryHit(item.id(), item.type(), item.key(), value,
                        item.score(), null, null));
                renderedMemory.add(value);
                truncated = true;
            }
        }

        // 第 4 层（父块独立桶）：按 parentId 跨调用去重、独立吃 8k 父块预算；
        // 超限只截断父块本身（parentTruncated），绝不触碰主预算 truncated。
        List<RenderedParent> renderedParents = new ArrayList<>();
        for (RagSearchResult.ParentContextItem parent : result.parentContexts()) {
            if (parentTruncated) {
                break;
            }
            if (parent == null || parent.content() == null || parent.content().isBlank()) {
                continue;
            }
            String dedupKey = parentDedupKey(parent.parentId(), parent.title(), parent.content());
            if (!seenParentIds.add(dedupKey)) {
                continue;
            }
            String header = (parent.title() == null || parent.title().isBlank())
                    ? "" : "《" + parent.title().strip() + "》：";
            String body = parent.content();
            int fullTokens = estimateTokens(header + body);
            int remaining = parentTokenBudget - usedParentTokens;
            if (fullTokens <= remaining) {
                usedParentTokens += fullTokens;
                parentEntries.add(new ParentEntry(parent.parentId(), parent.docId(), parent.title(),
                        parent.score(), body));
                renderedParents.add(new RenderedParent(parent.parentId(), parent.title(), body));
                continue;
            }
            int contentBudget = remaining - estimateTokens(header) - estimateTokens(PARENT_TRUNCATION_MARKER);
            String cut = contentBudget > 0 ? truncateToTokens(body, contentBudget) : "";
            String truncatedBody = cut + PARENT_TRUNCATION_MARKER;
            usedParentTokens = Math.max(usedParentTokens, parentTokenBudget);
            parentEntries.add(new ParentEntry(parent.parentId(), parent.docId(), parent.title(),
                    parent.score(), truncatedBody));
            renderedParents.add(new RenderedParent(parent.parentId(), parent.title(), truncatedBody));
            parentTruncated = true;
        }
        return new CallView(result.query(), renderedHits, renderedMemory, truncated,
                renderedParents, parentTruncated);
    }

    private void addEntry(int no, RagSearchResult.RagHit hit, String content, int tokens) {
        entries.add(new Entry(no, hit.chunkId(), hit.deptId(), hit.title(), hit.score(), content));
        usedTokens += tokens;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public boolean isTruncated() {
        return truncated;
    }

    public boolean isParentTruncated() {
        return parentTruncated;
    }

    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    public List<ParentEntry> parentEntries() {
        return List.copyOf(parentEntries);
    }

    /** 本轮全部召回片段的未截断原文（供档案硬警报检测，不进注号与证据快照 retrieved） */
    public List<ChunkHit> alertChunks() {
        return List.copyOf(rawChunks);
    }

    public List<MemoryHit> memoryHits() {
        return List.copyOf(memoryHits);
    }

    public String lastQuery() {
        return lastQuery;
    }

    /** 导出当前轮证据预算的完整可序列化快照（用于断点暂停后精确还原注号、父块背景与硬警报上下文） */
    public Snapshot snapshot() {
        return new Snapshot(List.copyOf(entries), List.copyOf(rawChunks), List.copyOf(memoryHits),
                usedTokens, truncated, lastQuery,
                List.copyOf(parentEntries), usedParentTokens, parentTruncated);
    }

    /** 从快照精确还原证据预算实例（兼容存量仅含前 6 字段的断点快照） */
    public static EvidenceBudget restore(Snapshot snapshot, int tokenBudget) {
        return restore(snapshot, tokenBudget, DEFAULT_PARENT_TOKEN_BUDGET);
    }

    /** 从快照精确还原双桶证据预算实例 */
    public static EvidenceBudget restore(Snapshot snapshot, int tokenBudget, int parentTokenBudget) {
        EvidenceBudget budget = new EvidenceBudget(tokenBudget, parentTokenBudget);
        if (snapshot == null) {
            return budget;
        }
        if (snapshot.entries() != null) {
            for (Entry entry : snapshot.entries()) {
                if (entry == null) {
                    continue;
                }
                budget.entries.add(entry);
                if (entry.chunkId() != null) {
                    budget.seenChunkIds.add(entry.chunkId());
                }
            }
        }
        if (snapshot.rawChunks() != null) {
            for (ChunkHit chunk : snapshot.rawChunks()) {
                if (chunk == null) {
                    continue;
                }
                budget.rawChunks.add(chunk);
                if (chunk.chunkId() != null) {
                    budget.seenRawChunkIds.add(chunk.chunkId());
                }
            }
        }
        if (snapshot.memoryHits() != null) {
            for (MemoryHit hit : snapshot.memoryHits()) {
                if (hit == null) {
                    continue;
                }
                budget.memoryHits.add(hit);
                String key = hit.id() != null && !hit.id().isBlank() ? hit.id() : hit.value();
                if (key != null) {
                    budget.seenMemoryIds.add(key);
                }
            }
        }
        if (snapshot.parentEntries() != null) {
            for (ParentEntry parent : snapshot.parentEntries()) {
                if (parent == null) {
                    continue;
                }
                budget.parentEntries.add(parent);
                budget.seenParentIds.add(parentDedupKey(parent.parentId(), parent.title(), parent.content()));
            }
        }
        budget.usedTokens = Math.max(0, snapshot.usedTokens());
        budget.truncated = snapshot.truncated();
        budget.lastQuery = snapshot.lastQuery();
        budget.usedParentTokens = Math.max(0, snapshot.usedParentTokens());
        budget.parentTruncated = snapshot.parentTruncated();
        return budget;
    }

    private static String parentDedupKey(String parentId, String title, String content) {
        return (parentId != null && !parentId.isBlank()) ? parentId : (title + "\u0000" + content);
    }

    /**
     * 组装最终结论用的 {@link RagContext}：顺序即注号顺序，供 cites 解析、证据快照与档案硬警报使用。
     *
     * @param originalQuery 本轮患者原文
     * @param memoryText    本轮实际注入的长期记忆段文本（偏好 + 背景；由 PromptBuilder 生成）
     */
    public RagContext toContext(String originalQuery, String memoryText, double memoryThreshold) {
        List<ChunkHit> chunks = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            chunks.add(new ChunkHit(entry.chunkId(), entry.deptId(), entry.title(), entry.content(),
                    entry.score()));
        }
        String query = lastQuery == null || lastQuery.isBlank() ? originalQuery : lastQuery;
        return new RagContext(originalQuery, query, chunks, 0, 0, memoryHits,
                memoryText == null ? "" : memoryText, lastQuery, memoryThreshold);
    }

    // —— token 估算（确定性口径：CJK≈1 token，其余≈4 字符/token） ——

    public static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (isCjk(cp)) {
                cjk++;
            } else {
                other++;
            }
            i += Character.charCount(cp);
        }
        return cjk + (other + 3) / 4;
    }

    /** 截到不超过 maxTokens 的最长前缀（尾部截断，不切 code point 中间） */
    public static String truncateToTokens(String text, int maxTokens) {
        if (text == null || text.isEmpty() || maxTokens <= 0) {
            return "";
        }
        int cjk = 0;
        int other = 0;
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int nextCjk = cjk + (isCjk(cp) ? 1 : 0);
            int nextOther = other + (isCjk(cp) ? 0 : 1);
            if (nextCjk + (nextOther + 3) / 4 > maxTokens) {
                break;
            }
            cjk = nextCjk;
            other = nextOther;
            i += Character.charCount(cp);
        }
        return text.substring(0, i);
    }

    private static boolean isCjk(int cp) {
        return (cp >= 0x4E00 && cp <= 0x9FFF)     // CJK 统一表意文字
                || (cp >= 0x3400 && cp <= 0x4DBF) // 扩展 A
                || (cp >= 0x3000 && cp <= 0x303F) // CJK 标点
                || (cp >= 0xFF00 && cp <= 0xFFEF); // 全角字符
    }

    /** 本轮已纳入的一条证据（注号、科室、原文） */
    public record Entry(int no, String chunkId, String deptId, String title, double score, String content) {
    }

    /** 本次调用给模型看的一条（content 已带注号前缀，可能已截断） */
    public record RenderedHit(int no, String chunkId, String title, double score, String content) {
    }

    /** 本轮已纳入的一条父块背景上下文（仅助理解，不占引用注号） */
    public record ParentEntry(String parentId, String docId, String title, double score, String content) {
    }

    /** 本次调用给模型看的一条父块背景 */
    public record RenderedParent(String parentId, String title, String content) {
    }

    /** 一次 rag_search 的渲染视图：写进 tool 消息，供模型阅读与引用 */
    public record CallView(String query, List<RenderedHit> hits, List<String> memory, boolean truncated,
                           List<RenderedParent> parentContexts, boolean parentTruncated) {
        public CallView(String query, List<RenderedHit> hits, List<String> memory, boolean truncated) {
            this(query, hits, memory, truncated, List.of(), false);
        }

        public CallView {
            parentContexts = parentContexts == null ? List.of() : List.copyOf(parentContexts);
        }
    }

    /** 当前轮证据预算快照：用于断点持久化与恢复（新增字段缺省时自动兼容存量 JSON） */
    public record Snapshot(
            List<Entry> entries,
            List<ChunkHit> rawChunks,
            List<MemoryHit> memoryHits,
            int usedTokens,
            boolean truncated,
            String lastQuery,
            List<ParentEntry> parentEntries,
            int usedParentTokens,
            boolean parentTruncated) {
        public Snapshot(List<Entry> entries, List<ChunkHit> rawChunks, List<MemoryHit> memoryHits,
                        int usedTokens, boolean truncated, String lastQuery) {
            this(entries, rawChunks, memoryHits, usedTokens, truncated, lastQuery, List.of(), 0, false);
        }
    }
}
