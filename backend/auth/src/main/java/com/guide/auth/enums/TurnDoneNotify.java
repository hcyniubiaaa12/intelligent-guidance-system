package com.guide.auth.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 导诊轮次完成通知时机。 */
@Getter
@RequiredArgsConstructor
public enum TurnDoneNotify {

    UNFOCUSED("unfocused"),
    ALWAYS("always"),
    OFF("off");

    @EnumValue
    private final String code;

    public static TurnDoneNotify fromCode(String code) {
        if (code == null) return null;
        for (TurnDoneNotify v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }
}
