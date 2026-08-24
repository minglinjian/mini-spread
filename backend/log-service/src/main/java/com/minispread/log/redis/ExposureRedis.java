package com.minispread.log.redis;

import com.minispread.log.config.ExposureProperties;
import com.minispread.log.mq.LogMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.DefaultStringTuple;
import org.springframework.data.redis.connection.StringRedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 曝光索引 — Redis ZSet（消费端批量写入，供推荐侧去重）
 *
 * 与现状语义一致，仅由逐条改为批量:
 * - key: user:exposure:{userId} 或 visitor:exposure:{visitorId}
 *       有 userId 用 userId，否则用 visitorId，只写一个 key
 * - member: video_id, score: 秒级曝光时间戳（倒排）
 * - 容量超限按时间保留最新 maxSize 个，TTL 每次写入续期
 * - Redis 失败仅告警降级，不影响日志落库与 ACK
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
     * 批量记录曝光（消费端调用）
     * 按 key 聚合后 pipeline: 每 key 一次 ZADD(多 member) + ZCARD + EXPIRE
     * 拿回 zCard 后仅对超限 key 补发 removeRange
     */
    public void recordBatch(List<LogMessage> exposures) {
        if (exposures == null || exposures.isEmpty()) {
            return;
        }
        Map<String, Map<String, Double>> grouped = groupExposures(exposures);
        if (grouped.isEmpty()) {
            return;
        }
        try {
            // 一次 pipeline 发出全部命令（顺序: 每 key ZADD, ZCARD, EXPIRE）
            List<Object> results = redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
                StringRedisConnection c = (StringRedisConnection) connection;
                for (Map.Entry<String, Map<String, Double>> e : grouped.entrySet()) {
                    // StringRedisConnection#zAdd 无 Map 重载，转 Set<StringTuple>（DefaultStringTuple 为该接口实现）
                    Set<StringRedisConnection.StringTuple> tuples = new HashSet<>();
                    for (Map.Entry<String, Double> member : e.getValue().entrySet()) {
                        tuples.add(new DefaultStringTuple(member.getKey(), member.getValue()));
                    }
                    c.zAdd(e.getKey(), tuples);
                    c.zCard(e.getKey());
                    c.expire(e.getKey(), props.getTtlSeconds());
                }
                return null;
            });
            // 结果与命令顺序一致: 每 key 3 个结果，第 2 个是 zCard；超限的补裁剪
            int i = 0;
            for (String key : grouped.keySet()) {
                Object zcard = results.get(i * 3 + 1);
                if (zcard instanceof Long) {
                    long count = (Long) zcard;
                    if (count > props.getMaxSize()) {
                        redisTemplate.opsForZSet().removeRange(key, 0, count - props.getMaxSize() - 1);
                    }
                }
                i++;
            }
        } catch (Exception e) {
            log.warn("Redis 批量写入曝光失败, 条数={}", exposures.size(), e);
        }
    }

    /**
     * 按 key 聚合曝光消息 → (key → (member=videoId, score=秒级曝光时间戳))
     * 静态纯函数（可独立单测）; 身份缺失或 videoId 非法直接跳过
     */
    public static Map<String, Map<String, Double>> groupExposures(List<LogMessage> exposures) {
        Map<String, Map<String, Double>> grouped = new LinkedHashMap<>();
        for (LogMessage m : exposures) {
            Long videoId = m.getVideoId();
            if (videoId == null || videoId <= 0) {
                continue;
            }
            String key;
            if (m.getUserId() != null && m.getUserId() > 0) {
                key = USER_PREFIX + m.getUserId();
            } else if (m.getVisitorId() != null && !m.getVisitorId().isEmpty()) {
                key = VISITOR_PREFIX + m.getVisitorId();
            } else {
                continue;
            }
            grouped.computeIfAbsent(key, k -> new LinkedHashMap<>())
                    .put(String.valueOf(videoId), m.getTs() / 1000.0);
        }
        return grouped;
    }
}
