package com.minispread.log.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 视频行为日志 — 映射 t_video_action_log
 * 与视频ID关联: exposure / play / click（share 已废弃无生产者，保留兼容历史数据）
 * 供 job-service 定时聚合计数
 */
@Data
@NoArgsConstructor
@TableName("t_video_action_log")
public class VideoActionLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long videoId;

    /**
     * 行为类型: exposure / play / click（share 已废弃，保留兼容历史数据）
     */
    private String action;

    /**
     * 访客ID（小程序端首次启动生成并持久化，BASE62 随机串）
     */
    private String visitorId;

    /**
     * 客户端IP（服务端从请求头解析）
     */
    private String ip;

    private LocalDateTime createdAt;

    public VideoActionLog(Long userId, Long videoId, String action, String visitorId, String ip) {
        this.userId = userId;
        this.videoId = videoId;
        this.action = action;
        this.visitorId = visitorId;
        this.ip = ip;
    }
}
