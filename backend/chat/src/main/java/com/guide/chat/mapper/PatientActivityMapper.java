package com.guide.chat.mapper;

import com.guide.chat.dto.PatientActivity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/** 只读本人数据。归档也是本人历史，各事实分别聚合，避免多消息、多调用和结论卡互相放大。 */
@Mapper
public interface PatientActivityMapper {
    @Select("""
            SELECT DATE(t.created_at) AS date, SUM(t.total_tokens) AS tokens,
                   COUNT(*) - COUNT(t.total_tokens) AS missing_calls
            FROM chat_session s
            JOIN chat_token_usage t ON t.session_id = s.id
            JOIN chat_message m ON m.id = t.message_id AND m.session_id = s.id
            WHERE s.user_id = #{userId} AND s.deleted = 0 AND m.deleted = 0 AND m.role = 'user'
              AND t.created_at >= #{start} AND t.created_at < #{end}
            GROUP BY DATE(t.created_at) ORDER BY DATE(t.created_at)
            """)
    List<PatientActivity.Day> dailyUsage(@Param("userId") String userId, @Param("start") LocalDateTime start,
                                         @Param("end") LocalDateTime end);

    /** 与就诊记录一致，按会话开始日归属，时长截至最后一条消息，不受归档或记忆抽取影响。 */
    @Select("""
            SELECT MAX(TIMESTAMPDIFF(SECOND, s.created_at, m.created_at))
            FROM chat_session s JOIN chat_message m ON m.session_id = s.id AND m.deleted = 0
            WHERE s.user_id = #{userId} AND s.deleted = 0
              AND s.created_at >= #{start} AND s.created_at < #{end}
            """)
    Long longestConversation(@Param("userId") String userId, @Param("start") LocalDateTime start,
                             @Param("end") LocalDateTime end);

    /** 旧挂号的 updated_at 为挂号时间，已改科的旧记录只有结论时间可用。只读兼容，不改写历史。 */
    @Select("""
            SELECT COUNT(DISTINCT s.id)
            FROM chat_session s JOIN guide_record g ON g.session_id = s.id
            WHERE s.user_id = #{userId} AND s.deleted = 0 AND g.deleted = 0 AND g.actual_dept_id IS NOT NULL
              AND YEAR(COALESCE(g.registered_at,
                    CASE WHEN g.register_source = 'agent_modified' THEN g.created_at ELSE g.updated_at END)) = #{year}
            """)
    long completedBookings(@Param("userId") String userId, @Param("year") int year);
}
