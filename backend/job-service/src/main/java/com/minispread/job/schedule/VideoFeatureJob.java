package com.minispread.job.schedule;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minispread.job.dto.VideoFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 视频特征缓存定时任务
 *
 * 每 10 分钟执行一次:
 * keyset 分页遍历 t_video_info（仅 status=1 已发布视频），
 * 将特征写入 Redis: SET video:feature:{video_id} {"cate":..,"keyword":..} EX 7天
 * 供 video-recommend-service 在召回后做分类白名单过滤（避免过滤阶段读 MySQL）
 *
 * 说明:
 * - keyset 分页（id > lastId）替代 OFFSET: 避免遍历期间数据变动导致翻页错位
 * - 只写 status=1 的视频，故 JSON 不含 status 字段
 * - 每批用 pipeline 批量 SET（单条 SET 太慢）；序列化失败的单条跳过，不拖垮整批
 * - 下架视频的陈旧 key 不主动清理: TTL 自然过期 + 推荐侧 MySQL status 复核兜底
 * - 遍历期间新上架的视频本轮可能漏写，下轮（10 分钟后）补齐，最终一致
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VideoFeatureJob {

    /** 视频特征缓存 key 前缀（与 video-recommend-service 约定的 Redis key） */
    private static final String FEATURE_KEY_PREFIX = "video:feature:";

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Value("${job.feature.batch-size}")
    private int batchSize;

    @Value("${job.feature.ttl-seconds}")
    private long ttlSeconds;

    /**
     * 每 10 分钟全量重写视频特征缓存
     */
    @Scheduled(fixedDelayString = "${job.feature.interval-ms}")
    public void refreshFeatures() {
        log.info("===== 视频特征刷新开始 =====");
        int total = 0;
        long lastId = 0L;

        try {
            while (true) {
                List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                        "SELECT id, cate, keyword FROM t_video_info " +
                                "WHERE status = 1 AND id > ? ORDER BY id LIMIT ?",
                        lastId, batchSize);
                if (rows.isEmpty()) {
                    break;
                }

                // 本批特征序列化为 JSON（失败的单条跳过，不拖垮整批）
                Map<Long, String> featureJsons = new HashMap<>();
                for (Map<String, Object> row : rows) {
                    long videoId = ((Number) row.get("id")).longValue();
                    try {
                        featureJsons.put(videoId, objectMapper.writeValueAsString(
                                new VideoFeature((String) row.get("cate"), (String) row.get("keyword"))));
                    } catch (Exception e) {
                        log.warn("视频特征序列化失败, videoId={}", videoId, e);
                    }
                }

                // pipeline 批量写入: SET video:feature:{id} json EX ttl
                // （SessionCallback.execute 是泛型方法，不能用 lambda，需匿名内部类）
                redisTemplate.executePipelined(new SessionCallback<Object>() {
                    @Override
                    @SuppressWarnings({"unchecked", "rawtypes"})
                    public <K, V> Object execute(RedisOperations<K, V> operations) throws DataAccessException {
                        // 原始类型绕过 K/V 泛型（StringRedisTemplate 实际读写均为 String）
                        RedisOperations rawOps = operations;
                        for (Map.Entry<Long, String> entry : featureJsons.entrySet()) {
                            rawOps.opsForValue().set(
                                    FEATURE_KEY_PREFIX + entry.getKey(), entry.getValue(),
                                    ttlSeconds, TimeUnit.SECONDS);
                        }
                        return null;
                    }
                });

                total += rows.size();
                lastId = ((Number) rows.get(rows.size() - 1).get("id")).longValue();
                log.info("视频特征写入批次完成: {} 条, 游标 id={}", rows.size(), lastId);
            }

            log.info("视频特征刷新完成, 共写入 {} 条", total);
        } catch (Exception e) {
            log.error("视频特征刷新失败", e);
        }

        log.info("===== 视频特征刷新结束 =====");
    }
}
