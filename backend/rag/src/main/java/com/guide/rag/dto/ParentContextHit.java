package com.guide.rag.dto;

/**
 * 检索阶段按子块 RRF 得分提权并经冗余过滤后选出的父块背景上下文。
 * 仅助模型理解完整小节或跨页表格连续上下文，不参与精排、不占引用注号，也不进证据快照 {@code retrieved}。
 *
 * @param parentId      父块 id（MySQL {@code kb_parent_block.id}）
 * @param docId         所属文档 id
 * @param title         所属小节标题
 * @param content       父块聚合正文
 * @param score         精排前 RRF 提权算分
 * @param hitChildCount 本轮双路召回命中该父块下不同子块的个数
 * @param childCount    该父块下实际可检索子块总数
 */
public record ParentContextHit(
        String parentId,
        String docId,
        String title,
        String content,
        double score,
        int hitChildCount,
        int childCount) {
}
