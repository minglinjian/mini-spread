package com.minispread.log.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 视频行为日志 — 映射 t_video_action_log
 * 与视频ID关联: exposure / play / like / share / fav / click
 * 供推荐服务定时任务聚合计数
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
     * 行为类型: exposure / play / like / share / fav / click
     */
    private String action;

    private LocalDateTime createdAt;

    public VideoActionLog(Long userId, Long videoId, String action) {
        this.userId = userId;
        this.videoId = videoId;
        this.action = action;
    }
}
