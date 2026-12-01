package com.guide.chat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.guide.chat.entity.ChatToolTrace;
import org.apache.ibatis.annotations.Mapper;

/**
 * 工具轨迹（只追加）。包 {@code com.guide.chat.mapper} 已在启动类的 {@code @MapperScan} 中。
 */
@Mapper
public interface ChatToolTraceMapper extends BaseMapper<ChatToolTrace> {
}
