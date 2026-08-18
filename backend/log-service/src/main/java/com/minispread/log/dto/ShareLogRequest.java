package com.minispread.log.dto;

import lombok.Data;

/**
 * 分享上报请求
 */
@Data
public class ShareLogRequest {

    /** 分享者用户ID（visitorId 模式为 0） */
    private Long userId;

    /** 被分享的视频ID */
    private Long videoId;

    /** 分享ID（share_id 协议串） */
    private String shareId;

    /** 访客ID（小程序 api.js 自动附带） */
    private String visitorId;

    /** 业务入口归类（预留）: share_card/manual_open/ad_traffic */
    private String entrySource;

    /** 微信原始场景值（预留，现在分享时不传） */
    private Integer scene;
}
