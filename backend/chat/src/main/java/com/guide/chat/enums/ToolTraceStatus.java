package com.guide.chat.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 工具轨迹状态（chat_tool_trace.status）。
 *
 * <p>只追加不插队；编码值英文小写，见《数据库设计.md》§0。
 */
@Getter
@RequiredArgsConstructor
public enum ToolTraceStatus {

    /** 工具成功执行，结果已返回给模型 */
    OK("ok"),
    /** 工具不存在、参数非法或执行异常；错误结果已回给模型 */
    ERROR("error"),
    /** 预算耗尽，工具未执行（仍回一条错误结果给模型，保证 tool_call 有回填） */
    BUDGET("budget");

    @EnumValue
    private final String code;
}
