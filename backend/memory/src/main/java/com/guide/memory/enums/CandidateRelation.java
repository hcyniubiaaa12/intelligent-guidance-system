package com.guide.memory.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 档案候选与已有档案的比较关系（profile_candidate.relation）。
 *
 * <p>入库编码值全小写，见《数据库设计.md》§0。
 */
@Getter
@RequiredArgsConstructor
public enum CandidateRelation {

    NEW("new", "新增"),
    SUPPLEMENT("supplement", "补充详情"),
    CONFLICT("conflict", "与档案矛盾");

    /** 入库编码值（英文小写） */
    @EnumValue
    private final String code;

    /** 患者端「待确认」卡片标签文案 */
    private final String label;

    /** 按入库编码值查枚举；未知编码返回 null */
    public static CandidateRelation fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (CandidateRelation value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return null;
    }
}
