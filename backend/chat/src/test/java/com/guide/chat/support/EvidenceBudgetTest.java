package com.guide.chat.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.chat.config.AgentProperties;
import com.guide.chat.mapper.ChatCheckpointMapper;
import com.guide.chat.service.CheckpointService;
import com.guide.chat.tool.RagSearchResult;
import com.guide.common.model.ChunkHit;
import com.guide.rag.dto.RagContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class EvidenceBudgetTest {

    @Test
    @DisplayName("默认预算口径：子块主预算 5k、父块背景独立预算 8k")
    void defaultBudgetsAreFiveKChildAndEightKParent() {
        AgentProperties props = new AgentProperties();
        assertThat(props.getEvidenceTokenBudget()).isEqualTo(5000);
        assertThat(props.getParentContextTokenBudget()).isEqualTo(8000);
        assertThat(props.isParentContextEnabled()).isTrue();
        assertThat(EvidenceBudget.DEFAULT_PARENT_TOKEN_BUDGET).isEqualTo(8000);
    }

    @Test
    @DisplayName("双桶物理隔离：父块撞 8k 上限截断绝不触发主预算 truncated，后续子块仍正常纳入")
    void parentBudgetTruncationDoesNotBlockMainChildBudget() {
        EvidenceBudget budget = new EvidenceBudget(5000, 15);

        RagSearchResult first = new RagSearchResult(
                "胸痛",
                List.of(new RagSearchResult.RagHit("c1", "d1", "胸痛片", 0.9, "劳力性压榨痛建议心内科")),
                List.of(),
                List.of(new RagSearchResult.ParentContextItem("p1", "doc1", "鉴别总表",
                        "这是一个很长很长的父块正文内容肯定会超过十五个预算令牌上限", 0.03)),
                null);
        EvidenceBudget.CallView v1 = budget.add(first);

        assertThat(v1.parentTruncated()).isTrue();
        assertThat(v1.parentContexts()).singleElement()
                .satisfies(p -> assertThat(p.content())
                        .contains(EvidenceBudget.PARENT_TRUNCATION_MARKER)
                        .doesNotContain(EvidenceBudget.TRUNCATION_MARKER));
        // 关键：主预算截断标记保持 false，不会阻断后续 rag_search
        assertThat(v1.truncated()).isFalse();
        assertThat(budget.isTruncated()).isFalse();
        assertThat(budget.isParentTruncated()).isTrue();

        // 第二次检索：父块已满不再追加，但新子块仍可正常拿到 注2
        RagSearchResult second = new RagSearchResult(
                "呼吸困难",
                List.of(new RagSearchResult.RagHit("c2", "d2", "呼吸片", 0.85, "吸气胸痛考虑胸膜炎")),
                List.of(),
                List.of(new RagSearchResult.ParentContextItem("p2", "doc2", "新父块", "新父块正文", 0.02)),
                null);
        EvidenceBudget.CallView v2 = budget.add(second);

        assertThat(v2.hits()).singleElement().satisfies(h -> assertThat(h.no()).isEqualTo(2));
        assertThat(v2.parentContexts()).isEmpty();
        assertThat(budget.entries()).hasSize(2);
    }

    @Test
    @DisplayName("第 4 层跨调用去重：同一 parentId 第二次不再纳入，新 parentId 正常纳入；父块不进注号与 retrieved")
    void deduplicatesParentContextsAcrossCallsAndExcludesThemFromCitations() {
        EvidenceBudget budget = new EvidenceBudget(5000, 8000);

        RagSearchResult call1 = new RagSearchResult(
                "q1",
                List.of(new RagSearchResult.RagHit("c1", "d1", "节1", 0.9, "子块1")),
                List.of(),
                List.of(new RagSearchResult.ParentContextItem("p1", "doc1", "节1", "父块1完整正文", 0.02)),
                null);
        RagSearchResult call2 = new RagSearchResult(
                "q2",
                List.of(new RagSearchResult.RagHit("c1", "d1", "节1", 0.8, "子块1"),
                        new RagSearchResult.RagHit("c2", "d1", "节2", 0.85, "子块2")),
                List.of(),
                List.of(new RagSearchResult.ParentContextItem("p1", "doc1", "节1", "父块1完整正文", 0.02),
                        new RagSearchResult.ParentContextItem("p2", "doc1", "节2", "父块2完整正文", 0.018)),
                null);

        EvidenceBudget.CallView v1 = budget.add(call1);
        EvidenceBudget.CallView v2 = budget.add(call2);

        assertThat(v1.parentContexts()).extracting(EvidenceBudget.RenderedParent::parentId).containsExactly("p1");
        assertThat(v2.hits()).extracting(EvidenceBudget.RenderedHit::chunkId).containsExactly("c2");
        assertThat(v2.parentContexts()).extracting(EvidenceBudget.RenderedParent::parentId).containsExactly("p2");
        assertThat(budget.parentEntries()).extracting(EvidenceBudget.ParentEntry::parentId)
                .containsExactly("p1", "p2");

        RagContext ctx = budget.toContext("q1", "", 0.7);
        assertThat(ctx.chunks()).extracting(ChunkHit::chunkId).containsExactly("c1", "c2");
        assertThat(ctx.parentContexts()).isEmpty();
    }

    @Test
    @DisplayName("断点快照兼容：反序列化缺少父块字段的存量 JSON 不报错，且支持新快照往返还原去重集")
    void checkpointSnapshotIsBackwardCompatibleWithLegacyJson() {
        CheckpointService checkpointService = new CheckpointService(mock(ChatCheckpointMapper.class), new ObjectMapper());
        // 升级前老版本 chat_checkpoint.evidence_state_json（缺少 parentEntries/usedParentTokens/parentTruncated）
        String legacyJson = """
                {
                  "entries":[{"no":1,"chunkId":"c1","deptId":"d1","title":"节1","score":0.9,"content":"子块1"}],
                  "rawChunks":[{"chunkId":"c1","deptId":"d1","title":"节1","content":"子块1","score":0.9}],
                  "memoryHits":[],
                  "usedTokens":12,
                  "truncated":false,
                  "lastQuery":"胸闷"
                }
                """;

        EvidenceBudget.Snapshot legacySnap = checkpointService.readEvidence(legacyJson);
        assertThat(legacySnap).isNotNull();

        EvidenceBudget restoredLegacy = EvidenceBudget.restore(legacySnap, 5000, 8000);
        assertThat(restoredLegacy.entries()).hasSize(1);
        assertThat(restoredLegacy.parentEntries()).isEmpty();
        assertThat(restoredLegacy.isParentTruncated()).isFalse();

        // 恢复后纳入 p1 再序列化+还原，验证 seenParentIds 跨断点依然去重
        restoredLegacy.add(new RagSearchResult("q2", List.of(), List.of(),
                List.of(new RagSearchResult.ParentContextItem("p1", "doc1", "节1", "父块1正文", 0.02)), null));
        String v2Json = checkpointService.writeEvidence(restoredLegacy.snapshot());
        EvidenceBudget restoredV2 = EvidenceBudget.restore(checkpointService.readEvidence(v2Json), 5000, 8000);

        EvidenceBudget.CallView afterResume = restoredV2.add(new RagSearchResult("q3", List.of(), List.of(),
                List.of(new RagSearchResult.ParentContextItem("p1", "doc1", "节1", "父块1正文", 0.02)), null));
        assertThat(afterResume.parentContexts()).isEmpty();
        assertThat(restoredV2.parentEntries()).hasSize(1);
    }
}
