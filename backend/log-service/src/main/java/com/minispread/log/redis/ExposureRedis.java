package com.minispread.log.redis;

import com.minispread.log.config.ExposureProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 曝光索引 — Redis ZSet
 *
 * 上报曝光时实时写入（推荐侧去重用）:
 * - key: user:exposure:{userId} 或 visitor:exposure:{visitorId}
 *       有 userId 用 userId，没有则用 visitorId，只写一个 key
 * - member: video_id, score: 秒级时间戳（曝光时间，倒排）
 * - 容量超限按时间保留最新 maxSize 个，TTL 每次写入续期
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExposureRedis {

    private static final String USER_PREFIX = "user:exposure:";
    private static final String VISITOR_PREFIX = "visitor:exposure:";

    private final StringRedisTemplate redisTemplate;
    private final ExposureProperties props;

    /**
     * 记录一次曝光
     * Redis 写入失败仅告警降级，不影响日志落库
     */
    public void record(Long userId, String visitorId, Long videoId) {
        if (videoId == null || videoId <= 0) return;

        // key 选择: user 优先，无 user 用 visitor，两者皆无跳过
        String key;
        if (userId != null && userId > 0) {
            key = USER_PREFIX + userId;
        } else if (visitorId != null && !visitorId.isEmpty()) {
            key = VISITOR_PREFIX + visitorId;
        } else {
            return;
        }

        try {
            double now = System.currentTimeMillis() / 1000.0;
            redisTemplate.opsForZSet().add(key, String.valueOf(videoId), now);

            // 容量裁剪: 保留最新 maxSize 个（score 越小越旧，移除最旧的溢出部分）
            Long count = redisTemplate.opsForZSet().zCard(key);
            if (count != null && count > props.getMaxSize()) {
                redisTemplate.opsForZSet().removeRange(key, 0, count - props.getMaxSize() - 1);
            }

            // TTL 续期
            redisTemplate.expire(key, props.getTtlSeconds(), TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("Redis 写入曝光失败, key={}, videoId={}", key, videoId, e);
        }
    }
}
