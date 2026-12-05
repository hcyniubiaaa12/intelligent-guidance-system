package com.guide.memory.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 档案候选的操作类型（profile_candidate.op）。
 *
 * <p>入库编码值全小写，见《数据库设计.md》§0。
 */
@Getter
@RequiredArgsConstructor
public enum CandidateOp {

    ADD("add", "新增"),
    REMOVE("remove", "建议移除");

    /** 入库编码值（英文小写） */
    @EnumValue
    private final String code;

    /** 患者端「待确认」操作标签文案 */
    private final String label;

    /** 按入库编码值查枚举；未知编码返回 null */
    public static CandidateOp fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (CandidateOp value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return null;
    }
}
