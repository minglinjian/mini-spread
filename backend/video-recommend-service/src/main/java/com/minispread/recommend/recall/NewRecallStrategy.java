package com.minispread.recommend.recall;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 新视频召回策略 — 读 Redis video:new ZSet
 * ZSet 由 job-service NewRecallJob 重建（member=videoId, score=修改时间毫秒）
 * 按 score 降序（= 修改时间倒序，最新在前）取前 size 个
 */
@Component
public class NewRecallStrategy extends ZSetRecallStrategy {

    private static final String NAME = "new";
    private static final String NEW_KEY = "video:new";

    public NewRecallStrategy(StringRedisTemplate redisTemplate) {
        super(redisTemplate);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    protected String zsetKey() {
        return NEW_KEY;
    }
}
