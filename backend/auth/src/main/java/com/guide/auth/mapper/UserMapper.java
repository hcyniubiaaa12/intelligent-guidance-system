package com.guide.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.guide.auth.entity.User;
import com.guide.auth.enums.UserStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface UserMapper extends BaseMapper<User> {

    /** 管理员只改封禁状态，保留患者自己的记忆开关以及独立的禁言状态。 */
    @Update("UPDATE `user` SET status = #{status}, updated_at = NOW() WHERE id = #{id} AND deleted = 0")
    int changeStatus(@Param("id") String id, @Param("status") UserStatus status);
}
