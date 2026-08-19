package com.minispread.log.dto;

import lombok.Data;

/**
 * 分享上报请求
 * 分享者身份不在 body 中: 由服务端从 Authorization token payload 解析
 */
@Data
public class ShareLogRequest {

    /** 被分享的视频ID */
    private Long videoId;

    /** 分享ID（share_id 协议串） */
    private String shareId;

    /** 业务入口归类（预留）: share_card/manual_open/ad_traffic */
    private String entrySource;

    /** 微信原始场景值（预留，现在分享时不传） */
    private Integer scene;
}
