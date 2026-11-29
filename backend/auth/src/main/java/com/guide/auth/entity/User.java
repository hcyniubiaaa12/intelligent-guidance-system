package com.guide.auth.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.guide.auth.enums.UserRole;
import com.guide.auth.enums.UserStatus;
import com.guide.common.entity.BaseEntity;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 用户（链路 D）：登录注册；登录时校验 status（封禁即拒绝）；管理员由初始化脚本创建。
 */
@Getter
@Setter
@TableName("user")
public class User extends BaseEntity {

    private String username;

    /** 密码（加密存储） */
    private String password;

    private UserRole role;

    private String nickname;

    private UserStatus status;

    /**
     * 禁言截止时间：{@code null} 或已过期 = 未禁言。
     *
     * <p>刻意与 {@link #status} 分开：封禁是管理员的处置（登录即拒绝、需人工解封），
     * 禁言是敏感词累计触发的处置（**只禁发言、仍可登录**，到期自动解除——不引入定时任务，
     * 每次发言前比一次当前时间即可）。
     */
    private LocalDateTime muteUntil;

    /**
     * 自动记忆开关：1 开启 / 0 关闭。
     *
     * <p>关闭只停「从对话里抽取记忆」与「把偏好/背景注入提示词」，
     * 健康档案照常注入、旧记忆照常可见。默认 1（库列为 NOT NULL DEFAULT 1）。
     */
    private Integer memoryEnabled;

    /**
     * 上次记忆抽取未更新的时间：抽取（P1）或判重（P2）失败时写入，下一次抽取成功（含空结果）时清空。
     *
     * <p>可空——NULL 表示「没有待提示的失败」。患者端在「它记住的」浮层里据此显示一条可关闭信息条；
     * 它只用于提示，不参与任何注入、召回或医疗判断。
     */
    private LocalDateTime memoryExtractFailedAt;
}
