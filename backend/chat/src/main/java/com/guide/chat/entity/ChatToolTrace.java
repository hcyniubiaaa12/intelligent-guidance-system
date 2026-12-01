package com.guide.chat.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.guide.chat.enums.ToolTraceStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * agent 工具调用轨迹（只追加，无逻辑删除、不存 token）。
 *
 * <p>同一轮内 seq 从 1 开始；message_id 指向触发该轮的用户消息（chat_message.id）。
 * 它是上下文回放与评测溯源的持久化来源；结果存**完整 JSON**，不受当前轮 7k 证据预算影响。
 *
 * <p>刻意不继承 {@code BaseEntity}：本表没有 deleted / updated_at，也没有更新语义。
 */
@Getter
@Setter
@TableName("chat_tool_trace")
public class ChatToolTrace {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    private String sessionId;

    /** 触发该轮的用户消息 id（chat_message.id） */
    private String messageId;

    /** 同轮内工具执行顺序，从 1 开始 */
    private Integer seq;

    /** 模型返回的 tool_call id */
    private String toolCallId;

    private String toolName;

    /** 工具入参 JSON（原样保存） */
    private String arguments;

    /** 工具完整结果 JSON（原样保存，不受 7k 截断影响） */
    private String result;

    private ToolTraceStatus status;

    private String errorMsg;

    private Integer latencyMs;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
