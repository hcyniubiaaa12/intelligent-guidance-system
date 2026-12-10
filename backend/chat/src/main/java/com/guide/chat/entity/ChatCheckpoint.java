package com.guide.chat.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.guide.chat.enums.CheckpointStage;
import com.guide.chat.enums.CheckpointStatus;
import com.guide.common.entity.BaseEntity;
import lombok.Getter;
import lombok.Setter;

/**
 * 患者端 Agent 断点快照（chat_checkpoint）：支撑流式执行期与输出期暂停、刷新保留及从断点恢复。
 */
@Getter
@Setter
@TableName("chat_checkpoint")
public class ChatCheckpoint extends BaseEntity {

    private String sessionId;

    private String userId;

    /** 触发本轮的患者消息 id（与 chat_tool_trace.message_id 对齐） */
    private String userMessageId;

    private CheckpointStatus status;

    private CheckpointStage stage;

    /** 本轮采纳的部位声明（JSON 数组） */
    private String partsJson;

    /** 0/1 本轮是否必须检索下限 */
    private Integer mustRetrieve;

    /** 0/1 本轮使用的终态协议模式（1=tool, 0=marker） */
    private Integer terminalToolMode;

    /** 暂停前已通过 SSE delta 下发给患者的精确可见文本 */
    private String partialReply;

    /** 同批尚未执行的剩余工具调用队列（JSON 数组） */
    private String pendingToolCallsJson;

    /** 当前批次已发起的全部工具调用头信息（JSON 数组） */
    private String executedBatchCallsJson;

    /** 当前轮 EvidenceBudget 序列化快照 */
    private String evidenceStateJson;

    /** 本轮 TurnState 预算计数与状态快照 */
    private String turnStateJson;
}
