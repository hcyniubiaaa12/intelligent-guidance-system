package com.guide.auth.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 患者端智能伙伴标识。 */
@Getter
@RequiredArgsConstructor
public enum CompanionId {

    XIAOXING("xiaoxing"),
    QINGNANG("qingnang"),
    NUANDENG("nuandeng"),
    CUSTOM("custom");

    @EnumValue
    private final String code;

    public static CompanionId fromCode(String code) {
        if (code == null) return null;
        for (CompanionId v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }
}
