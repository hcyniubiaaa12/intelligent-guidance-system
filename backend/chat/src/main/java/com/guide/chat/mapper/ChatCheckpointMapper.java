package com.guide.chat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.guide.chat.entity.ChatCheckpoint;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ChatCheckpointMapper extends BaseMapper<ChatCheckpoint> {

    /** 只有正在恢复的同一轮可以再次暂停。替换整份快照时空队列和空正文也要落库。 */
    @Update("UPDATE chat_checkpoint SET status = 'paused', stage = #{stage}, "
            + "parts_json = #{partsJson}, must_retrieve = COALESCE(#{mustRetrieve}, must_retrieve), "
            + "terminal_tool_mode = COALESCE(#{terminalToolMode}, terminal_tool_mode), "
            + "partial_reply = #{partialReply}, pending_tool_calls_json = #{pendingToolCallsJson}, "
            + "executed_batch_calls_json = #{executedBatchCallsJson}, evidence_state_json = #{evidenceStateJson}, "
            + "turn_state_json = #{turnStateJson}, updated_at = NOW() WHERE id = #{id} "
            + "AND session_id = #{sessionId} AND user_id = #{userId} AND user_message_id = #{userMessageId} "
            + "AND status = 'resuming' AND deleted = 0")
    int pauseResuming(ChatCheckpoint checkpoint);

    /**
     * 断点状态单条 CAS 原子流转（如 paused → resuming / paused → discarded）。
     *
     * <p>为什么必须使用自定义 SQL 而不是先查后 updateById：并发双击「继续回答」或同时发起暂停/新消息时，
     * 先 select 再 update 会导致同一断点被两个线程同时恢复，产生重复回复与双倍调用；
     * 自定义 {@code @Update} 不受 {@code @TableLogic} 影响，{@code deleted = 0} 显式写。
     *
     * @return 影响行数：1 = 流转成功；0 = 已被并发抢占、已结束或不存在
     */
    @Update("UPDATE chat_checkpoint SET status = #{toStatus}, updated_at = NOW() "
            + "WHERE id = #{id} AND session_id = #{sessionId} AND status = #{fromStatus} AND deleted = 0")
    int tryTransitionStatus(@Param("id") String id,
                            @Param("sessionId") String sessionId,
                            @Param("fromStatus") String fromStatus,
                            @Param("toStatus") String toStatus);

    /**
     * 收敛并废弃会话下残留的未终结断点（新建暂停断点前调用）。
     *
     * <p>为什么使用自定义 SQL：{@code chat_checkpoint} 含 {@code deleted} 逻辑删除，按规范不在
     * {@code session_id} 上建物理唯一键，故写入新断点前通过单条批量 UPDATE 保证单会话最多一个活跃断点；
     * 自定义 {@code @Update} 不受 {@code @TableLogic} 影响，{@code deleted = 0} 显式写。
     */
    @Update("UPDATE chat_checkpoint SET status = 'discarded', updated_at = NOW() "
            + "WHERE session_id = #{sessionId} AND status IN ('paused', 'resuming') AND deleted = 0")
    int discardActiveBySession(@Param("sessionId") String sessionId);
}
