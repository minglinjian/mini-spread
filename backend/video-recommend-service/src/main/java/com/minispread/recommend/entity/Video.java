package com.minispread.recommend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 视频实体（只读） — 映射 t_video 表
 * 推荐服务只查询，不修改
 */
@Data
@TableName("t_video")
public class Video {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String title;

    private String coverPath;

    private String filePath;

    private Integer duration;

    private Integer likeCount;

    private Integer shareCount;

    private Integer favCount;

    private Integer playCount;

    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
