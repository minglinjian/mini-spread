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
 * 推荐去重数据缓存 — Redis ZSet（时间倒排: score = 秒级时间戳）
 *
 * 下发记录（本服务写入）:
 *   user:history:{userId} / visitor:history:{visitorId} — 有 userId 写 user key，否则写 visitor key，只写一个
 *   容量 mini-spread.recommend.history-max-size（默认 200），TTL history-ttl-seconds（默认 1800）
 *
 * 曝光记录（log-service 上报时写入，本服务只读）:
 *   user:exposure:{userId} / visitor:exposure:{visitorId}
 *
 * 推荐时并发读取 4 份（user/visitor × exposure/history）合并去重后过滤召回结果
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VideoCache {

    private final StringRedisTemplate redisTemplate;
    private final RecallProperties props;

    private static final String USER_HISTORY_PREFIX = "user:history:";
    private static final String VISITOR_HISTORY_PREFIX = "visitor:history:";
    private static final String USER_EXPOSURE_PREFIX = "user:exposure:";
    private static final String VISITOR_EXPOSURE_PREFIX = "visitor:exposure:";

    /**
     * 下发记录 — 写入 key 选择: user 优先，无 user 用 visitor（只写一个 key）
     */
    private String historyKey(Long userId, String visitorId) {
        if (userId != null && userId > 0) {
            return USER_HISTORY_PREFIX + userId;
        }
        return VISITOR_HISTORY_PREFIX + visitorId;
    }

    // ==================== 读取 ====================

    /**
     * 用户维度下发记录
     */
    public Set<Long> getSeenVideoIds(Long userId) {
        return zsetMembers(USER_HISTORY_PREFIX + userId);
    }

    /**
     * 访客维度下发记录
     */
    public Set<Long> getSeenVideoIdsByVisitor(String visitorId) {
        return zsetMembers(VISITOR_HISTORY_PREFIX + visitorId);
    }

    /**
     * 用户维度曝光记录
     */
    public Set<Long> getExposedVideoIds(Long userId) {
        return zsetMembers(USER_EXPOSURE_PREFIX + userId);
    }

    /**
     * 访客维度曝光记录
     */
    public Set<Long> getExposedVideoIdsByVisitor(String visitorId) {
        return zsetMembers(VISITOR_EXPOSURE_PREFIX + visitorId);
    }

    /**
     * 读取 ZSet 全部成员（时间倒排，这里只需成员集合）
     */
    private Set<Long> zsetMembers(String key) {
        try {
            Set<String> members = redisTemplate.opsForZSet().range(key, 0, -1);
            if (members == null || members.isEmpty()) {
                return Collections.emptySet();
            }
            return members.stream()
                    .map(Long::parseLong)
                    .collect(Collectors.toSet());
        } catch (Exception e) {
            // 降级: 读取失败（含旧版 Set 类型的 key 冲突）返回空集，不阻塞推荐
            log.warn("Redis 读取去重数据失败, key={}, 降级返回空集合", key, e);
            safeDelete(key);
            return Collections.emptySet();
        }
    }

    // ==================== 写入 ====================

    /**
     * 批量写入下发记录: ZSET member=video_id, score=当前秒, 容量裁剪 + TTL 续期
     */
    public void addSeenVideoIds(Long userId, String visitorId, List<Long> videoIds) {
        if (videoIds == null || videoIds.isEmpty()) return;
        if ((userId == null || userId <= 0) && (visitorId == null || visitorId.isEmpty())) return;

        String key = historyKey(userId, visitorId);
        try {
            writeZSet(key, videoIds);
        } catch (Exception e) {
            // 兼容旧版 Set 类型的历史 key: 类型冲突时清掉重建后重试一次
            log.warn("Redis 写入下发记录失败, key={}, 清理旧格式后重试", key, e);
            try {
                safeDelete(key);
                writeZSet(key, videoIds);
            } catch (Exception ex) {
                log.warn("Redis 写入下发记录失败, key={}", key, ex);
                // 降级: 不阻塞主流程，下次请求可能重复下发部分视频
            }
        }
    }

    /**
     * ZADD（score=当前秒）+ 容量裁剪（保留最新 maxSize 个）+ TTL 续期
     */
    private void writeZSet(String key, List<Long> videoIds) {
        double now = System.currentTimeMillis() / 1000.0;
        for (Long id : videoIds) {
            redisTemplate.opsForZSet().add(key, String.valueOf(id), now);
        }

        Long count = redisTemplate.opsForZSet().zCard(key);
        if (count != null && count > props.getHistoryMaxSize()) {
            redisTemplate.opsForZSet().removeRange(key, 0, count - props.getHistoryMaxSize() - 1);
        }

        redisTemplate.expire(key, props.getHistoryTtlSeconds(), TimeUnit.SECONDS);
    }

    /**
     * 删除 key（清理旧格式数据），失败忽略
     */
    private void safeDelete(String key) {
        try {
            redisTemplate.delete(key);
        } catch (Exception ignore) {
            // ignore
        }
    }
}
