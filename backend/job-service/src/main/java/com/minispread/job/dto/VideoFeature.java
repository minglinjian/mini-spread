package com.minispread.job.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 视频特征缓存值 — 写入 Redis video:feature:{video_id} 的 JSON 结构
 *
 * 目前只有 cate/keyword 两个字段，后续扩展特征只需在此追加字段。
 * 注意: 不含 status —— 写入侧 SQL 已保证 status=1，冗余字段已去除。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VideoFeature {

    /** 分类 ID（离线映射，与 t_video_info.cate 一致） */
    private String cate;

    /** 关键词（逗号分隔，与 t_video_info.keyword 一致） */
    private String keyword;
}
