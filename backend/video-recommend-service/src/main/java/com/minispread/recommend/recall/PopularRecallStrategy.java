package com.minispread.recommend.recall;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 热门召回策略 — 读 Redis video:popular ZSet
 * ZSet 由 job-service PopularRecallJob 重建（member=videoId, score=play_count）
 * 按 score 降序取前 size 个
 */
@Component
public class PopularRecallStrategy extends ZSetRecallStrategy {

    private static final String NAME = "popular";
    private static final String POPULAR_KEY = "video:popular";

    public PopularRecallStrategy(StringRedisTemplate redisTemplate) {
        super(redisTemplate);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    protected String zsetKey() {
        return POPULAR_KEY;
    }
}
