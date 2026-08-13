package com.minispread.recommend.cache;

import com.minispread.recommend.config.RecallProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 下发历史缓存
 *
 * Redis: user:history:{userId} — Set, 用户已下发视频ID
 * TTL 可配置（mini-spread.recommend.history-ttl-hours，默认 1 小时）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VideoCache {

    private final StringRedisTemplate redisTemplate;
    private final RecallProperties props;

    private static final String HISTORY_KEY_PREFIX = "user:history:";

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
     * 批量添加已下发视频ID，并按配置续期 TTL
     */
    public void addSeenVideoIds(Long userId, List<Long> videoIds) {
        if (videoIds == null || videoIds.isEmpty()) return;
        try {
            String key = HISTORY_KEY_PREFIX + userId;
            String[] ids = videoIds.stream()
                    .map(String::valueOf)
                    .toArray(String[]::new);
            redisTemplate.opsForSet().add(key, ids);
            // 每次写入续期（TTL 可配置，默认 1 小时）
            redisTemplate.expire(key, props.getHistoryTtlHours(), TimeUnit.HOURS);
        } catch (Exception e) {
            log.warn("Redis 写入用户历史失败, userId={}", userId, e);
            // 降级: 不阻塞主流程，下次请求可能重复下发部分视频
        }
    }
}
