package com.guide.kb.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.guide.common.entity.BaseEntity;
import lombok.Getter;
import lombok.Setter;

/**
 * 知识库父块（链路 B）：按标题小节与父块长度窗口聚合相邻子块，仅存 MySQL 作为完整背景上下文，
 * 不写入 pgvector 与 ES，不参与精排，也不占引用注号。
 */
@Getter
@Setter
@TableName("kb_parent_block")
public class KbParentBlock extends BaseEntity {

    /** 所属知识库文档 id */
    private String docId;

    /** 文档内父块连续序号（从 1 开始） */
    private Integer seq;

    /** 所属小节标题（无标题回落文档标题） */
    private String title;

    /** 父块聚合正文 */
    private String content;

    /** 下属可检索子块数量（不含 title 标题片） */
    private Integer childCount;
}
