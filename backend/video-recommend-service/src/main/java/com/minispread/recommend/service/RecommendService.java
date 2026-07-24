package com.minispread.recommend.service;

import com.minispread.recommend.dto.VideoVO;

import java.util.List;
import java.util.Map;

/**
 * 视频推荐服务接口
 */
public interface RecommendService {

    /**
     * 获取个性化推荐视频列表
     * 过滤已下发历史，按播放量排序
     *
     * @param userId 用户ID
     * @param page   页码
     * @param size   每页数量
     * @return { list: VideoVO[], page, size, hasMore }
     */
    Map<String, Object> getRecommend(Long userId, int page, int size);

    /**
     * 获取热门视频
     * Redis 优先，降级 MySQL
     *
     * @param size 数量
     * @return 热门视频列表
     */
    List<VideoVO> getPopular(int size);
}
