package com.minispread.recommend.recall;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * NewRecallStrategy 单元测试 — mock Redis，验证基类 ZSet 读取公共逻辑
 */
class NewRecallStrategyTest {

    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);

    @SuppressWarnings("unchecked")
    private final ZSetOperations<String, String> zSetOps = mock(ZSetOperations.class);

    private NewRecallStrategy strategy() {
        when(redisTemplate.opsForZSet()).thenReturn(zSetOps);
        return new NewRecallStrategy(redisTemplate);
    }

    @Test
    void 正常返回按倒序解析的ID列表() {
        when(zSetOps.reverseRange("video:new", 0, 9)).thenReturn(
                new LinkedHashSet<>(Arrays.asList("9", "8", "7")));

        List<Long> ids = strategy().recall(10);

        assertEquals(Arrays.asList(9L, 8L, 7L), ids);
    }

    @Test
    void 脏member跳过不影响其他() {
        when(zSetOps.reverseRange("video:new", 0, 9)).thenReturn(
                new LinkedHashSet<>(Arrays.asList("9", "abc", "7")));

        assertEquals(Arrays.asList(9L, 7L), strategy().recall(10));
    }

    @Test
    void 空ZSet返回空列表() {
        when(zSetOps.reverseRange("video:new", 0, 9)).thenReturn(Collections.emptySet());

        assertTrue(strategy().recall(10).isEmpty());
    }

    @Test
    void key不存在返回null返回空列表() {
        when(zSetOps.reverseRange("video:new", 0, 9)).thenReturn(null);

        assertTrue(strategy().recall(10).isEmpty());
    }

    @Test
    void Redis异常降级空列表() {
        when(redisTemplate.opsForZSet()).thenThrow(new RuntimeException("redis down"));

        // 不走 strategy() helper（其重桩 opsForZSet 会立刻触发异常），直接构造后调 recall，
        // 让异常发生在 recall() 内部的 opsForZSet 调用上，验证基类 catch 降级
        assertTrue(new NewRecallStrategy(redisTemplate).recall(10).isEmpty());
    }
}
