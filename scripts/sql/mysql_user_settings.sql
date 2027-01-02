-- 选中业务库后执行，可重复运行。建表或补齐缺列，保留已有用户设置。
CREATE TABLE IF NOT EXISTS `user_settings` (
    `id`                       VARCHAR(32) NOT NULL COMMENT '雪花主键',
    `user_id`                  VARCHAR(32) NOT NULL COMMENT '用户 id（一人一份）',
    `color_mode`               VARCHAR(32) NOT NULL DEFAULT 'light' COMMENT '枚举：system/light/dark',
    `font_family`              VARCHAR(32) NOT NULL DEFAULT 'system' COMMENT '界面与对话字体，见 UiFontFamily',
    `ui_font_size`             INT         NOT NULL DEFAULT 14 COMMENT '界面字号（12–18 px）',
    `content_font_size`        INT         NOT NULL DEFAULT 15 COMMENT '内容字体大小（13–22 px）',
    `turn_done_notify`         VARCHAR(32) NOT NULL DEFAULT 'unfocused' COMMENT '枚举：unfocused/always/off',
    `notify_booking_confirm`   TINYINT     NOT NULL DEFAULT 1 COMMENT '启用代挂确认通知 1/0',
    `notify_followup`          TINYINT     NOT NULL DEFAULT 1 COMMENT '启用追问提醒通知 1/0',
    `notify_companion`         TINYINT     NOT NULL DEFAULT 1 COMMENT '启用智能伙伴通知 1/0',
    `notify_sound`             VARCHAR(32) NOT NULL DEFAULT 'default' COMMENT '枚举：default/chime/drop/mute',
    `notify_profile_candidate` VARCHAR(32) NOT NULL DEFAULT 'push' COMMENT '枚举：push/in_app/off',
    `notify_visit_care`        VARCHAR(32) NOT NULL DEFAULT 'push_and_app' COMMENT '枚举：push_and_app/in_app/off',
    `companion_id`             VARCHAR(32) NOT NULL DEFAULT 'xiaoxing' COMMENT '枚举：xiaoxing/qingnang/nuandeng/custom',
    `companion_visible`        TINYINT     NOT NULL DEFAULT 0 COMMENT '是否显示悬浮智能伙伴 1/0',
    `companion_size`             INT         NOT NULL DEFAULT 72 COMMENT '悬浮伙伴边长（48–120 px）',
    `custom_companion_base`      VARCHAR(32) NOT NULL DEFAULT 'xiaoxing' COMMENT '自定义形象：xiaoxing/qingnang/nuandeng',
    `custom_companion_name`      VARCHAR(12) NOT NULL DEFAULT '' COMMENT '自定义伙伴名称（空表示未创建）',
    `custom_companion_greeting`  VARCHAR(60) NOT NULL DEFAULT '' COMMENT '自定义问候语，仅用于界面展示',
    `deleted`                  TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除 0/1',
    `created_at`               DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`               DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_us_user` (`user_id`)
) ENGINE=InnoDB COMMENT='患者个性化设置（外观、通知与智能伙伴，一人一份）';

-- 兼容已有的 18 列版本，缺列时逐列追加，重复执行保留现有选择。

SET @ddl = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_settings' AND COLUMN_NAME = 'companion_size') = 0,
    'ALTER TABLE user_settings ADD COLUMN companion_size INT NOT NULL DEFAULT 72 COMMENT ''悬浮伙伴边长（48–120 px）'' AFTER companion_visible, ALGORITHM=INSTANT',
    'SELECT 1'
);
PREPARE add_companion_size FROM @ddl;
EXECUTE add_companion_size;
DEALLOCATE PREPARE add_companion_size;

SET @ddl = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_settings' AND COLUMN_NAME = 'custom_companion_base') = 0,
    'ALTER TABLE user_settings ADD COLUMN custom_companion_base VARCHAR(32) NOT NULL DEFAULT ''xiaoxing'' COMMENT ''自定义形象：xiaoxing/qingnang/nuandeng'' AFTER companion_size, ALGORITHM=INSTANT',
    'SELECT 1'
);
PREPARE add_custom_companion_base FROM @ddl;
EXECUTE add_custom_companion_base;
DEALLOCATE PREPARE add_custom_companion_base;

SET @ddl = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_settings' AND COLUMN_NAME = 'custom_companion_name') = 0,
    'ALTER TABLE user_settings ADD COLUMN custom_companion_name VARCHAR(12) NOT NULL DEFAULT '''' COMMENT ''自定义伙伴名称（空表示未创建）'' AFTER custom_companion_base, ALGORITHM=INSTANT',
    'SELECT 1'
);
PREPARE add_custom_companion_name FROM @ddl;
EXECUTE add_custom_companion_name;
DEALLOCATE PREPARE add_custom_companion_name;

SET @ddl = IF(
    (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_settings' AND COLUMN_NAME = 'custom_companion_greeting') = 0,
    'ALTER TABLE user_settings ADD COLUMN custom_companion_greeting VARCHAR(60) NOT NULL DEFAULT '''' COMMENT ''自定义问候语，仅用于界面展示'' AFTER custom_companion_name, ALGORITHM=INSTANT',
    'SELECT 1'
);
PREPARE add_custom_companion_greeting FROM @ddl;
EXECUTE add_custom_companion_greeting;
DEALLOCATE PREPARE add_custom_companion_greeting;
