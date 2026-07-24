package com.minispread.log.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.log.entity.VideoActionLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 视频行为日志 Mapper
 */
@Mapper
public interface VideoActionLogMapper extends BaseMapper<VideoActionLog> {
}
