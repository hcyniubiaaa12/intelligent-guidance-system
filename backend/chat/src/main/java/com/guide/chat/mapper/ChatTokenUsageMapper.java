package com.guide.chat.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/** 一次执行（首次或恢复）内的多次模型响应合并为一条 INSERT。 */
@Mapper
public interface ChatTokenUsageMapper {
    record Call(String id, Integer prompt, Integer completion, Long total, LocalDateTime receivedAt) {}

    @Insert("""
            <script>
            INSERT INTO chat_token_usage
                (id, session_id, message_id, prompt_tokens, completion_tokens, total_tokens, created_at)
            VALUES
            <foreach collection="calls" item="c" separator=",">
              (#{c.id}, #{sessionId}, #{messageId}, #{c.prompt}, #{c.completion}, #{c.total}, #{c.receivedAt})
            </foreach>
            </script>
            """)
    int append(@Param("sessionId") String sessionId, @Param("messageId") String messageId,
               @Param("calls") List<Call> calls);
}
