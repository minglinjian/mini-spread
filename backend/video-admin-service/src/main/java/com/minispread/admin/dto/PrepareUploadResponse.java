package com.minispread.admin.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 准备上传响应 — 返回 COS key 和预签名 URL
 */
@Data
@AllArgsConstructor
public class PrepareUploadResponse {
    /** 视频 COS key */
    private String videoKey;
    /** 封面 COS key */
    private String coverKey;
    /** 视频预签名上传 URL */
    private String videoUploadUrl;
    /** 封面预签名上传 URL */
    private String coverUploadUrl;
}
