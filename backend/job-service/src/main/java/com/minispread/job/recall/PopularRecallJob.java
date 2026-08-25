package com.minispread.job.recall;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

/**
 * 热门召回任务（独立调度）
 *
 * 每轮:
 * 1. JOIN t_video_info/t_video_stat，取 status=1 且 stat 在时间窗口内活跃的视频
 * 2. 按 play_count 倒序取前 max-size 个
 * 3. Redis: DEL video:popular 后 ZADD（member=videoId, score=play_count）
 *
 * 说明:
 * - 时间窗口: stat.updated_at ≥ now - window-days 天（有播放即每轮聚合刷新；30 天外无播放则退出热门）
 * - 无播放历史的视频没有 stat 行，不进热门
 * - 配置块存在 = 启用（删块 = 停用）；块内属性必须齐全，缺失启动失败
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "job.recall.popular.interval-ms")
public class PopularRecallJob implements RecallModule {

    private static final String POPULAR_KEY = "video:popular";
    private static final long DAY_MILLIS = 24L * 60 * 60 * 1000;

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redisTemplate;

    @Value("${job.recall.popular.window-days}")
    private int windowDays;

    @Value("${job.recall.popular.max-size}")
    private int maxSize;

    @Scheduled(fixedDelayString = "${job.recall.popular.interval-ms}")
    @Override
    public void execute() {
        log.info("===== 热门召回重建开始 =====");
        try {
            // 时间窗口起点（Java 侧计算，避免 SQL 方言差异）
            Timestamp windowStart = new Timestamp(System.currentTimeMillis() - windowDays * DAY_MILLIS);

            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT v.id, s.play_count " +
                            "FROM t_video_info v " +
                            "INNER JOIN t_video_stat s ON v.id = s.id " +
                            "WHERE v.status = 1 AND s.updated_at >= ? " +
                            "ORDER BY s.play_count DESC LIMIT ?",
                    windowStart, maxSize);

            // 先 DEL 后 ZADD（即使窗口内无候选也要清空，避免陈旧成员残留）
            redisTemplate.delete(POPULAR_KEY);
            for (Map<String, Object> row : rows) {
                Long videoId = ((Number) row.get("id")).longValue();
                double playCount = ((Number) row.get("play_count")).doubleValue();
                redisTemplate.opsForZSet().add(POPULAR_KEY, String.valueOf(videoId), playCount);
            }
            log.info("热门召回重建完成: 写入 {} 条", rows.size());
        } catch (Exception e) {
            log.error("热门召回重建失败", e);
        }
        log.info("===== 热门召回重建结束 =====");
    }
}
