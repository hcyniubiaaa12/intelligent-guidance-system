-- 幂等迁移脚本：患者端 Agent 断点暂停与恢复（chat_checkpoint）
-- 适用场景：存量库升级（新库直接执行 scripts/sql/mysql_init.sql 即可）
-- 规范说明：不在 session_id 上建立物理唯一键，规避 @TableLogic 逻辑删除冲突；
--          单会话并发控制通过 (session_id, status) 联合索引 + CAS 条件更新实现。

CREATE TABLE IF NOT EXISTS `chat_checkpoint` (
    `id`                        VARCHAR(32) NOT NULL,
    `session_id`                VARCHAR(32) NOT NULL COMMENT '所属会话 id',
    `user_id`                   VARCHAR(32) NOT NULL COMMENT '所属患者 id',
    `user_message_id`           VARCHAR(32) NOT NULL COMMENT '触发本轮的用户消息 id（与 chat_tool_trace.message_id 对齐）',
    `status`                    VARCHAR(32) NOT NULL DEFAULT 'paused' COMMENT '枚举：paused / resuming / completed / discarded',
    `stage`                     VARCHAR(32) NOT NULL COMMENT '枚举：before_llm / tool_running / streaming_output',
    `parts_json`                JSON        NULL COMMENT '本轮采纳的部位声明（JSON 数组）',
    `must_retrieve`             TINYINT     NOT NULL DEFAULT 0 COMMENT '0/1 本轮是否必须检索下限',
    `terminal_tool_mode`        TINYINT     NOT NULL DEFAULT 1 COMMENT '0/1 本轮使用的终态协议模式',
    `partial_reply`             MEDIUMTEXT  NULL COMMENT '暂停前已通过 SSE delta 下发给患者的精确可见文本',
    `pending_tool_calls_json`   JSON        NULL COMMENT '同批尚未执行的剩余工具调用队列',
    `executed_batch_calls_json` JSON        NULL COMMENT '当前批次已发起的全部工具调用头信息',
    `evidence_state_json`       MEDIUMTEXT  NULL COMMENT '当前轮 EvidenceBudget 序列化快照',
    `turn_state_json`           JSON        NULL COMMENT '本轮 TurnState 预算计数与状态快照',
    `deleted`                   TINYINT     NOT NULL DEFAULT 0,
    `created_at`                DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`                DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_cc_session_status` (`session_id`, `status`),
    KEY `idx_cc_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='患者端 Agent 断点快照：支持暂停与恢复；不建 session 物理唯一键，防与逻辑删除冲突';
