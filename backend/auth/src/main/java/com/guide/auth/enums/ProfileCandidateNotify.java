package com.guide.auth.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 健康档案候选更新通知方式。 */
@Getter
@RequiredArgsConstructor
public enum ProfileCandidateNotify {

    PUSH("push"),
    IN_APP("in_app"),
    OFF("off");

    @EnumValue
    private final String code;

    public static ProfileCandidateNotify fromCode(String code) {
        if (code == null) return null;
        for (ProfileCandidateNotify v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }
}
