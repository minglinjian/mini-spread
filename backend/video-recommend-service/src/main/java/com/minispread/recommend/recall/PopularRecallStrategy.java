package com.minispread.recommend.recall;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 热门召回策略 — 读 Redis video:popular ZSet
 * ZSet 由 job-service 每 5 分钟重建（member=videoId, score=play_count）
 * 按 score 降序取前 size 个
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PopularRecallStrategy implements RecallStrategy {

    private static final String NAME = "popular";
    private static final String POPULAR_KEY = "video:popular";

    private final StringRedisTemplate redisTemplate;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<Long> recall(int size) {
        try {
            Set<String> idSet = redisTemplate.opsForZSet().reverseRange(POPULAR_KEY, 0, size - 1);
            if (idSet == null || idSet.isEmpty()) {
                log.warn("召回策略[popular]: video:popular 为空");
                return Collections.emptyList();
            }
            // 逐个解析，跳过脏数据（如带 BOM 的 member），不让单个脏成员拖垮整个接口
            List<Long> ids = new ArrayList<>();
            for (String id : idSet) {
                try {
                    ids.add(Long.parseLong(id));
                } catch (NumberFormatException e) {
                    log.warn("召回策略[popular]: 跳过非法成员: {}", id);
                }
            }
            return ids;
        } catch (Exception e) {
            log.warn("召回策略[popular]: Redis 读取失败", e);
            return Collections.emptyList();
        }
    }
}
