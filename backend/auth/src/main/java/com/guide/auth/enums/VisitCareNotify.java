package com.guide.auth.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 挂号与诊前关怀通知方式。 */
@Getter
@RequiredArgsConstructor
public enum VisitCareNotify {

    PUSH_AND_APP("push_and_app"),
    IN_APP("in_app"),
    OFF("off");

    @EnumValue
    private final String code;

    public static VisitCareNotify fromCode(String code) {
        if (code == null) return null;
        for (VisitCareNotify v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }
}
