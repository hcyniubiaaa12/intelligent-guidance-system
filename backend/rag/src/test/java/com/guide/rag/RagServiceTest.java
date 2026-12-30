package com.guide.rag;

import com.guide.common.config.PromptProperties;
import com.guide.common.model.ChunkHit;
import com.guide.common.model.MemoryHit;
import com.guide.common.port.MemoryRecallPort;
import com.guide.common.util.EsChunkUtil;
import com.guide.common.util.PgVectorUtil;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.EmbeddingModel;
import com.guide.llm.client.RerankModel;
import com.guide.rag.dto.DeptOption;
import com.guide.rag.dto.ParentContextHit;
import com.guide.rag.dto.RagContext;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.spi.ChunkTextProvider;
import com.guide.rag.support.PromptBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 检索装配单测：检索固定是**两路召回**——主诉向量 + 主诉关键词，各取 topK 后进 RRF。
 *
 * <p>健康档案已退出检索层（本单据）：{@code RagRequest} 不再有档案召回串，
 * 因此这里钉住「一次 embedding、两路检索、精排只吃主诉串」。
 * 档案若被重新塞回检索层，这些用例会先红。
 *
 * <p>只断言**外部行为（发出的调用）**，不断言实现细节：mock 掉 embedding / 向量库 / 关键词库 / 精排，
 * 用调用次数与参数证明"只有两路"与"精排 query 是主诉"。
 */
class RagServiceTest {

    private static final String MAIN = "胸口闷";
    private static final int TOP_K = 5;

    private EmbeddingModel embeddingModel;
    private RerankModel rerankModel;
    private ChatModel chatModel;
    private PgVectorUtil pgVectorUtil;
    private EsChunkUtil esChunkUtil;
    private ChunkTextProvider chunkTextProvider;
    private RagService ragService;

    @BeforeEach
    void setUp() {
        embeddingModel = mock(EmbeddingModel.class);
        rerankModel = mock(RerankModel.class);
        chatModel = mock(ChatModel.class);
        pgVectorUtil = mock(PgVectorUtil.class);
        esChunkUtil = mock(EsChunkUtil.class);
        chunkTextProvider = mock(ChunkTextProvider.class);

        when(embeddingModel.embed(anyString())).thenReturn(new float[]{0.1f, 0.2f});
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of());
        when(esChunkUtil.searchChunks(anyString(), anyInt())).thenReturn(List.of());
        // 正文回填：召回命中的 id 都当作在库（正文由回填端口给，rag 不依赖业务库）
        when(chunkTextProvider.loadRetrievableTexts(any())).thenAnswer(invocation -> {
            Collection<String> ids = invocation.getArgument(0);
            if (ids == null) {
                return Map.of();
            }
            Map<String, ChunkTextProvider.ChunkText> texts = new HashMap<>();
            for (String id : ids) {
                texts.put(id, new ChunkTextProvider.ChunkText("标题" + id, "正文" + id));
            }
            return texts;
        });
        // 精排：把送来的候选全部按序返回（本测试关注"融合进了哪些片"，不关心重排顺序）
        when(rerankModel.rerank(anyString(), anyList(), anyInt())).thenAnswer(invocation -> {
            List<?> documents = invocation.getArgument(1);
            List<RerankModel.RerankHit> hits = new ArrayList<>();
            for (int i = 0; i < documents.size(); i++) {
                hits.add(new RerankModel.RerankHit(i, 1.0 - i * 0.01));
            }
            return hits;
        });

        PromptProperties prompts = mock(PromptProperties.class);
        PromptProperties.Rewrite rewrite = new PromptProperties.Rewrite();
        rewrite.setSystem("改写系统提示词");
        rewrite.setUserTemplate("{dialogue}");
        when(prompts.getRewrite()).thenReturn(rewrite);
        // PromptBuilder 用真的：记忆段文本由它生成，rag 只是把产出放进上下文（取证口径只有一处实现）
        ragService = new RagService(embeddingModel, rerankModel, chatModel, pgVectorUtil, esChunkUtil,
                chunkTextProvider, new PromptBuilder(prompts), prompts);
    }

    @Test
    @DisplayName("检索固定两路召回：向量路与关键词路各一条排名列表，全部进入融合")
    void retrievesExactlyTwoLists() {
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of(hit("v1")));
        when(esChunkUtil.searchChunks(anyString(), anyInt())).thenReturn(List.of(hit("e1")));

        RagContext context = ragService.retrieve(request(MAIN));

        assertThat(context.chunks()).extracting(ChunkHit::chunkId)
                .containsExactlyInAnyOrder("v1", "e1");
        verify(pgVectorUtil, times(1)).searchChunks(any(), eq(TOP_K));
        verify(esChunkUtil, times(1)).searchChunks(anyString(), eq(TOP_K));
    }

    @Test
    @DisplayName("只对主诉串向量化一次：不再有档案召回串的第二路 embedding")
    void embedsMainComplaintOnlyOnce() {
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of(hit("v1")));
        when(esChunkUtil.searchChunks(anyString(), anyInt())).thenReturn(List.of());

        ragService.retrieve(request(MAIN));

        ArgumentCaptor<String> embedTexts = ArgumentCaptor.forClass(String.class);
        verify(embeddingModel, times(1)).embed(embedTexts.capture());
        assertThat(embedTexts.getValue()).isEqualTo(MAIN);
    }

    @Test
    @DisplayName("精排的 query 是主诉串，未被档案污染（档案没有排序话语权）")
    void rerankQueryIsMainComplaint() {
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of(hit("v1")));
        when(esChunkUtil.searchChunks(anyString(), anyInt())).thenReturn(List.of(hit("e1")));

        ragService.retrieve(request(MAIN));

        ArgumentCaptor<String> rerankQuery = ArgumentCaptor.forClass(String.class);
        verify(rerankModel).rerank(rerankQuery.capture(), anyList(), anyInt());
        assertThat(rerankQuery.getValue()).isEqualTo(MAIN);
    }

    @Test
    @DisplayName("记忆端口拿到已算好的 query 向量：不额外 embedding、不改写检索 query")
    void memoryPortReceivesComputedVectorWithoutExtraEmbedding() {
        float[] vector = {0.7f, 0.8f};
        when(embeddingModel.embed(anyString())).thenReturn(vector);
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of(hit("v1")));
        AtomicReference<String> portQuery = new AtomicReference<>();
        AtomicReference<float[]> portVector = new AtomicReference<>();
        MemoryHit memory = new MemoryHit("m1", "background_health", "慢病", "2型糖尿病", 0.82, "我有糖尿病", null);
        MemoryRecallPort port = (query, queryVector) -> {
            portQuery.set(query);
            portVector.set(queryVector);
            return List.of(memory);
        };

        RagContext context = ragService.retrieve(request(MAIN, List.of("讲慢一点"), port));

        assertThat(context.memoryHits()).containsExactly(memory);
        assertThat(portQuery.get()).isEqualTo(MAIN);
        assertThat(portVector.get()).isSameAs(vector);
        // 记忆召回不得再调一次 embedding（首字延迟会直接变差）
        verify(embeddingModel, times(1)).embed(anyString());
    }

    @Test
    @DisplayName("多轮改写后：端口拿到的是**改写后**的 query（记忆与检索看同一段话）")
    void memoryPortUsesRewrittenQuery() {
        when(chatModel.chat(anyList())).thenReturn("胸闷 心慌");
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of());
        when(esChunkUtil.searchChunks(anyString(), anyInt())).thenReturn(List.of());
        AtomicReference<String> portQuery = new AtomicReference<>();
        MemoryRecallPort port = (query, queryVector) -> {
            portQuery.set(query);
            return List.of();
        };

        ragService.retrieve(request(MAIN, List.of(), port, true));

        assertThat(portQuery.get()).isEqualTo("胸闷 心慌");
    }

    @Test
    @DisplayName("端口异常不阻断检索：记忆是旁路，知识片段照常返回、命中按空处理")
    void memoryPortFailureDoesNotBreakRetrieval() {
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of(hit("v1")));
        MemoryRecallPort broken = (query, queryVector) -> {
            throw new IllegalStateException("memory down");
        };

        RagContext context = ragService.retrieve(request(MAIN, List.of(), broken));

        assertThat(context.chunks()).extracting(ChunkHit::chunkId).containsExactly("v1");
        assertThat(context.memoryHits()).isEmpty();
    }

    @Test
    @DisplayName("无知识片段提前返回时，记忆命中仍然放进上下文（两件事互不依赖）")
    void memoryHitsSurviveEmptyChunkPath() {
        MemoryHit memory = new MemoryHit("m1", "background_other", "作息", "长期夜班", 0.75, "我长期夜班", null);
        MemoryRecallPort port = (query, queryVector) -> List.of(memory);

        RagContext context = ragService.retrieve(request(MAIN, List.of(), port));

        assertThat(context.chunks()).isEmpty();
        assertThat(context.memoryHits()).containsExactly(memory);
    }

    @Test
    @DisplayName("可取证注入文本：上下文带实际记忆段、召回用串与阈值（快照直接写这三样）")
    void memoryTextQueryAndThresholdAreCaptured() {
        MemoryHit memory = new MemoryHit("m1", "background_health", "慢病", "2型糖尿病", 0.86, "我有糖尿病", null);
        MemoryRecallPort port = (query, queryVector) -> List.of(memory);
        // 显式传 0.82：快照里记的必须是本轮真正用的阈值，不是默认值
        RagRequest request = new RagRequest(MAIN, List.of(),
                List.of(new DeptOption("d1", "心血管内科", "诊治心脏与血管疾病。")),
                false, TOP_K, 3, null, List.of(), List.of(), port, 0.82);

        RagContext context = ragService.retrieve(request);

        assertThat(context.memoryText())
                .isEqualTo("\n\n【长期记忆】\n- 患者长期背景：2型糖尿病");
        assertThat(context.memoryQuery()).isEqualTo(MAIN);
        assertThat(context.memoryThreshold()).isEqualTo(0.82);
    }

    @Test
    @DisplayName("无端口：记忆命中为空列表（回归——未开自动记忆时链路与今天一致）")
    void noPortYieldsNoMemoryHits() {
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of(hit("v1")));

        RagContext context = ragService.retrieve(request(MAIN));

        assertThat(context.memoryHits()).isEmpty();
    }

    @Test
    @DisplayName("父块在 Rerank 前提权排序，且只有子块送入精排（即使支撑子块被精排截掉，父块仍能胜出）")
    void elevatesParentsBeforeRerankAndSendsOnlyChildrenToRerank() {
        // 向量路：c3(p2, rank1), c1(p1, rank2)；ES 路：c4(other, rank1), c2(p1, rank2)
        // p1 命中 2 个子块且覆盖向量+ES 双路：best = 1/62, score = (1/62) * (1 + 0.12 + 0.10) ≈ 0.019677
        // p2 仅命中 1 个子块且单路：best = 1/61, score = (1/61) * 1.0 ≈ 0.016393
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of(hit("c3"), hit("c1")));
        when(esChunkUtil.searchChunks(anyString(), anyInt())).thenReturn(List.of(hit("c4"), hit("c2")));
        when(chunkTextProvider.loadRetrievableTexts(any())).thenReturn(Map.of(
                "c1", new ChunkTextProvider.ChunkText("胸痛表", "表上半段", "p1"),
                "c2", new ChunkTextProvider.ChunkText("胸痛表", "表下半段", "p1"),
                "c3", new ChunkTextProvider.ChunkText("其他", "单子块较高排名", "p2"),
                "c4", new ChunkTextProvider.ChunkText("无关", "老切片", null)));
        when(chunkTextProvider.loadParentTexts(any())).thenReturn(Map.of(
                "p1", new ChunkTextProvider.ParentBlockText("p1", "d1", "胸痛表", "表上半段\n\n表下半段\n\n更多行", 3),
                "p2", new ChunkTextProvider.ParentBlockText("p2", "d1", "其他", "单子块较高排名\n\n补充说明", 2)));
        // 精排只留 Top-1（c4 无父块，把 p1 的子块全部截掉）
        when(rerankModel.rerank(anyString(), anyList(), anyInt()))
                .thenReturn(List.of(new RerankModel.RerankHit(1, 0.95))); // index 1 = c4

        RagRequest req = new RagRequest(MAIN, List.of(),
                List.of(new DeptOption("d1", "心血管内科", "简介")), false, TOP_K, 1, null, List.of(), List.of(), null);
        RagContext context = ragService.retrieve(req);

        // 精排输入只包含 4 个子块，绝不包含父块正文
        ArgumentCaptor<List<String>> rerankDocs = ArgumentCaptor.forClass(List.class);
        verify(rerankModel).rerank(eq(MAIN), rerankDocs.capture(), eq(1));
        assertThat(rerankDocs.getValue()).hasSize(4)
                .noneMatch(doc -> doc.contains("更多行"))
                .noneMatch(doc -> doc.contains("补充说明"));

        // p1 在 Rerank 前已拉出分差排第 1，且未因 c1/c2 被精排裁掉而丢失
        assertThat(context.parentContexts()).extracting(ParentContextHit::parentId)
                .containsExactly("p1", "p2");
        assertThat(context.parentContexts().get(0).hitChildCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("第 3 层冗余过滤：跳过单子块、全覆盖与同文父块，淘汰后由候选队列顺位补足 Top-3")
    void filtersSingleChildFullCoverageAndDuplicateParents() {
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of(
                hit("c-single"), hit("c-full-1"), hit("c-full-2"), hit("c-same"),
                hit("c-ok1"), hit("c-ok2"), hit("c-ok3"), hit("c-ok4")));
        when(esChunkUtil.searchChunks(anyString(), anyInt())).thenReturn(List.of());

        Map<String, ChunkTextProvider.ChunkText> texts = new HashMap<>();
        texts.put("c-single", new ChunkTextProvider.ChunkText("单", "单正文", "p-single"));
        texts.put("c-full-1", new ChunkTextProvider.ChunkText("全", "全1", "p-full"));
        texts.put("c-full-2", new ChunkTextProvider.ChunkText("全", "全2", "p-full"));
        texts.put("c-same", new ChunkTextProvider.ChunkText("同", "同文正文", "p-same"));
        texts.put("c-ok1", new ChunkTextProvider.ChunkText("节1", "节1部分", "p-ok1"));
        texts.put("c-ok2", new ChunkTextProvider.ChunkText("节2", "节2部分", "p-ok2"));
        texts.put("c-ok3", new ChunkTextProvider.ChunkText("节3", "节3部分", "p-ok3"));
        texts.put("c-ok4", new ChunkTextProvider.ChunkText("节4", "节4部分", "p-ok4"));
        when(chunkTextProvider.loadRetrievableTexts(any())).thenReturn(texts);

        Map<String, ChunkTextProvider.ParentBlockText> parents = new HashMap<>();
        parents.put("p-single", new ChunkTextProvider.ParentBlockText("p-single", "d1", "单", "单正文", 1));
        parents.put("p-full", new ChunkTextProvider.ParentBlockText("p-full", "d1", "全", "全1\n\n全2", 2));
        parents.put("p-same", new ChunkTextProvider.ParentBlockText("p-same", "d1", "同", "  同文正文  ", 2));
        parents.put("p-ok1", new ChunkTextProvider.ParentBlockText("p-ok1", "d1", "节1", "节1完整上下文", 3));
        parents.put("p-ok2", new ChunkTextProvider.ParentBlockText("p-ok2", "d1", "节2", "节2完整上下文", 3));
        parents.put("p-ok3", new ChunkTextProvider.ParentBlockText("p-ok3", "d1", "节3", "节3完整上下文", 3));
        parents.put("p-ok4", new ChunkTextProvider.ParentBlockText("p-ok4", "d1", "节4", "节4完整上下文", 3));
        when(chunkTextProvider.loadParentTexts(any())).thenReturn(parents);

        // 精排返回全部 8 个子块：c-full-1 与 c-full-2 都入选了 Top-N → p-full 全覆盖被跳过
        RagRequest req = new RagRequest(MAIN, List.of(),
                List.of(new DeptOption("d1", "心血管内科", "简介")), false, 10, 8, null, List.of(), List.of(), null);
        RagContext context = ragService.retrieve(req);

        assertThat(context.parentContexts()).extracting(ParentContextHit::parentId)
                .containsExactly("p-ok1", "p-ok2", "p-ok3");
    }

    @Test
    void bothRecallChannelsDiscardUnavailableChunksBeforeRerankAndParentSelection() {
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of(hit("pending")));
        when(esChunkUtil.searchChunks(anyString(), anyInt())).thenReturn(List.of(hit("pending"), hit("live")));
        when(chunkTextProvider.loadRetrievableTexts(any())).thenReturn(Map.of(
                "live", new ChunkTextProvider.ChunkText("已完成", "可用正文")));

        RagContext context = ragService.retrieve(request(MAIN));

        assertThat(context.chunks()).extracting(ChunkHit::chunkId).containsExactly("live");
        verify(chunkTextProvider, never()).loadTexts(any());
        verify(chunkTextProvider, never()).loadParentTexts(any());
    }

    @Test
    @DisplayName("老切片与种子语料 parentId 为 null 时不触发父块查询，上下文父块列表为空")
    void legacyChunksWithoutParentIdSkipParentLookup() {
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of(hit("v1")));

        RagContext context = ragService.retrieve(request(MAIN));

        assertThat(context.parentContexts()).isEmpty();
        verify(chunkTextProvider, never()).loadParentTexts(any());
    }

    @Test
    @DisplayName("管道开关关闭（includeParentContexts=false）时不查父块、父块列表为空（用于 A/B 对比）")
    void retrieveSkipsParentLookupWhenIncludeParentContextsIsDisabled() {
        when(pgVectorUtil.searchChunks(any(), anyInt())).thenReturn(List.of(hit("c1")));
        when(chunkTextProvider.loadRetrievableTexts(any())).thenReturn(Map.of(
                "c1", new ChunkTextProvider.ChunkText("标题", "正文", "p1")));

        RagContext context = ragService.retrieve(request(MAIN).withIncludeParentContexts(false));

        assertThat(context.chunks()).hasSize(1);
        assertThat(context.parentContexts()).isEmpty();
        verify(chunkTextProvider, never()).loadParentTexts(any());
    }

    private RagRequest request(String query) {
        return request(query, List.of(), null, false);
    }

    private RagRequest request(String query, List<String> preferences, MemoryRecallPort port) {
        return request(query, preferences, port, false);
    }

    private RagRequest request(String query, List<String> preferences, MemoryRecallPort port, boolean multiTurn) {
        List<com.guide.rag.dto.RagTurn> history = multiTurn
                ? List.of(new com.guide.rag.dto.RagTurn("user", "胸口闷"), new com.guide.rag.dto.RagTurn("ai", "多久了？"))
                : List.of();
        return new RagRequest(query, history, List.of(new DeptOption("d1", "心血管内科", "诊治心脏与血管疾病。")),
                false, TOP_K, 3, null, List.of(), preferences, port);
    }

    private ChunkHit hit(String id) {
        return new ChunkHit(id, "dept-" + id, "标题" + id, "正文" + id, 0.9);
    }
}
