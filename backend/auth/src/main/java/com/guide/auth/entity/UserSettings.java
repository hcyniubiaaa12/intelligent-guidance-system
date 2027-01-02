package com.guide.auth.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.guide.auth.enums.ColorMode;
import com.guide.auth.enums.CompanionId;
import com.guide.auth.enums.NotifySound;
import com.guide.auth.enums.ProfileCandidateNotify;
import com.guide.auth.enums.TurnDoneNotify;
import com.guide.auth.enums.UiFontFamily;
import com.guide.auth.enums.VisitCareNotify;
import com.guide.common.entity.BaseEntity;
import lombok.Getter;
import lombok.Setter;

/**
 * 患者个性化设置（外观、通知与智能伙伴），一人一份。
 *
 * <p>{@code user_id} 建有物理唯一键 {@code uk_us_user}，配合 {@code deleted} 逻辑删除时
 * 插入与复活必须经 {@code UserSettingsMapper} 自定义物理行查询/更新绕开 {@code @TableLogic}。
 */
@Getter
@Setter
@TableName("user_settings")
public class UserSettings extends BaseEntity {

    private String userId;

    private ColorMode colorMode;

    private UiFontFamily fontFamily;

    private Integer uiFontSize;

    private Integer contentFontSize;

    private TurnDoneNotify turnDoneNotify;

    /** 启用代挂确认通知：1 开启 / 0 关闭 */
    private Integer notifyBookingConfirm;

    /** 启用追问提醒通知：1 开启 / 0 关闭 */
    private Integer notifyFollowup;

    /** 启用智能伙伴通知：1 开启 / 0 关闭 */
    private Integer notifyCompanion;

    private NotifySound notifySound;

    private ProfileCandidateNotify notifyProfileCandidate;

    private VisitCareNotify notifyVisitCare;

    private CompanionId companionId;

    /** 是否显示悬浮智能伙伴：1 显示 / 0 隐藏 */
    private Integer companionVisible;

    /** 悬浮伙伴边长，单位 px。 */
    private Integer companionSize;

    /** 自定义伙伴只定制已有形象的显示名与问候，不参与模型输入。 */
    private CompanionId customCompanionBase;
    private String customCompanionName;
    private String customCompanionGreeting;
}
