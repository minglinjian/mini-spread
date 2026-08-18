package com.minispread.log.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户点击分享卡片日志 — 映射 t_share_click_log
 */
@Data
@NoArgsConstructor
@TableName("t_share_click_log")
public class ShareClickLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 点击者用户ID（visitorId 模式为 0） */
    private Long userId;

    /** 点击者访客ID */
    private String visitorId;

    /** 分享者用户ID（share_id 解析出；flag=0 有值，flag=1 或解析失败为 0） */
    private Long shareUser;

    /** 分享者访客ID（share_id 解析出；flag=1 有值，flag=0 或解析失败为空串） */
    private String shareVisitor;

    /** 卡片视频ID（解析失败为 0） */
    private Long videoId;

    /** 卡片携带的 share_id 原始串（解析失败也原样保留） */
    private String shareId;

    /** 业务入口归类（预留） */
    private String entrySource;

    /** 微信原始场景值 */
    private Integer scene;

    /** 客户端IP（服务端从请求头解析） */
    private String ip;

    private LocalDateTime createdAt;

    public ShareClickLog(Long userId, String visitorId, Long shareUser, String shareVisitor,
                         Long videoId, String shareId, String entrySource, Integer scene, String ip) {
        this.userId = userId;
        this.visitorId = visitorId;
        this.shareUser = shareUser;
        this.shareVisitor = shareVisitor;
        this.videoId = videoId;
        this.shareId = shareId;
        this.entrySource = entrySource;
        this.scene = scene;
        this.ip = ip;
    }
}
