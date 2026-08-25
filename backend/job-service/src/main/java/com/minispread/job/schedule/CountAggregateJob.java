package com.minispread.job.schedule;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 计数聚合定时任务（纯统计，与召回解耦）
 *
 * 每 5 分钟执行一次:
 * 1. 从 t_video_action_log 聚合 play 计数（分享已改为只写 t_share_log，不再参与计数）
 * 2. upsert 写入 t_video_stat 对应计数字段
 *
 * 说明:
 * - 计数是最终一致性的，有 5 分钟延迟
 * - 热门召回 ZSet 的重建已拆到 recall/PopularRecallJob，本类只负责统计落库
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CountAggregateJob {

    private final JdbcTemplate jdbcTemplate;

    /**
     * 每 5 分钟执行一次增量聚合
     */
    @Scheduled(fixedDelayString = "${job.aggregate.interval-ms}")
    public void aggregate() {
        log.info("===== 定时聚合开始 =====");

        try {
            // 1. 从日志表聚合 play 计数（share 已归因到 t_share_log，不再参与计数）
            String sql = "SELECT video_id, COUNT(*) AS cnt " +
                    "FROM t_video_action_log " +
                    "WHERE action = 'play' " +
                    "GROUP BY video_id";
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);

            if (rows.isEmpty()) {
                log.info("无日志数据，跳过聚合");
                return;
            }

            // 2. 按 video_id 汇总播放次数
            Map<Long, Integer> videoStats = new HashMap<>();
            for (Map<String, Object> row : rows) {
                Long videoId = ((Number) row.get("video_id")).longValue();
                int cnt = ((Number) row.get("cnt")).intValue();

                videoStats.merge(videoId, cnt, (a, b) -> a + b);
            }

            // 3. upsert 写入 t_video_stat（EXISTS 门控跳过不存在于 t_video_info 的视频，避免孤儿行；新视频可能无统计行，纯 UPDATE 会漏写）
            for (Map.Entry<Long, Integer> entry : videoStats.entrySet()) {
                Long videoId = entry.getKey();
                int plays = entry.getValue();

                jdbcTemplate.update(
                        "INSERT INTO t_video_stat (id, play_count) " +
                                "SELECT ?, ? " +
                                "WHERE EXISTS (SELECT 1 FROM t_video_info i WHERE i.id = ?) " +
                                "ON DUPLICATE KEY UPDATE " +
                                "play_count = VALUES(play_count)",
                        videoId, plays, videoId);
            }

            log.info("定时聚合完成: 更新 {} 个视频", videoStats.size());

        } catch (Exception e) {
            log.error("定时聚合失败", e);
        }

        log.info("===== 定时聚合结束 =====");
    }
}
