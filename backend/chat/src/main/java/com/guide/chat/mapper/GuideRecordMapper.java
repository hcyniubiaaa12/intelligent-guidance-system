package com.guide.chat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.guide.chat.entity.GuideRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface GuideRecordMapper extends BaseMapper<GuideRecord> {

    /**
     * 原子写入挂号结果（仅当该记录尚未挂号）。
     *
     * <p>为什么必须用自定义 SQL：与 {@link ChatSessionMapper#tryCloseOngoing} 配合兜住并发双击，
     * 避免后到的请求覆盖先落库的 {@code actual_dept_id} 并重复上报 {@code register_success} 埋点。
     * 自定义 {@code @Update} 不受 {@code @TableLogic} 影响，{@code deleted = 0} 显式写。
     *
     * @return 影响行数：1 = 写入成功；0 = 已被挂号或记录不存在
     */
    @Update("UPDATE guide_record SET actual_dept_id = #{actualDeptId}, top1_hit = #{top1Hit}, "
            + "top3_hit = #{top3Hit}, register_source = #{registerSource}, registered_at = NOW(), updated_at = NOW() "
            + "WHERE id = #{recordId} AND deleted = 0 AND actual_dept_id IS NULL")
    int tryConfirmRegister(@Param("recordId") String recordId,
                           @Param("actualDeptId") String actualDeptId,
                           @Param("top1Hit") int top1Hit,
                           @Param("top3Hit") int top3Hit,
                           @Param("registerSource") String registerSource);

    /**
     * 代挂记录单次自主改科的原子 CAS 更新：仅当记录未删、来源为 {@code agent} 且目标科室不同于原科室时生效，
     * 同语句重算命中位并永久锁定为 {@code agent_modified}。
     *
     * <p>为什么必须用单条 CAS SQL：兜住并发双击改科或已锁定记录的二次提交；
     * 自定义 {@code @Update} 不受 {@code @TableLogic} 影响，{@code deleted = 0} 显式写。
     *
     * @return 影响行数：1 = 修改成功并锁定；0 = 已锁定、同科室或记录不存在
     */
    @Update("UPDATE guide_record SET actual_dept_id = #{actualDeptId}, top1_hit = #{top1Hit}, "
            + "top3_hit = #{top3Hit}, register_source = 'agent_modified', "
            + "registered_at = COALESCE(registered_at, updated_at), updated_at = NOW() "
            + "WHERE id = #{recordId} AND deleted = 0 AND register_source = 'agent' "
            + "AND actual_dept_id <> #{actualDeptId}")
    int tryModifyAgentRegister(@Param("recordId") String recordId,
                               @Param("actualDeptId") String actualDeptId,
                               @Param("top1Hit") int top1Hit,
                               @Param("top3Hit") int top3Hit);

    /**
     * 当前用户已挂号（实际科室非空）且所属会话未归档的最近导诊记录（recent_visits 工具）。
     *
     * <p>为什么必须自定义 SQL：{@code guide_record} 没有 user_id，归属只能经
     * {@code chat_session.user_id} join 得到；自定义 SQL 不受 {@code @TableLogic} 影响，
     * 两张表的 {@code deleted = 0} 必须显式写，同时固定过滤 {@code cs.archived = 0}
     * （已归档会话不再参与复诊参考，取回主区后恢复可见）。用户标识由工具从服务端上下文注入，
     * **不是模型参数**；SQL 里也不接收任何客户端传入的 userId 之外的过滤条件。
     *
     * <p>只取工具需要的列：历史会话 id / 推荐科室 / 实际科室 / 是否采纳（top1_hit）/ 时间。
     * 医生、号源、时段不在这张表，也刻意不扩展。
     */
    @Select("SELECT gr.session_id AS session_id, gr.rec_dept_id AS rec_dept_id, gr.actual_dept_id AS actual_dept_id, "
            + "gr.top1_hit AS top1_hit, gr.created_at AS created_at "
            + "FROM guide_record gr "
            + "JOIN chat_session cs ON cs.id = gr.session_id "
            + "WHERE cs.user_id = #{userId} AND cs.deleted = 0 AND cs.archived = 0 AND gr.deleted = 0 "
            + "AND gr.actual_dept_id IS NOT NULL "
            + "ORDER BY gr.created_at DESC, gr.id DESC LIMIT #{limit}")
    List<GuideRecord> findRecentVisits(@Param("userId") String userId, @Param("limit") int limit);

    /**
     * 查询指定会话最新一条未逻辑删除的导诊结论卡（供对话代挂锚定与动态背景摘要使用）。
     *
     * <p>自定义 {@code @Select} 不受 {@code @TableLogic} 影响，{@code deleted = 0} 显式写；
     * 按 {@code created_at DESC, id DESC} 倒序取 1 条，与同一秒雪花 id 单调序一致。
     */
    @Select("SELECT id, session_id, rec_dept_id, confidence, rec_top3, low_confidence, "
            + "actual_dept_id, register_source, top1_hit, top3_hit, "
            + "evidence, deleted, created_at, updated_at "
            + "FROM guide_record "
            + "WHERE session_id = #{sessionId} AND deleted = 0 "
            + "ORDER BY created_at DESC, id DESC LIMIT 1")
    GuideRecord findLatestBySessionId(@Param("sessionId") String sessionId);

    /**
     * 查询指定会话中已完成挂号（{@code actual_dept_id IS NOT NULL}）的导诊记录，供并发关会话 CAS 返回 0
     * 或会话已关闭时回查：区分「已代挂（幂等回包）」与「并发输给手动挂号（明确告知已挂科室）」。
     *
     * <p>使用 {@code LOCK IN SHARE MODE} 走 InnoDB 当前读，避免同事务先读过快照导致 REPEATABLE READ 下
     * 看不到刚刚提交的并发挂号结果；自定义 SQL 不受 {@code @TableLogic} 影响，{@code deleted = 0} 显式写。
     */
    @Select("SELECT id, session_id, rec_dept_id, confidence, rec_top3, low_confidence, "
            + "actual_dept_id, register_source, top1_hit, top3_hit, "
            + "evidence, deleted, created_at, updated_at "
            + "FROM guide_record "
            + "WHERE session_id = #{sessionId} AND deleted = 0 AND actual_dept_id IS NOT NULL "
            + "ORDER BY updated_at DESC, id DESC LIMIT 1 LOCK IN SHARE MODE")
    GuideRecord findBookedBySessionId(@Param("sessionId") String sessionId);
}
