package com.guide.chat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.guide.chat.entity.ChatSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ChatSessionMapper extends BaseMapper<ChatSession> {

    /** 归档只整理本人的列表，已挂号的会话也允许收纳和取回。 */
    @Update("UPDATE chat_session SET archived = #{archived}, updated_at = NOW() "
            + "WHERE id = #{sessionId} AND user_id = #{userId} AND deleted = 0 AND archived <> #{archived}")
    int setArchived(@Param("sessionId") String sessionId, @Param("userId") String userId,
                    @Param("archived") int archived);

    /** 代挂先锁本人会话，等待同一行上的出卡事务提交后再读最新结论。已关闭的会话仍可回查。 */
    @Select("SELECT id, user_id, status FROM chat_session "
            + "WHERE id = #{sessionId} AND user_id = #{userId} AND deleted = 0 FOR UPDATE")
    ChatSession lockForAgentRegister(@Param("sessionId") String sessionId, @Param("userId") String userId);

    /** 只在写入消息或出卡的短事务中调用。与挂号争用同一行，等待后读取最新轮次。 */
    @Select("SELECT ask_round FROM chat_session WHERE id = #{sessionId} "
            + "AND deleted = 0 AND status = 'ongoing' FOR UPDATE")
    Integer lockOngoingRound(@Param("sessionId") String sessionId);

    @Update("UPDATE chat_session SET ask_round = ask_round + 1, updated_at = NOW() "
            + "WHERE id = #{sessionId} AND deleted = 0 AND status = 'ongoing'")
    int incrementAskRound(@Param("sessionId") String sessionId);

    @Update("UPDATE chat_session SET has_result = 1, ask_round = 0, updated_at = NOW() "
            + "WHERE id = #{sessionId} AND deleted = 0 AND status = 'ongoing'")
    int markConclusion(@Param("sessionId") String sessionId);

    /**
     * 原子申领一次记忆抽取配额。
     *
     * <p>为什么必须用自定义 SQL 而不是 Wrapper：这是一条「读自己、条件写自己」的原子更新
     * （{@code SET x = x + 1 WHERE x < max}），先 select 再 update 在并发下会超出上限。
     * 自定义 {@code @Update} 不受 {@code @TableLogic} 影响，所以 {@code deleted = 0} 必须显式写。
     *
     * @return 影响行数：1 = 申领成功；0 = 已达上限或会话不存在/已删除
     */
    @Update("UPDATE chat_session SET memory_extract_count = memory_extract_count + 1 "
            + "WHERE id = #{sessionId} AND deleted = 0 AND memory_extract_count < #{max}")
    int tryIncrementMemoryExtractCount(@Param("sessionId") String sessionId, @Param("max") int max);

    /**
     * 原子关闭进行中的会话（挂号确认唯一结束信号）。
     *
     * <p>为什么必须用自定义 SQL 而不是先查后 updateById：同一会话可有多张结论卡，
     * 并发提交不同卡片或重复点击时，先 select 再 updateById 会让两条记录同时挂号成功，
     * 打破「一个会话最多一条已挂号记录」的不变式。自定义 {@code @Update} 不受 {@code @TableLogic}
     * 影响，{@code deleted = 0} 显式写。
     *
     * @return 影响行数：1 = 关闭成功；0 = 会话已关闭或不存在
     */
    @Update("UPDATE chat_session SET status = 'closed', updated_at = NOW() "
            + "WHERE id = #{sessionId} AND deleted = 0 AND status = 'ongoing'")
    int tryCloseOngoing(@Param("sessionId") String sessionId);

    record IdleCandidate(String sessionId, String userId, String messageId) {}

    // 同一秒有多条发言时与 recentDialogue 一致，按消息 id 打破并列。
    String LAST_PATIENT_MESSAGE = "(SELECT p.id FROM chat_message p WHERE p.session_id = cs.id "
            + "AND p.deleted = 0 AND p.role = 'user' ORDER BY p.created_at DESC, p.id DESC LIMIT 1)";

    // 关闭自动记忆的账号和未完成的暂停轮次不占用每批的扫描名额。
    String IDLE_ELIGIBLE = "cs.deleted = 0 AND cs.memory_extract_count < #{maxExtractCount} "
            + "AND EXISTS (SELECT 1 FROM `user` u WHERE u.id = cs.user_id AND u.deleted = 0 "
            + "AND COALESCE(u.memory_enabled, 1) = 1) "
            + "AND NOT EXISTS (SELECT 1 FROM chat_checkpoint c WHERE c.session_id = cs.id "
            + "AND c.deleted = 0 AND c.status IN ('paused', 'resuming')) ";

    /** 所有角色的消息都重置静默时间，只有新的患者发言产生下一次兜底资格。 */
    @Select("SELECT cs.id AS session_id, cs.user_id, patient.id AS message_id FROM chat_session cs "
            + "JOIN (SELECT session_id, MAX(created_at) AS last_at FROM chat_message "
            + "WHERE deleted = 0 GROUP BY session_id) m ON m.session_id = cs.id "
            + "JOIN chat_message patient ON patient.id = " + LAST_PATIENT_MESSAGE
            + " WHERE " + IDLE_ELIGIBLE
            + "AND m.last_at < #{idleBefore} AND NOT (cs.memory_idle_message_id <=> patient.id) "
            + "ORDER BY m.last_at, cs.id LIMIT #{limit}")
    List<IdleCandidate> findIdleSessions(@Param("idleBefore") LocalDateTime idleBefore,
                                         @Param("maxExtractCount") int maxExtractCount,
                                         @Param("limit") int limit);

    /** 扫描到执行之间可能有补充发言、暂停或另一台实例先申领。额度和消息标记同一条语句落库。 */
    @Update("UPDATE chat_session cs SET memory_extract_count = memory_extract_count + 1, "
            + "memory_idle_message_id = #{messageId} "
            + "WHERE cs.id = #{sessionId} AND cs.user_id = #{userId} AND " + IDLE_ELIGIBLE
            + "AND NOT (cs.memory_idle_message_id <=> #{messageId}) "
            + "AND #{messageId} = " + LAST_PATIENT_MESSAGE
            + " AND NOT EXISTS (SELECT 1 FROM chat_message m WHERE m.session_id = cs.id "
            + "AND m.deleted = 0 AND m.created_at >= #{idleBefore})")
    int tryClaimIdleExtract(@Param("sessionId") String sessionId, @Param("userId") String userId,
                            @Param("messageId") String messageId, @Param("idleBefore") LocalDateTime idleBefore,
                            @Param("maxExtractCount") int maxExtractCount);
}
