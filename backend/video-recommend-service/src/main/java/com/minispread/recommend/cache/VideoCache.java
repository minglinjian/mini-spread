package com.minispread.recommend.cache;

import com.minispread.recommend.entity.Video;
import com.minispread.recommend.mapper.VideoMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 视频缓存管理
 *
 * Redis 用途:
 * 1. user:history:{userId}  — Set, TTL 24h, 用户已下发视频ID
 * 2. video:popular           — ZSet, 热门视频排行 (定时任务写入)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VideoCache {

    private final StringRedisTemplate redisTemplate;
    private final VideoMapper videoMapper;

    private static final String HISTORY_KEY_PREFIX = "user:history:";
    private static final String POPULAR_KEY = "video:popular";
    private static final long HISTORY_TTL_HOURS = 24;

    // ==================== 用户下发历史 ====================

    /**
     * 获取用户已下发的视频ID集合
     */
    public Set<Long> getSeenVideoIds(Long userId) {
        try {
            Set<String> members = redisTemplate.opsForSet()
                    .members(HISTORY_KEY_PREFIX + userId);
            if (members == null || members.isEmpty()) {
                return Collections.emptySet();
            }
            return members.stream()
                    .map(Long::parseLong)
                    .collect(Collectors.toSet());
        } catch (Exception e) {
            log.warn("Redis 读取用户历史失败, userId={}, 降级返回空集合", userId, e);
            return Collections.emptySet();
        }
    }

    /**
     * 批量添加已下发视频ID，并续期 TTL
     */
    public void addSeenVideoIds(Long userId, List<Long> videoIds) {
        if (videoIds == null || videoIds.isEmpty()) return;
        try {
            String key = HISTORY_KEY_PREFIX + userId;
            String[] ids = videoIds.stream()
                    .map(String::valueOf)
                    .toArray(String[]::new);
            redisTemplate.opsForSet().add(key, ids);
            // 每次写入续期 24 小时
            redisTemplate.expire(key, HISTORY_TTL_HOURS, TimeUnit.HOURS);
        } catch (Exception e) {
            log.warn("Redis 写入用户历史失败, userId={}", userId, e);
            // 降级: 不阻塞主流程，下次请求可能重复下发部分视频
        }
    }

    // ==================== 热门视频缓存 ====================

    /**
     * 从 Redis 获取热门视频
     * Redis 不可用时降级 MySQL
     */
    public List<Video> getPopularVideos(int size) {
        try {
            // 从 ZSet 按 score 降序获取热门视频 ID
            Set<String> idSet = redisTemplate.opsForZSet()
                    .reverseRange(POPULAR_KEY, 0, size - 1);
            if (idSet != null && !idSet.isEmpty()) {
                List<Long> ids = idSet.stream()
                        .map(Long::parseLong)
                        .collect(Collectors.toList());
                // 查 MySQL 补全字段
                return videoMapper.selectBatchIds(ids).stream()
                        .filter(v -> v.getStatus() == 1)
                        .collect(Collectors.toList());
            }
        } catch (Exception e) {
            log.warn("Redis 读取热门视频失败, 降级 MySQL", e);
        }
        // 降级: MySQL 直接查
        return videoMapper.selectByPlayCountDesc(size);
    }

    /**
     * 更新热门视频 ZSet（供定时任务调用）
     */
    public void updatePopularScores(Map<Long, Double> videoScores) {
        try {
            // 先清空再写入
            redisTemplate.delete(POPULAR_KEY);
            videoScores.forEach((videoId, score) ->
                    redisTemplate.opsForZSet().add(POPULAR_KEY, String.valueOf(videoId), score));
            log.info("热门视频缓存已更新, 共 {} 条", videoScores.size());
        } catch (Exception e) {
            log.warn("Redis 更新热门视频失败", e);
        }
    }
}
