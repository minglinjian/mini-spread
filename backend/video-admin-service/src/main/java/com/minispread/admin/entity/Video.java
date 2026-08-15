package com.minispread.admin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 视频实体 — 映射 t_video_info 表
 */
@Data
@TableName("t_video_info")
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
    private String videoPath;

    /**
     * 分类ID（离线映射，只存ID不做校验）
     */
    private String cate;

    /**
     * 关键词，逗号分隔
     */
    private String keyword;

    /**
     * 标签，逗号分隔
     */
    private String tags;

    /**
     * 视频时长（秒）
     */
    private Integer duration;

    /**
     * 状态: 1-已发布 0-未上架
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
