package com.guide.auth.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.auth.entity.User;
import com.guide.auth.mapper.UserMapper;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 自动记忆开关（{@code user.memory_enabled}，属主在 auth）。
 *
 * <p>memory 模块只经这里读写开关，**不直接注入 {@link UserMapper}**——用户表是 auth 的领域，
 * 跨模块直连 mapper 会把「一张表的读写口径」散到两个模块里。
 *
 * <p>语义：关的是「自动记忆」——停止抽取、停止注入偏好与背景；**健康档案完全不受影响**。
 * 旧记忆仍留在库里可见（页面标「已暂停」）。
 */
@Service
@RequiredArgsConstructor
public class MemorySettingService {

    private final UserMapper userMapper;

    /** 未取到用户时按关闭处理（不凭一个不存在的账号注入记忆） */
    public boolean isEnabled(String userId) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        User user = userMapper.selectById(userId);
        if (user == null) {
            return false;
        }
        // 老数据 / 迁移遗漏 NULL 时按开启处理：默认值是 1，NULL 不应被读成「关闭」
        return user.getMemoryEnabled() == null || user.getMemoryEnabled() != 0;
    }

    /**
     * 设置开关。显式走 {@code LambdaUpdateWrapper.set} 而不是 {@code updateById}：
     * 后者跳过 null 字段，而「写 0」必须真的落库。
     */
    public void setEnabled(String userId, boolean enabled) {
        User user = userId == null ? null : userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.USER_NOT_FOUND);
        }
        userMapper.update(null, Wrappers.<User>lambdaUpdate()
                .set(User::getMemoryEnabled, enabled ? 1 : 0)
                .eq(User::getId, userId));
    }

    // ---------------- 抽取失败标记（user.memory_extract_failed_at） ----------------
    // memory 模块只经这三个方法读写：用户表是 auth 的领域，不让记忆模块直连 UserMapper。

    /**
     * 置「上次记忆未更新」标记为当前时间。
     *
     * <p>与 {@link #setEnabled} 一样走显式 {@code set}：这里写的是时间值而不是开关的 0/1。
     * 不做用户存在性校验——这是抽取旁路的内部标记，用户不存在时更新 0 行即可，不抛业务异常。
     */
    public void markExtractFailed(String userId) {
        if (userId == null || userId.isBlank()) {
            return;
        }
        userMapper.update(null, Wrappers.<User>lambdaUpdate()
                .set(User::getMemoryExtractFailedAt, LocalDateTime.now())
                .eq(User::getId, userId));
    }

    /**
     * 清除「上次记忆未更新」标记。
     *
     * <p><b>必须显式 {@code set(..., null)}</b>：{@code updateById} 会跳过 null 字段，
     * 用它清不掉标记；显式 set 才把 {@code memory_extract_failed_at} 真正写成 NULL。
     */
    public void clearExtractFailed(String userId) {
        if (userId == null || userId.isBlank()) {
            return;
        }
        userMapper.update(null, Wrappers.<User>lambdaUpdate()
                .set(User::getMemoryExtractFailedAt, null)
                .eq(User::getId, userId));
    }

    /** 读回上次失败时间；用户不存在 / 空 userId → null（没有可提示的失败） */
    public LocalDateTime getLastExtractFailedAt(String userId) {
        if (userId == null || userId.isBlank()) {
            return null;
        }
        User user = userMapper.selectById(userId);
        return user == null ? null : user.getMemoryExtractFailedAt();
    }
}
