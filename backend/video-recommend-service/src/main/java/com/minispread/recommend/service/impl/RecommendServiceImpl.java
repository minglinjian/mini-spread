package com.minispread.recommend.service.impl;

import com.minispread.recommend.cache.VideoCache;
import com.minispread.recommend.dto.VideoVO;
import com.minispread.recommend.entity.Video;
import com.minispread.recommend.mapper.VideoMapper;
import com.minispread.recommend.service.RecommendService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 视频推荐服务实现
 *
 * 核心逻辑:
 * 1. Redis SMEMBERS 获取已下发视频ID → 过滤
 * 2. MySQL 查询未看视频 → 按播放量排序分页
 * 3. Redis SADD 写入下发记录 + 续期 TTL
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecommendServiceImpl implements RecommendService {

    private final VideoMapper videoMapper;
    private final VideoCache videoCache;

    @Value("${mini-spread.admin.base-url}")
    private String adminBaseUrl;

    /**
     * 获取个性化推荐
     */
    @Override
    public Map<String, Object> getRecommend(Long userId, int page, int size) {
        // 1. 从 Redis 获取用户已下发视频 ID
        Set<Long> seenIds = videoCache.getSeenVideoIds(userId);
        List<Long> seenList = seenIds.isEmpty() ? null : new ArrayList<>(seenIds);

        // 2. 查询未看过且上架的视频，按播放量降序分页
        int offset = (page - 1) * size;
        List<Video> videos = videoMapper.selectExcluding(seenList, offset, size);

        // 3. 将本次返回的视频写入下发历史（异步）
        if (!videos.isEmpty()) {
            List<Long> videoIds = videos.stream()
                    .map(Video::getId)
                    .collect(Collectors.toList());
            asyncAddHistory(userId, videoIds);
        }

        // 4. 转换为 VO（拼接完整 URL）
        List<VideoVO> voList = videos.stream()
                .map(v -> VideoVO.from(v, adminBaseUrl))
                .collect(Collectors.toList());

        // 5. 判断是否还有更多（简单判断：返回数量等于请求数量则认为还有）
        boolean hasMore = videos.size() == size;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("list", voList);
        result.put("page", page);
        result.put("size", size);
        result.put("hasMore", hasMore);

        log.info("推荐视频: userId={}, page={}, 返回 {} 条", userId, page, voList.size());
        return result;
    }

    /**
     * 异步写入下发历史到 Redis
     */
    @Async
    void asyncAddHistory(Long userId, List<Long> videoIds) {
        videoCache.addSeenVideoIds(userId, videoIds);
    }

    /**
     * 获取热门视频
     */
    @Override
    public List<VideoVO> getPopular(int size) {
        List<Video> videos = videoCache.getPopularVideos(size);
        return videos.stream()
                .map(v -> VideoVO.from(v, adminBaseUrl))
                .collect(Collectors.toList());
    }
}
