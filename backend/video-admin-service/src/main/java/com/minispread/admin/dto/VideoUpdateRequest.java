package com.minispread.admin.dto;

import lombok.Data;

/**
 * 修改视频请求 — 标题和封面都可选
 */
@Data
public class VideoUpdateRequest {
    /**
     * 新标题（可选）
     */
    private String title;
}
