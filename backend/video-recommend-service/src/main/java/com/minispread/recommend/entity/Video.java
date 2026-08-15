package com.minispread.recommend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 视频实体（只读） — 映射 t_video_info 表
 * 计数来自 t_video_stat（LEFT JOIN 填充，无统计行时为 0）
 * 推荐服务只查询，不修改
 */
@Data
@TableName("t_video_info")
public class Video {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String title;

    private String coverPath;

    private String videoPath;

    private Integer duration;

    /** 点赞数 — JOIN t_video_stat 填充 */
    private Integer likeCount;

    /** 分享数 — JOIN t_video_stat 填充 */
    private Integer shareCount;

    /** 收藏数 — JOIN t_video_stat 填充 */
    private Integer favCount;

    /** 播放数 — JOIN t_video_stat 填充 */
    private Integer playCount;

    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
