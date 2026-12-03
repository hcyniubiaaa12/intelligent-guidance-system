package com.guide.chat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.guide.chat.entity.GuideRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface GuideRecordMapper extends BaseMapper<GuideRecord> {

    /**
     * 当前用户已挂号（实际科室非空）且所属会话未归档的最近导诊记录（recent_visits 工具）。
     *
     * <p>为什么必须自定义 SQL：{@code guide_record} 没有 user_id，归属只能经
     * {@code chat_session.user_id} join 得到；自定义 SQL 不受 {@code @TableLogic} 影响，
     * 两张表的 {@code deleted = 0} 必须显式写，同时固定过滤 {@code cs.archived = 0}
     * （已归档会话不再参与复诊参考，取回主区后恢复可见）。用户标识由工具从服务端上下文注入，
     * **不是模型参数**；SQL 里也不接收任何客户端传入的 userId 之外的过滤条件。
     *
     * <p>只取工具需要的列：推荐科室 / 实际科室 / 是否采纳（top1_hit）/ 时间。
     * 医生、号源、时段不在这张表，也刻意不扩展。
     */
    @Select("SELECT gr.rec_dept_id AS rec_dept_id, gr.actual_dept_id AS actual_dept_id, "
            + "gr.top1_hit AS top1_hit, gr.created_at AS created_at "
            + "FROM guide_record gr "
            + "JOIN chat_session cs ON cs.id = gr.session_id "
            + "WHERE cs.user_id = #{userId} AND cs.deleted = 0 AND cs.archived = 0 AND gr.deleted = 0 "
            + "AND gr.actual_dept_id IS NOT NULL "
            + "ORDER BY gr.created_at DESC, gr.id DESC LIMIT #{limit}")
    List<GuideRecord> findRecentVisits(@Param("userId") String userId, @Param("limit") int limit);
}
