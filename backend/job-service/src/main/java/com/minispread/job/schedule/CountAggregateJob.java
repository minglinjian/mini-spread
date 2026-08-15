package com.minispread.job.schedule;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 计数聚合定时任务
 *
 * 每 5 分钟执行一次:
 * 1. 从 t_video_action_log 聚合 play/like/share/fav 计数
 * 2. upsert 写入 t_video_stat 对应计数字段
 * 3. JOIN t_video_info/t_video_stat 按 play_count 重建 Redis 热门 ZSet
 *
 * 说明: 计数是最终一致性的，有 5 分钟延迟
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CountAggregateJob {

    private static final String POPULAR_KEY = "video:popular";

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redisTemplate;

    /**
     * 每 5 分钟执行一次增量聚合
     */
    @Scheduled(fixedDelayString = "${job.aggregate.interval-ms}")
    public void aggregate() {
        log.info("===== 定时聚合开始 =====");

        try {
            // 1. 从日志表聚合各 action 计数
            String sql = "SELECT video_id, action, COUNT(*) AS cnt " +
                    "FROM t_video_action_log " +
                    "GROUP BY video_id, action";
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);

            if (rows.isEmpty()) {
                log.info("无日志数据，跳过聚合");
                return;
            }

            // 2. 按 video_id 汇总各 action 次数
            Map<Long, Map<String, Integer>> videoStats = new HashMap<>();
            for (Map<String, Object> row : rows) {
                Long videoId = ((Number) row.get("video_id")).longValue();
                String action = (String) row.get("action");
                int cnt = ((Number) row.get("cnt")).intValue();

                videoStats.computeIfAbsent(videoId, k -> new HashMap<>())
                        .merge(action, cnt, Integer::sum);
            }

            // 3. upsert 写入 t_video_stat（EXISTS 门控跳过不存在于 t_video_info 的视频，避免孤儿行；新视频可能无统计行，纯 UPDATE 会漏写）
            for (Map.Entry<Long, Map<String, Integer>> entry : videoStats.entrySet()) {
                Long videoId = entry.getKey();
                Map<String, Integer> stats = entry.getValue();

                int likes = stats.getOrDefault("like", 0);
                int shares = stats.getOrDefault("share", 0);
                int favs = stats.getOrDefault("fav", 0);
                int plays = stats.getOrDefault("play", 0);

                jdbcTemplate.update(
                        "INSERT INTO t_video_stat (id, like_count, share_count, fav_count, play_count) " +
                                "SELECT ?, ?, ?, ?, ? " +
                                "WHERE EXISTS (SELECT 1 FROM t_video_info i WHERE i.id = ?) " +
                                "ON DUPLICATE KEY UPDATE " +
                                "like_count = VALUES(like_count), " +
                                "share_count = VALUES(share_count), " +
                                "fav_count = VALUES(fav_count), " +
                                "play_count = VALUES(play_count)",
                        videoId, likes, shares, favs, plays, videoId);
            }

            // 4. 重建 Redis 热门 ZSet（按 play_count 排序，只取已发布视频）
            List<Map<String, Object>> hotList = jdbcTemplate.queryForList(
                    "SELECT v.id, COALESCE(s.play_count, 0) AS play_count " +
                            "FROM t_video_info v " +
                            "LEFT JOIN t_video_stat s ON v.id = s.id " +
                            "WHERE v.status = 1 " +
                            "ORDER BY play_count DESC LIMIT 100");

            Map<Long, Double> scores = new HashMap<>();
            for (Map<String, Object> row : hotList) {
                Long videoId = ((Number) row.get("id")).longValue();
                int playCount = ((Number) row.get("play_count")).intValue();
                scores.put(videoId, (double) playCount);
            }
            updatePopularScores(scores);

            log.info("定时聚合完成: 更新 {} 个视频, 热门缓存 {} 条", videoStats.size(), scores.size());

        } catch (Exception e) {
            log.error("定时聚合失败", e);
        }

        log.info("===== 定时聚合结束 =====");
    }

    /**
     * 更新热门视频 ZSet — 先清空再写入
     */
    private void updatePopularScores(Map<Long, Double> videoScores) {
        try {
            redisTemplate.delete(POPULAR_KEY);
            videoScores.forEach((videoId, score) ->
                    redisTemplate.opsForZSet().add(POPULAR_KEY, String.valueOf(videoId), score));
            log.info("热门视频缓存已更新, 共 {} 条", videoScores.size());
        } catch (Exception e) {
            log.warn("Redis 更新热门视频失败", e);
        }
    }
}
