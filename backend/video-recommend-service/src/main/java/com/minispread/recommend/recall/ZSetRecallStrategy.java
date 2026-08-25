package com.minispread.recommend.recall;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * ZSet 召回策略抽象基类 — 公共逻辑: reverseRange 倒序取前 size 个 member，
 * 逐个解析为 Long（跳过脏数据，如带 BOM 的 member），Redis 故障降级空列表
 *
 * 子类只需提供: name()（RecallStrategy 声明）+ zsetKey()
 * 注意: 子类不用 Lombok 构造器（Lombok 不会推断父类构造参数），写显式构造器
 */
@Slf4j
@RequiredArgsConstructor
public abstract class ZSetRecallStrategy implements RecallStrategy {

    private final StringRedisTemplate redisTemplate;

    /** 该策略读取的 ZSet key */
    protected abstract String zsetKey();

    @Override
    public List<Long> recall(int size) {
        try {
            Set<String> idSet = redisTemplate.opsForZSet().reverseRange(zsetKey(), 0, size - 1);
            if (idSet == null || idSet.isEmpty()) {
                log.warn("召回策略[{}]: {} 为空", name(), zsetKey());
                return Collections.emptyList();
            }
            // 逐个解析，跳过脏数据（如带 BOM 的 member），不让单个脏成员拖垮整个接口
            List<Long> ids = new ArrayList<>();
            for (String id : idSet) {
                try {
                    ids.add(Long.parseLong(id));
                } catch (NumberFormatException e) {
                    log.warn("召回策略[{}]: 跳过非法成员: {}", name(), id);
                }
            }
            return ids;
        } catch (Exception e) {
            log.warn("召回策略[{}]: Redis 读取失败", name(), e);
            return Collections.emptyList();
        }
    }
}
