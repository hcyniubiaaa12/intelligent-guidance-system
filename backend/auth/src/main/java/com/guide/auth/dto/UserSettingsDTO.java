package com.guide.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import static java.util.Objects.requireNonNullElse;

/** 患者个性化设置接口 DTO（外观、通知与智能伙伴）。 */
public final class UserSettingsDTO {

    private UserSettingsDTO() {
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SettingsVO {
        private String colorMode;
        private String fontFamily;
        private Integer uiFontSize;
        private Integer contentFontSize;
        private String turnDoneNotify;
        private Boolean notifyBookingConfirm;
        private Boolean notifyFollowup;
        private Boolean notifyCompanion;
        private String notifySound;
        private String notifyProfileCandidate;
        private String notifyVisitCare;
        private String companionId;
        private Boolean companionVisible;
        private Integer companionSize;
        private String customCompanionBase;
        private String customCompanionName;
        private String customCompanionGreeting;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SaveReq {
        private String colorMode;
        private String fontFamily;
        private Integer uiFontSize;
        private Integer contentFontSize;
        private String turnDoneNotify;
        private Boolean notifyBookingConfirm;
        private Boolean notifyFollowup;
        private Boolean notifyCompanion;
        private String notifySound;
        private String notifyProfileCandidate;
        private String notifyVisitCare;
        private String companionId;
        private Boolean companionVisible;
        private Integer companionSize;
        private String customCompanionBase;
        private String customCompanionName;
        private String customCompanionGreeting;

        /** PATCH 只覆盖传入的非空字段，false、0、空字符串仍须进入校验。 */
        public SaveReq mergeOnto(SettingsVO current) {
            return new SaveReq(
                    requireNonNullElse(colorMode, current.getColorMode()),
                    requireNonNullElse(fontFamily, current.getFontFamily()),
                    requireNonNullElse(uiFontSize, current.getUiFontSize()),
                    requireNonNullElse(contentFontSize, current.getContentFontSize()),
                    requireNonNullElse(turnDoneNotify, current.getTurnDoneNotify()),
                    requireNonNullElse(notifyBookingConfirm, current.getNotifyBookingConfirm()),
                    requireNonNullElse(notifyFollowup, current.getNotifyFollowup()),
                    requireNonNullElse(notifyCompanion, current.getNotifyCompanion()),
                    requireNonNullElse(notifySound, current.getNotifySound()),
                    requireNonNullElse(notifyProfileCandidate, current.getNotifyProfileCandidate()),
                    requireNonNullElse(notifyVisitCare, current.getNotifyVisitCare()),
                    requireNonNullElse(companionId, current.getCompanionId()),
                    requireNonNullElse(companionVisible, current.getCompanionVisible()),
                    requireNonNullElse(companionSize, current.getCompanionSize()),
                    requireNonNullElse(customCompanionBase, current.getCustomCompanionBase()),
                    requireNonNullElse(customCompanionName, current.getCustomCompanionName()),
                    requireNonNullElse(customCompanionGreeting, current.getCustomCompanionGreeting()));
        }
    }
}
