package com.guide.chat.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 患者端 Agent 断点发生阶段（chat_checkpoint.stage）。
 *
 * <p>编码值全小写，见《数据库设计.md》§0。
 */
@Getter
@RequiredArgsConstructor
public enum CheckpointStage {

    /** 思考/决策等待期暂停（尚无可见输出） */
    BEFORE_LLM("before_llm"),
    /** 工具执行期暂停（同批可能有未执行的剩余工具） */
    TOOL_RUNNING("tool_running"),
    /** 流式输出期暂停（已向患者下发部分可见文本） */
    STREAMING_OUTPUT("streaming_output");

    @EnumValue
    private final String code;
}
