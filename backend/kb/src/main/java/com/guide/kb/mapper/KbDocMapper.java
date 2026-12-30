package com.guide.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.guide.kb.entity.KbDoc;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Set;

@Mapper
public interface KbDocMapper extends BaseMapper<KbDoc> {

    /** 同一条 SQL 判定文档状态和切片是否存在，避免两次查询跨越重新处理。 */
    @Select("""
            SELECT DISTINCT d.dept_id FROM kb_doc d
            WHERE d.deleted = 0 AND d.status = #{status}
              AND EXISTS (SELECT 1 FROM kb_chunk c WHERE c.doc_id = d.id AND c.deleted = 0)
            """)
    Set<String> deptIdsWithChunks(@Param("status") String status);
}
