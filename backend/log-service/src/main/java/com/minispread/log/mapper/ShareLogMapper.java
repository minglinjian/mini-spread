package com.minispread.log.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.log.entity.ShareLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 用户分享日志 Mapper
 */
@Mapper
public interface ShareLogMapper extends BaseMapper<ShareLog> {

    /**
     * 批量插入分享日志（created_at 用消息上报时间）
     */
    @Insert("<script>" +
            "INSERT INTO t_share_log (user_id, visitor_id, video_id, share_id, entry_source, scene, ip, created_at) VALUES " +
            "<foreach collection='list' item='e' separator=','>" +
            "(#{e.userId}, #{e.visitorId}, #{e.videoId}, #{e.shareId}, #{e.entrySource}, #{e.scene}, #{e.ip}, #{e.createdAt})" +
            "</foreach>" +
            "</script>")
    int batchInsert(@Param("list") List<ShareLog> list);
}
