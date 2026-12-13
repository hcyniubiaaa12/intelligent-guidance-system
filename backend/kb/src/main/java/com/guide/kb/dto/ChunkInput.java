package com.guide.kb.dto;

import com.guide.common.model.LayoutBlock;

/**
 * 待入库的知识片段（入库流水线切分产物 / 回流合成 chunk / 种子语料共用）。
 *
 * @param title    切片标题（溯源引用）
 * @param content  切片正文
 * @param seq      切片序号
 * @param type     版面类型；非外部版面识别来源使用 UNKNOWN
 * @param parentId 所属父块 id（可选；存量、种子与标题片为 null）
 */
public record ChunkInput(String title, String content, int seq,
                         LayoutBlock.BlockType type, String parentId) {

    public ChunkInput(String title, String content, int seq) {
        this(title, content, seq, LayoutBlock.BlockType.UNKNOWN, null);
    }

    public ChunkInput(String title, String content, int seq, LayoutBlock.BlockType type) {
        this(title, content, seq, type, null);
    }

    public ChunkInput {
        type = type == null ? LayoutBlock.BlockType.UNKNOWN : type;
    }

    /** 保留其余字段，绑定所属父块 id */
    public ChunkInput withParentId(String newParentId) {
        return new ChunkInput(title, content, seq, type, newParentId);
    }
}
