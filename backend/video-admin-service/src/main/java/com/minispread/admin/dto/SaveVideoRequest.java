package com.minispread.admin.dto;

import lombok.Data;

/**
 * 保存视频请求 — 前端直传 COS 完成后，通知服务端保存记录
 */
@Data
public class SaveVideoRequest {
    /** 视频标题 */
    private String title;
    /** 视频 COS key */
    private String videoKey;
    /** 封面 COS key */
    private String coverKey;
}
