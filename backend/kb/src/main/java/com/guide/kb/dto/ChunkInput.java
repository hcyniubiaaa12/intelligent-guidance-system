package com.guide.kb.dto;

import com.guide.common.model.LayoutBlock;

import java.util.List;

/**
 * 待入库的知识片段（入库流水线切分产物 / 回流合成 chunk / 种子语料共用）。
 *
 * @param title    切片标题（溯源引用）
 * @param content  切片正文
 * @param seq      切片序号
 * @param terms    医学术语（随 chunk 入 ES 供关键词通道加分；白名单候选由入库抽取直接写 MySQL）
 * @param type     版面类型；非外部版面识别来源使用 UNKNOWN
 * @param parentId 所属父块 id（可选；存量、种子与标题片为 null）
 */
public record ChunkInput(String title, String content, int seq, List<String> terms,
                         LayoutBlock.BlockType type, String parentId) {

    public ChunkInput(String title, String content, int seq, List<String> terms) {
        this(title, content, seq, terms, LayoutBlock.BlockType.UNKNOWN, null);
    }

    public ChunkInput(String title, String content, int seq, List<String> terms, LayoutBlock.BlockType type) {
        this(title, content, seq, terms, type, null);
    }

    public ChunkInput {
        terms = terms == null ? List.of() : List.copyOf(terms);
        type = type == null ? LayoutBlock.BlockType.UNKNOWN : type;
    }

    /** 保留 parentId 与其余字段，只更新 terms（防止术语提取回写时丢失父块归属） */
    public ChunkInput withTerms(List<String> newTerms) {
        return new ChunkInput(title, content, seq, newTerms, type, parentId);
    }

    /** 保留其余字段，绑定所属父块 id */
    public ChunkInput withParentId(String newParentId) {
        return new ChunkInput(title, content, seq, terms, type, newParentId);
    }
}
