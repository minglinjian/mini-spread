package com.minispread.log.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.log.entity.VideoActionLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 视频行为日志 Mapper
 */
@Mapper
public interface VideoActionLogMapper extends BaseMapper<VideoActionLog> {

    /**
     * 批量插入视频行为日志（created_at 用消息上报时间）
     */
    @Insert("<script>" +
            "INSERT INTO t_video_action_log (user_id, video_id, action, visitor_id, ip, created_at) VALUES " +
            "<foreach collection='list' item='e' separator=','>" +
            "(#{e.userId}, #{e.videoId}, #{e.action}, #{e.visitorId}, #{e.ip}, #{e.createdAt})" +
            "</foreach>" +
            "</script>")
    int batchInsert(@Param("list") List<VideoActionLog> list);
}
