package com.minispread.recommend.service;

import com.minispread.recommend.dto.VideoVO;

import java.util.Map;

/**
 * 视频推荐服务接口
 */
public interface RecommendService {

    /**
     * 获取个性化推荐视频列表
     *
     * 三步流水线:
     * ① 召回（只读 Redis）: 召回策略 → 过滤去重数据（user/visitor × exposure/history 并发读取合并）
     * ② 特征过滤（只读 Redis）: 分批 MGET video:feature:{id} 按 cate 白名单过滤（fail-closed）
     * ③ 补全（读 MySQL）:   按 ID 查询视频信息
     *
     * @param userId    用户ID
     * @param page      页码
     * @param size      每页数量
     * @param visitorId 访客ID（可为空，参与去重数据合并）
     * @param shareId   分享ID（备用，可为空）: 仅记录与回显
     * @return { list: VideoVO[], page, size, hasMore, shareId? }
     */
    Map<String, Object> getRecommend(Long userId, int page, int size, String visitorId, String shareId);

    /**
     * 按 video_id 获取单个上架视频信息（与推荐列表数据一致）
     *
     * @param videoId 视频ID（正整数）
     * @return 视频 VO；不存在或已下架返回 null
     */
    VideoVO getVideoInfo(Long videoId);
}
