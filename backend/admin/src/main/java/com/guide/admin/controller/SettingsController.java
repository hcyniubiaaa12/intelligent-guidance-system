package com.guide.admin.controller;

import com.guide.auth.dto.UserSettingsDTO;
import com.guide.auth.security.LoginUser;
import com.guide.auth.security.LoginUserHolder;
import com.guide.auth.service.UserSettingsService;
import com.guide.common.api.ErrorCode;
import com.guide.common.api.Result;
import com.guide.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 患者端个性化设置接口（外观、通知与智能伙伴）。
 *
 * <p>路径不在 {@code /api/admin/**} 下，登录即可访问且仅读写当前登录人自己的设置行。
 */
@RestController
@RequestMapping("/api/settings")
@RequiredArgsConstructor
public class SettingsController {

    private final UserSettingsService userSettingsService;

    @GetMapping
    public Result<UserSettingsDTO.SettingsVO> get() {
        return Result.ok(userSettingsService.getSettings(currentUserId()));
    }

    @PutMapping
    public Result<UserSettingsDTO.SettingsVO> save(@RequestBody UserSettingsDTO.SaveReq request) {
        return Result.ok(userSettingsService.saveSettings(currentUserId(), request));
    }

    @PatchMapping
    public Result<UserSettingsDTO.SettingsVO> patch(@RequestBody UserSettingsDTO.SaveReq changes) {
        return Result.ok(userSettingsService.patchSettings(currentUserId(), changes));
    }

    private String currentUserId() {
        return LoginUserHolder.current()
                .map(LoginUser::userId)
                .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED));
    }
}
