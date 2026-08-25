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
 * 新视频召回任务（独立调度）
 *
 * 每轮:
 * 1. 查 t_video_info: status=1 且 updated_at 在时间窗口内
 *    （上传/编辑/上架 status 0→1 都会刷新 updated_at，最贴合「新内容」语义）
 * 2. 按修改时间倒序取前 max-size 个
 * 3. Redis: DEL video:new 后 ZADD（member=videoId, score=修改时间毫秒，倒序 = 最新在前）
 *
 * 说明:
 * - 供 video-recommend-service 的 new 召回策略 reverseRange 读取
 * - 配置块存在 = 启用（删块 = 停用）；块内属性必须齐全，缺失启动失败
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "job.recall.new.interval-ms")
public class NewRecallJob implements RecallModule {

    private static final String NEW_KEY = "video:new";
    private static final long DAY_MILLIS = 24L * 60 * 60 * 1000;

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redisTemplate;

    @Value("${job.recall.new.window-days}")
    private int windowDays;

    @Value("${job.recall.new.max-size}")
    private int maxSize;

    @Scheduled(fixedDelayString = "${job.recall.new.interval-ms}")
    @Override
    public void execute() {
        log.info("===== 新视频召回重建开始 =====");
        try {
            Timestamp windowStart = new Timestamp(System.currentTimeMillis() - windowDays * DAY_MILLIS);

            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT id, UNIX_TIMESTAMP(updated_at) * 1000 AS score " +
                            "FROM t_video_info " +
                            "WHERE status = 1 AND updated_at >= ? " +
                            "ORDER BY updated_at DESC LIMIT ?",
                    windowStart, maxSize);

            redisTemplate.delete(NEW_KEY);
            for (Map<String, Object> row : rows) {
                Long videoId = ((Number) row.get("id")).longValue();
                double score = ((Number) row.get("score")).doubleValue();
                redisTemplate.opsForZSet().add(NEW_KEY, String.valueOf(videoId), score);
            }
            log.info("新视频召回重建完成: 写入 {} 条", rows.size());
        } catch (Exception e) {
            log.error("新视频召回重建失败", e);
        }
        log.info("===== 新视频召回重建结束 =====");
    }
}
