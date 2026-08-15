package com.minispread.admin.dto;

import lombok.Data;

/**
 * 保存视频请求 — 前端直传 COS 完成后，通知服务端保存记录
 * cate/keyword/tags 可选，不传或为空时入库空串
 */
@Data
public class SaveVideoRequest {
    /** 视频标题 */
    private String title;
    /** 分类ID（离线映射，可选） */
    private String cate;
    /** 关键词，逗号分隔（可选） */
    private String keyword;
    /** 标签，逗号分隔（可选） */
    private String tags;
    /** 视频 COS key */
    private String videoKey;
    /** 封面 COS key */
    private String coverKey;
}
