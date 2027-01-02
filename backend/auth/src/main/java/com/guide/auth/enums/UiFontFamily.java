package com.guide.auth.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 患者端界面字体族。 */
@Getter
@RequiredArgsConstructor
public enum UiFontFamily {

    SYSTEM("system"),
    YAHEI("yahei"),
    DENGXIAN("dengxian"),
    HEITI("heiti"),
    ROUNDED("rounded"),
    SERIF("serif"),
    KAITI("kaiti"),
    FANGSONG("fangsong"),
    MONO("mono");

    @EnumValue
    private final String code;

    public static UiFontFamily fromCode(String code) {
        if (code == null) return null;
        for (UiFontFamily v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }
}
