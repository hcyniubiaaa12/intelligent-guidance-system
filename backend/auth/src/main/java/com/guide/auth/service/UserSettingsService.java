package com.guide.auth.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.auth.dto.UserSettingsDTO;
import com.guide.auth.entity.UserSettings;
import com.guide.auth.enums.ColorMode;
import com.guide.auth.enums.CompanionId;
import com.guide.auth.enums.NotifySound;
import com.guide.auth.enums.ProfileCandidateNotify;
import com.guide.auth.enums.TurnDoneNotify;
import com.guide.auth.enums.UiFontFamily;
import com.guide.auth.enums.VisitCareNotify;
import com.guide.auth.mapper.UserSettingsMapper;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.function.Function;

/**
 * 患者个性化设置（外观、通知与智能伙伴）。
 *
 * <p>读取未建行时直接返回默认设置（不落空行）；保存时严格校验全部枚举与字号边界，
 * 并通过 {@code lockOwner} + {@code lockIncludingDeleted} + {@code revive} 防止并发或复活撞物理唯一键。
 */
@Service
@RequiredArgsConstructor
public class UserSettingsService {

    public static final int UI_FONT_MIN = 12;
    public static final int UI_FONT_MAX = 18;
    public static final int CONTENT_FONT_MIN = 13;
    public static final int CONTENT_FONT_MAX = 22;

    private static final int DEFAULT_UI_FONT_SIZE = 14;
    private static final int DEFAULT_CONTENT_FONT_SIZE = 15;

    private static final int DEFAULT_COMPANION_SIZE = 72;

    private final UserSettingsMapper settingsMapper;

    public UserSettingsDTO.SettingsVO getSettings(String userId) {
        UserSettings row = settingsMapper.selectOne(
                Wrappers.<UserSettings>lambdaQuery().eq(UserSettings::getUserId, userId));
        return row == null ? defaultVO() : toVO(row);
    }

    @Transactional
    public UserSettingsDTO.SettingsVO saveSettings(String userId, UserSettingsDTO.SaveReq req) {
        UserSettings row = validate(req);
        return persist(userId, previous -> row);
    }

    @Transactional
    public UserSettingsDTO.SettingsVO patchSettings(String userId, UserSettingsDTO.SaveReq changes) {
        if (changes == null || changes.equals(new UserSettingsDTO.SaveReq())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "请至少修改一项设置");
        }
        return persist(userId, previous -> validate(changes.mergeOnto(previous)));
    }

    private UserSettingsDTO.SettingsVO persist(String userId, Function<UserSettingsDTO.SettingsVO, UserSettings> buildRow) {
        if (settingsMapper.lockOwner(userId) == null) {
            throw new BizException(ErrorCode.USER_NOT_FOUND);
        }
        UserSettings current = settingsMapper.lockIncludingDeleted(userId);
        boolean revive = current != null && Integer.valueOf(1).equals(current.getDeleted());
        // 在当前读之后合并，防止其他标签页的旧快照重新打开已关闭的通知。
        UserSettingsDTO.SettingsVO previous = current == null || revive ? defaultVO() : toVO(current);
        UserSettings row = buildRow.apply(previous);
        // 老页面不携带这四项，保留有效行的值。复活时不能带回已删除的自定义资料。
        if (row.getCompanionSize() == null) row.setCompanionSize(previous.getCompanionSize());
        if (row.getCustomCompanionBase() == null) {
            row.setCustomCompanionBase(CompanionId.fromCode(previous.getCustomCompanionBase()));
            row.setCustomCompanionName(previous.getCustomCompanionName());
            row.setCustomCompanionGreeting(previous.getCustomCompanionGreeting());
        }
        if (current == null) {
            row.setUserId(userId);
            settingsMapper.insert(row);
        } else {
            if (revive) settingsMapper.revive(userId);
            settingsMapper.update(row, Wrappers.<UserSettings>lambdaUpdate().eq(UserSettings::getUserId, userId));
        }
        return toVO(row);
    }

    public static UserSettingsDTO.SettingsVO defaultVO() {
        return toVO(new UserSettings());
    }

    private static UserSettings validate(UserSettingsDTO.SaveReq req) {
        if (req == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "设置内容不能为空");
        }
        UserSettings row = new UserSettings();
        row.setColorMode(requireEnum(ColorMode.fromCode(req.getColorMode()), "颜色模式"));
        row.setFontFamily(requireEnum(UiFontFamily.fromCode(req.getFontFamily()), "界面字体"));
        row.setUiFontSize(requireRange(req.getUiFontSize(), UI_FONT_MIN, UI_FONT_MAX, "界面字号"));
        row.setContentFontSize(requireRange(req.getContentFontSize(), CONTENT_FONT_MIN, CONTENT_FONT_MAX, "内容字体大小"));
        row.setTurnDoneNotify(requireEnum(TurnDoneNotify.fromCode(req.getTurnDoneNotify()), "轮次完成通知"));
        row.setNotifyBookingConfirm(requireFlag(req.getNotifyBookingConfirm(), "代挂确认通知开关"));
        row.setNotifyFollowup(requireFlag(req.getNotifyFollowup(), "追问提醒通知开关"));
        row.setNotifyCompanion(requireFlag(req.getNotifyCompanion(), "智能伙伴通知开关"));
        row.setNotifySound(requireEnum(NotifySound.fromCode(req.getNotifySound()), "通知提示音"));
        row.setNotifyProfileCandidate(requireEnum(
                ProfileCandidateNotify.fromCode(req.getNotifyProfileCandidate()), "健康档案候选更新通知方式"));
        row.setNotifyVisitCare(requireEnum(VisitCareNotify.fromCode(req.getNotifyVisitCare()), "挂号与诊前关怀通知方式"));
        row.setCompanionId(requireEnum(CompanionId.fromCode(req.getCompanionId()), "智能伙伴"));
        row.setCompanionVisible(requireFlag(req.getCompanionVisible(), "智能伙伴显示开关"));
        if (req.getCompanionSize() != null) {
            row.setCompanionSize(requireRange(req.getCompanionSize(), 48, 120, "伙伴大小"));
        }
        if (row.getCompanionId() == CompanionId.CUSTOM || req.getCustomCompanionBase() != null
                || req.getCustomCompanionName() != null || req.getCustomCompanionGreeting() != null) {
            CompanionId base = CompanionId.fromCode(req.getCustomCompanionBase());
            if (base == null || base == CompanionId.CUSTOM) {
                throw new BizException(ErrorCode.PARAM_INVALID, "请选择已有的伙伴形象");
            }
            String name = displayText(req.getCustomCompanionName(), 12, "伙伴名称");
            String greeting = displayText(req.getCustomCompanionGreeting(), 60, "问候语");
            if (name.isEmpty() != greeting.isEmpty() || (name.isEmpty() && row.getCompanionId() == CompanionId.CUSTOM)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "请填写伙伴名称和问候语");
            }
            row.setCustomCompanionBase(base);
            row.setCustomCompanionName(name);
            row.setCustomCompanionGreeting(greeting);
        }
        return row;
    }

    private static String displayText(String value, int max, String label) {
        if (value == null || value.length() > max || value.chars().anyMatch(Character::isISOControl)) {
            throw new BizException(ErrorCode.PARAM_INVALID, label + "须为不超过 " + max + " 个字符的单行文字");
        }
        return value.strip();
    }

    private static <E> E requireEnum(E value, String label) {
        if (value == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, label + "取值无效");
        }
        return value;
    }

    private static int requireRange(Integer value, int min, int max, String label) {
        if (value == null || value < min || value > max) {
            throw new BizException(ErrorCode.PARAM_INVALID, label + "须在 " + min + "–" + max + " px 之间");
        }
        return value;
    }

    private static int requireFlag(Boolean value, String label) {
        if (value == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, label + "不能为空");
        }
        return value ? 1 : 0;
    }

    private static boolean toBool(Integer flag, boolean fallback) {
        return flag == null ? fallback : flag != 0;
    }

    private static UserSettingsDTO.SettingsVO toVO(UserSettings row) {
        return new UserSettingsDTO.SettingsVO(
                row.getColorMode() != null ? row.getColorMode().getCode() : ColorMode.LIGHT.getCode(),
                row.getFontFamily() != null ? row.getFontFamily().getCode() : UiFontFamily.SYSTEM.getCode(),
                row.getUiFontSize() != null ? row.getUiFontSize() : DEFAULT_UI_FONT_SIZE,
                row.getContentFontSize() != null ? row.getContentFontSize() : DEFAULT_CONTENT_FONT_SIZE,
                row.getTurnDoneNotify() != null ? row.getTurnDoneNotify().getCode() : TurnDoneNotify.UNFOCUSED.getCode(),
                toBool(row.getNotifyBookingConfirm(), true),
                toBool(row.getNotifyFollowup(), true),
                toBool(row.getNotifyCompanion(), true),
                row.getNotifySound() != null ? row.getNotifySound().getCode() : NotifySound.DEFAULT.getCode(),
                row.getNotifyProfileCandidate() != null ? row.getNotifyProfileCandidate().getCode() : ProfileCandidateNotify.PUSH.getCode(),
                row.getNotifyVisitCare() != null ? row.getNotifyVisitCare().getCode() : VisitCareNotify.PUSH_AND_APP.getCode(),
                row.getCompanionId() != null ? row.getCompanionId().getCode() : CompanionId.XIAOXING.getCode(),
                toBool(row.getCompanionVisible(), false),
                Objects.requireNonNullElse(row.getCompanionSize(), DEFAULT_COMPANION_SIZE),
                Objects.requireNonNullElse(row.getCustomCompanionBase(), CompanionId.XIAOXING).getCode(),
                Objects.requireNonNullElse(row.getCustomCompanionName(), ""),
                Objects.requireNonNullElse(row.getCustomCompanionGreeting(), "")
        );
    }
}
