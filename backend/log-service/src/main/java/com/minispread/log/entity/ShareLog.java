package com.minispread.log.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户分享日志 — 映射 t_share_log
 */
@Data
@NoArgsConstructor
@TableName("t_share_log")
public class ShareLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 分享者用户ID（visitorId 模式为 0） */
    private Long userId;

    /** 分享者访客ID（BASE62 随机串） */
    private String visitorId;

    /** 被分享的视频ID */
    private Long videoId;

    /** 分享ID（share_id 协议串） */
    private String shareId;

    /** 业务入口归类（预留） */
    private String entrySource;

    /** 微信原始场景值（预留） */
    private Integer scene;

    /** 客户端IP（服务端从请求头解析） */
    private String ip;

    private LocalDateTime createdAt;

    public ShareLog(Long userId, String visitorId, Long videoId, String shareId,
                    String entrySource, Integer scene, String ip) {
        this.userId = userId;
        this.visitorId = visitorId;
        this.videoId = videoId;
        this.shareId = shareId;
        this.entrySource = entrySource;
        this.scene = scene;
        this.ip = ip;
    }
}
