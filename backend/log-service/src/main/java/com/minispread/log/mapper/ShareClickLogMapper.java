package com.minispread.log.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.log.entity.ShareClickLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户点击分享卡片日志 Mapper
 */
@Mapper
public interface ShareClickLogMapper extends BaseMapper<ShareClickLog> {
}
