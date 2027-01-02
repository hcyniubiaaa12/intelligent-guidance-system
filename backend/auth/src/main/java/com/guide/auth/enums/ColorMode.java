package com.guide.auth.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 患者端外观颜色模式。 */
@Getter
@RequiredArgsConstructor
public enum ColorMode {

    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    @EnumValue
    private final String code;

    public static ColorMode fromCode(String code) {
        if (code == null) return null;
        for (ColorMode v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }
}
