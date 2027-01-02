package com.guide.auth.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 患者端通知提示音。 */
@Getter
@RequiredArgsConstructor
public enum NotifySound {

    DEFAULT("default"),
    CHIME("chime"),
    DROP("drop"),
    MUTE("mute");

    @EnumValue
    private final String code;

    public static NotifySound fromCode(String code) {
        if (code == null) return null;
        for (NotifySound v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }
}
