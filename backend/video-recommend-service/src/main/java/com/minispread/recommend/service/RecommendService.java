package com.minispread.recommend.service;

import java.util.Map;

/**
 * 视频推荐服务接口
 */
public interface RecommendService {

    /**
     * 获取个性化推荐视频列表
     *
     * 两步流水线:
     * ① 召回（只读 Redis）: 召回策略 → 过滤去重数据（user/visitor × exposure/history 并发读取合并）→ 分页
     * ② 补全（读 MySQL）:   按 ID 查询视频信息
     *
     * @param userId    用户ID
     * @param page      页码
     * @param size      每页数量
     * @param visitorId 访客ID（可为空，参与去重数据合并）
     * @return { list: VideoVO[], page, size, hasMore }
     */
    Map<String, Object> getRecommend(Long userId, int page, int size, String visitorId);
}
