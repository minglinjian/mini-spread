package com.minispread.log.redis;

import com.minispread.log.config.ExposureProperties;
import com.minispread.log.mq.LogMessage;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * ExposureRedis.recordBatch 的 pipeline 编排测试
 *
 * mock executePipelined 直接短路返回伪造结果（callback 不执行），
 * 锁定「每 key 恰好 3 条命令、第 2 条是 zCard」的隐式不变量与超限裁剪分支
 */
@SuppressWarnings({"unchecked", "null"})  // Mockito 泛型 matcher 的 unchecked/null-safety 警告（JDT 层面，javac 不报）
class ExposureRedisBatchTest {

    private ExposureProperties props(int maxSize) {
        ExposureProperties p = new ExposureProperties();
        p.setMaxSize(maxSize);
        p.setTtlSeconds(604800);
        return p;
    }

    private LogMessage exposure(Long userId, Long videoId) {
        return new LogMessage("action", userId, "vis", videoId, "exposure",
                null, null, null, null, null, "ip", 2000L);
    }

    @Test
    void 超限触发裁剪() {
        StringRedisTemplate rt = mock(StringRedisTemplate.class);
        ZSetOperations<String, String> ops = mock(ZSetOperations.class);
        when(rt.opsForZSet()).thenReturn(ops);
        // 每 key 3 个结果: ZADD(占位 null), ZCARD=600(超 maxSize 500), EXPIRE
        List<Object> results = Arrays.asList(null, 600L, null);
        when(rt.executePipelined(any(RedisCallback.class))).thenReturn(results);

        ExposureRedis redis = new ExposureRedis(rt, props(500));
        redis.recordBatch(Arrays.asList(exposure(1L, 5L)));

        // count - maxSize - 1 = 600 - 500 - 1 = 99（score 升序移除最旧）
        verify(ops, times(1)).removeRange("user:exposure:1", 0, 99);
    }

    @Test
    void 未超限不裁剪() {
        StringRedisTemplate rt = mock(StringRedisTemplate.class);
        List<Object> results = Arrays.asList(null, 100L, null);
        when(rt.executePipelined(any(RedisCallback.class))).thenReturn(results);

        ExposureRedis redis = new ExposureRedis(rt, props(500));
        redis.recordBatch(Arrays.asList(exposure(1L, 5L)));

        verify(rt, never()).opsForZSet();
    }

    @Test
    void 空列表不发pipeline() {
        StringRedisTemplate rt = mock(StringRedisTemplate.class);
        ExposureRedis redis = new ExposureRedis(rt, props(500));
        redis.recordBatch(Collections.<LogMessage>emptyList());
        verify(rt, never()).executePipelined(any(RedisCallback.class));
    }

    @Test
    void 异常时告警不抛() {
        StringRedisTemplate rt = mock(StringRedisTemplate.class);
        when(rt.executePipelined(any(RedisCallback.class)))
                .thenThrow(new RuntimeException("redis down"));
        ExposureRedis redis = new ExposureRedis(rt, props(500));
        redis.recordBatch(Arrays.asList(exposure(1L, 5L)));  // 不抛即通过
    }
}
