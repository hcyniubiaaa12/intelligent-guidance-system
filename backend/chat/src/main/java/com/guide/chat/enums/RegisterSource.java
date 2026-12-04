package com.guide.chat.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 挂号方式 / 挂号来源（chat，{@code guide_record.register_source}）：
 * 「代挂可改 1 次，自挂不可改」权限模型的唯一事实源。
 *
 * <ul>
 *   <li>{@link #MANUAL}：患者自行在挂号页确认挂号（永久锁定，不可修改；存量已挂号记录均回填为此值）；</li>
 *   <li>{@link #AGENT}：经对话内代挂工具完成挂号（允许患者本人在挂号页自主修改 1 次）；</li>
 *   <li>{@link #AGENT_MODIFIED}：原为 {@code agent} 经患者自主修改 1 次后的最终态（永久锁定，不可再改）。</li>
 * </ul>
 */
@Getter
@RequiredArgsConstructor
public enum RegisterSource {

    MANUAL("manual"),
    AGENT("agent"),
    AGENT_MODIFIED("agent_modified");

    /** 入库编码值（英文小写，见《数据库设计.md》§0） */
    @EnumValue
    private final String code;

    /** 按编码值匹配（空安全、大小写不敏感；未命中返回 null） */
    public static RegisterSource fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String normalized = code.trim();
        for (RegisterSource source : values()) {
            if (source.code.equalsIgnoreCase(normalized)) {
                return source;
            }
        }
        return null;
    }
}
