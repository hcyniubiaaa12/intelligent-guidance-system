package com.guide.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.guide.auth.entity.UserSettings;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 患者个性化设置（一人一行）。
 *
 * <p>{@code uk_us_user} 是物理唯一键，不认逻辑删除标志 {@code deleted}；
 * 首次保存与逻辑删除后的复活均须绕开 {@code @TableLogic} 按物理行判存在与复活。
 */
@Mapper
public interface UserSettingsMapper extends BaseMapper<UserSettings> {

    /** 首次保存时可能尚未建行，先锁所属用户以串行化同一用户的并发建行。 */
    @Select("SELECT id FROM `user` WHERE id = #{userId} AND deleted = 0 FOR UPDATE")
    String lockOwner(@Param("userId") String userId);

    /** 当前读（含已逻辑删除行），防止并发保存或复活撞唯一键。 */
    @Select("SELECT * FROM user_settings WHERE user_id = #{userId} FOR UPDATE")
    UserSettings lockIncludingDeleted(@Param("userId") String userId);

    /** 物理存在性查询（含已逻辑删除行），供契约与防撞键检查使用。 */
    @Select("SELECT COUNT(*) FROM user_settings WHERE user_id = #{userId} FOR UPDATE")
    int countIncludingDeleted(@Param("userId") String userId);

    /** 复活被逻辑删除的设置行（本来未删时影响 0 行，幂等）。 */
    @Update("UPDATE user_settings SET deleted = 0, updated_at = NOW() "
            + "WHERE user_id = #{userId} AND deleted = 1")
    int revive(@Param("userId") String userId);
}
