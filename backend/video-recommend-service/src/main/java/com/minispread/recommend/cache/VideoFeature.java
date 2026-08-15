package com.minispread.recommend.cache;

import lombok.Data;

/**
 * 视频特征缓存值 — 读取 Redis video:feature:{video_id} 的 JSON 结构
 * 由 job-service 每 10 分钟写入，本服务只读（只做过滤，不回显给前端）
 */
@Data
public class VideoFeature {

    /** 分类 ID（与 t_video_info.cate 一致） */
    private String cate;

    /** 关键词（逗号分隔，与 t_video_info.keyword 一致） */
    private String keyword;
}
