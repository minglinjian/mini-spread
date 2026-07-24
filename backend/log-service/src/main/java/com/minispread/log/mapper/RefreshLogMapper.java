package com.minispread.log.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.log.entity.RefreshLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 下拉刷新日志 Mapper
 */
@Mapper
public interface RefreshLogMapper extends BaseMapper<RefreshLog> {
}
