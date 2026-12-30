package com.guide.kb.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.kb.entity.KbChunk;
import com.guide.kb.entity.KbParentBlock;
import com.guide.kb.enums.DocStatus;
import com.guide.kb.mapper.KbChunkMapper;
import com.guide.kb.mapper.KbParentBlockMapper;
import com.guide.rag.spi.ChunkTextProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 切片与父块正文读取端口的 kb 侧实现：从 MySQL（事实源）批量取标题与正文。
 * 新问诊只读取已完成文档。老记录缺原文时沿用按切片 ID 回填的规则。
 */
@Service
@RequiredArgsConstructor
public class KbChunkTextProvider implements ChunkTextProvider {

    // 进度按批提交，只有文档全部完成才允许进入新问诊。父块和子块使用相同的可见性条件。
    private static final String RETRIEVABLE_DOC =
            "doc_id IN (SELECT id FROM kb_doc WHERE deleted = 0 AND status = {0})";

    private final KbChunkMapper chunkMapper;
    private final KbParentBlockMapper parentBlockMapper;

    @Override
    public Map<String, ChunkText> loadTexts(Collection<String> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return Map.of();
        }
        return toTexts(chunkMapper.selectBatchIds(chunkIds));
    }

    @Override
    public Map<String, ChunkText> loadRetrievableTexts(Collection<String> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return Map.of();
        }
        return toTexts(chunkMapper.selectList(Wrappers.<KbChunk>lambdaQuery()
                .in(KbChunk::getId, chunkIds)
                .apply(RETRIEVABLE_DOC, DocStatus.DONE.getCode())));
    }

    private Map<String, ChunkText> toTexts(List<KbChunk> chunks) {
        Map<String, ChunkText> texts = new LinkedHashMap<>();
        for (KbChunk chunk : chunks) {
            texts.put(chunk.getId(), new ChunkText(chunk.getTitle(), chunk.getContent(), chunk.getParentId()));
        }
        return texts;
    }

    @Override
    public Map<String, ParentBlockText> loadParentTexts(Collection<String> parentIds) {
        if (parentIds == null || parentIds.isEmpty()) {
            return Map.of();
        }
        List<KbParentBlock> parents = parentBlockMapper.selectList(Wrappers.<KbParentBlock>lambdaQuery()
                .in(KbParentBlock::getId, parentIds)
                .apply(RETRIEVABLE_DOC, DocStatus.DONE.getCode()));
        Map<String, ParentBlockText> texts = new LinkedHashMap<>();
        for (KbParentBlock parent : parents) {
            int childCount = parent.getChildCount() == null ? 0 : parent.getChildCount();
            texts.put(parent.getId(), new ParentBlockText(
                    parent.getId(), parent.getDocId(), parent.getTitle(), parent.getContent(), childCount));
        }
        return texts;
    }
}
