package com.minispread.admin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 视频实体 — 映射 t_video 表
 */
@Data
@TableName("t_video")
public class Video {

    /**
     * 视频ID，自增主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 视频标题
     */
    private String title;

    /**
     * 封面图 COS key
     */
    private String coverPath;

    /**
     * 视频文件 COS key
     */
    private String filePath;

    /**
     * 视频时长（秒）
     */
    private Integer duration;

    /**
     * 点赞数（定时任务聚合）
     */
    private Integer likeCount;

    /**
     * 分享数（定时任务聚合）
     */
    private Integer shareCount;

    /**
     * 收藏数（定时任务聚合）
     */
    private Integer favCount;

    /**
     * 播放数（定时任务聚合）
     */
    private Integer playCount;

    /**
     * 状态: 1-正常 0-下架
     */
    private Integer status;

    /**
     * 上传时间
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createdAt;

    /**
     * 最后更新时间
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime updatedAt;

    /**
     * 封面完整 URL — 非数据库字段，列表查询时由服务层拼接
     */
    @TableField(exist = false)
    private String coverUrl;

    /**
     * 视频完整 URL — 非数据库字段，列表查询时由服务层拼接
     */
    @TableField(exist = false)
    private String videoUrl;
}
