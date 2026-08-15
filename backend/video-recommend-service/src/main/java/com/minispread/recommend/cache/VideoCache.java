package com.minispread.recommend.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minispread.recommend.config.RecallProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
 * 视频特征（job-service 写入，本服务只读）:
 *   video:feature:{videoId} — String(JSON: cate/keyword)，TTL 7 天
 *   推荐时按 mini-spread.recommend.feature-batch-size 分批 MGET，做分类白名单过滤
 *
 * 推荐时并发读取 4 份（user/visitor × exposure/history）合并去重后过滤召回结果
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VideoCache {

    private final StringRedisTemplate redisTemplate;
    private final RecallProperties props;
    private final ObjectMapper objectMapper;

    private static final String USER_HISTORY_PREFIX = "user:history:";
    private static final String VISITOR_HISTORY_PREFIX = "visitor:history:";
    private static final String USER_EXPOSURE_PREFIX = "user:exposure:";
    private static final String VISITOR_EXPOSURE_PREFIX = "visitor:exposure:";
    /** 视频特征缓存 key 前缀（job-service 写入，约定 key） */
    private static final String VIDEO_FEATURE_PREFIX = "video:feature:";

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
            // 降级: 读取失败返回空集，不阻塞推荐
            log.warn("Redis 读取去重数据失败, key={}, 降级返回空集合", key, e);
            return Collections.emptySet();
        }
    }

    /**
     * 批量读取视频特征（job-service 写入的 video:feature:{id}）
     *
     * 按 feature-batch-size 分批 MGET；
     * key 缺失 / JSON 解析失败 / Redis 读失败 → 该 id 不进入返回 Map（调用方视为淘汰）
     *
     * @param ids 候选视频 ID
     * @return videoId → 特征（只包含成功读取且解析成功的）
     */
    public Map<Long, VideoFeature> getVideoFeatures(List<Long> ids) {
        Map<Long, VideoFeature> features = new HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return features;
        }

        int batch = Math.max(props.getFeatureBatchSize(), 1);
        try {
            for (int from = 0; from < ids.size(); from += batch) {
                int to = Math.min(from + batch, ids.size());
                List<Long> batchIds = ids.subList(from, to);
                List<String> keys = batchIds.stream()
                        .map(id -> VIDEO_FEATURE_PREFIX + id)
                        .collect(Collectors.toList());

                List<String> values = redisTemplate.opsForValue().multiGet(keys);
                if (values == null) {
                    continue;
                }
                for (int i = 0; i < batchIds.size(); i++) {
                    String json = values.get(i);
                    if (json == null) {
                        continue; // key 不存在 → 淘汰
                    }
                    try {
                        features.put(batchIds.get(i), objectMapper.readValue(json, VideoFeature.class));
                    } catch (Exception e) {
                        log.warn("视频特征 JSON 解析失败, videoId={}, json={}", batchIds.get(i), json);
                    }
                }
            }
        } catch (Exception e) {
            // 降级: 读失败按全部淘汰处理（与 valid-cates fail-closed 语义一致）
            log.warn("Redis 批量读取视频特征失败, 降级为空", e);
            return Collections.emptyMap();
        }
        return features;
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
            // 降级: 不阻塞主流程，下次请求可能重复下发部分视频
            log.warn("Redis 写入下发记录失败, key={}", key, e);
        }
    }

    /**
     * ZADD（score=当前秒）+ 容量裁剪（保留最新 maxSize 个）+ TTL 续期
     */
    private void writeZSet(String key, List<Long> videoIds) {
        double now = System.currentTimeMillis() / 1000.0;
        // 单命令批量写入（原子）：避免并发请求读到"写了一半"的下发记录
        Set<ZSetOperations.TypedTuple<String>> tuples = new LinkedHashSet<>();
        for (Long id : videoIds) {
            tuples.add(new DefaultTypedTuple<>(String.valueOf(id), now));
        }
        redisTemplate.opsForZSet().add(key, tuples);

        Long count = redisTemplate.opsForZSet().zCard(key);
        if (count != null && count > props.getHistoryMaxSize()) {
            redisTemplate.opsForZSet().removeRange(key, 0, count - props.getHistoryMaxSize() - 1);
        }

        redisTemplate.expire(key, props.getHistoryTtlSeconds(), TimeUnit.SECONDS);
    }
}
