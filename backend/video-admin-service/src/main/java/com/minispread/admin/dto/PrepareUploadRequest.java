package com.minispread.admin.dto;

import lombok.Data;

/**
 * 准备上传请求 — 前端请求预签名 URL
 */
@Data
public class PrepareUploadRequest {
    /** 视频标题 */
    private String title;
    /** 视频文件扩展名，如 ".mp4" */
    private String videoExt;
    /** 封面文件扩展名，如 ".jpg" */
    private String coverExt;
}
