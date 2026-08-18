package com.minispread.log.dto;

import lombok.Data;

/**
 * 点击分享卡片上报请求
 */
@Data
public class ShareClickLogRequest {

    /** 点击者用户ID（visitorId 模式为 0） */
    private Long userId;

    /** 卡片视频ID（解析失败为 0） */
    private Long videoId;

    /** 卡片携带的 share_id 原始串（解析失败也原样保留） */
    private String shareId;

    /** 分享者用户ID（share_id 解析出；flag=0 有值，flag=1 或解析失败为 0） */
    private Long shareUser;

    /** 分享者访客ID（share_id 解析出；flag=1 有值，flag=0 或解析失败为空串） */
    private String shareVisitor;

    /** 访客ID（小程序 api.js 自动附带） */
    private String visitorId;

    /** 业务入口归类（预留）: share_card/manual_open/ad_traffic */
    private String entrySource;

    /** 微信原始场景值（1007 单聊/1008 群聊/1044 朋友圈等） */
    private Integer scene;
}
