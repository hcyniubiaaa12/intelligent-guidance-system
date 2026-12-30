package com.guide.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.guide.kb.entity.Dept;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DeptMapper extends BaseMapper<Dept> {

    /** 空白位置、简介已经规范为 null，保存时必须清掉原值。 */
    @Update("UPDATE dept SET name = #{name}, location = #{location}, intro = #{intro}, "
            + "enabled = #{enabled}, updated_at = NOW() WHERE id = #{id} AND deleted = 0")
    int updateDetails(Dept dept);
}
