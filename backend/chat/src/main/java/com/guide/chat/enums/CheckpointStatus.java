package com.guide.chat.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 患者端 Agent 断点状态（chat_checkpoint.status）。
 *
 * <p>编码值全小写，见《数据库设计.md》§0。
 */
@Getter
@RequiredArgsConstructor
public enum CheckpointStatus {

    /** 已暂停，等待患者恢复或输入新内容 */
    PAUSED("paused"),
    /** 正在恢复执行中（CAS 抢占态，防止并发双恢复） */
    RESUMING("resuming"),
    /** 本轮已恢复并正常收尾 */
    COMPLETED("completed"),
    /** 被患者的新输入或后续新断点取代而废弃 */
    DISCARDED("discarded");

    @EnumValue
    private final String code;
}
