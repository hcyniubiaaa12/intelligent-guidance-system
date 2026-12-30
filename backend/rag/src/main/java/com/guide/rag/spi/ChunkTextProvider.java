package com.guide.rag.spi;

import java.util.Collection;
import java.util.Map;

/**
 * 切片正文读取端口（rag 定义、kb 实现——依赖倒置）。
 *
 * <p>为什么需要：pgvector 只存向量（管语义），切片标题与正文在 MySQL（管事实），
 * 跨库不能 JOIN。召回拿到 id 后由本端口批量回填正文，rag 因而不依赖任何业务模块
 * （依赖方向仍是 业务模块 → rag）。
 */
public interface ChunkTextProvider {

    /**
     * 为历史证据补齐缺失的切片原文，沿用原记录可读取的内容。
     *
     * @param chunkIds 切片 id 集合
     * @return chunkId → 切片正文，跳过已删除或不存在的切片
     */
    Map<String, ChunkText> loadTexts(Collection<String> chunkIds);

    /** 只返回当前可用于新问诊的切片，具体可见性规则由知识库维护。 */
    Map<String, ChunkText> loadRetrievableTexts(Collection<String> chunkIds);

    /**
     * 批量读取父块正文与下属可检索子块数。
     * 默认空实现保证不启用父块或测试桩无需改动即可向后兼容。
     *
     * @param parentIds 父块 id 集合
     * @return parentId → 父块正文；已删除或不存在的 id 不出现在结果里
     */
    default Map<String, ParentBlockText> loadParentTexts(Collection<String> parentIds) {
        return Map.of();
    }

    /** 切片正文（标题用于溯源引用；parentId 为所属父块 id，存量/种子/标题片为 null） */
    record ChunkText(String title, String content, String parentId) {
        public ChunkText(String title, String content) {
            this(title, content, null);
        }
    }

    /** 父块聚合正文（仅助理解，不占引用注号） */
    record ParentBlockText(String parentId, String docId, String title, String content, int childCount) {
    }
}
