package com.minispread.recommend.cache;

import com.minispread.recommend.concurrent.DeadlineTaskRunner;
import com.minispread.recommend.config.RecallProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * HistoryLoader 单元测试 — mock VideoCache，验证按身份选 key、并发读取、
 * 合并去重、单份超时降级为空集
 */
class HistoryLoaderTest {

    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final DeadlineTaskRunner runner = new DeadlineTaskRunner(pool);
    private final VideoCache videoCache = mock(VideoCache.class);

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    private static Set<Long> set(Long... ids) {
        return new HashSet<>(Arrays.asList(ids));
    }

    private HistoryLoader loader(long timeoutMs) {
        RecallProperties props = new RecallProperties();
        props.setHistoryTimeoutMs(timeoutMs);
        return new HistoryLoader(videoCache, props, runner);
    }

    /** 四份数据各给一组互不相交的 ID，便于断言实际读了哪几份 */
    private void stubAllFour() {
        when(videoCache.getExposedVideoIds(1L)).thenReturn(set(11L));
        when(videoCache.getSeenVideoIds(1L)).thenReturn(set(12L));
        when(videoCache.getExposedVideoIdsByVisitor("v1")).thenReturn(set(21L));
        when(videoCache.getSeenVideoIdsByVisitor("v1")).thenReturn(set(22L));
    }

    @Test
    void 有userId时只合并user的曝光与下发() {
        stubAllFour();

        assertEquals(set(11L, 12L), loader(400).load(1L, null));
    }

    @Test
    void 无userId时只合并visitor的曝光与下发() {
        stubAllFour();

        assertEquals(set(21L, 22L), loader(400).load(null, "v1"));
    }

    @Test
    void 两种身份都有时合并四份并去重() {
        stubAllFour();
        // user 下发与 visitor 曝光重叠，验证去重
        when(videoCache.getSeenVideoIds(1L)).thenReturn(set(21L));

        assertEquals(set(11L, 21L, 22L), loader(400).load(1L, "v1"));
    }

    @Test
    void 无任何身份返回空集() {
        assertTrue(loader(400).load(null, null).isEmpty());
        assertTrue(loader(400).load(0L, "").isEmpty());
    }

    @Test
    void 某份超时按空集处理其余份照常合并() {
        stubAllFour();
        when(videoCache.getExposedVideoIds(1L)).thenAnswer(invocation -> {
            Thread.sleep(600);   // 远超预算
            return set(11L);
        });

        // 预算 200ms: 曝光那份丢弃，下发那份照常
        assertEquals(set(12L), loader(200).load(1L, null));
    }

    @Test
    void 四份并发读取而非串行() {
        // 四份各 150ms: 串行需 600ms 必然超预算，并发只需 ~150ms
        when(videoCache.getExposedVideoIds(1L)).thenAnswer(slow(11L));
        when(videoCache.getSeenVideoIds(1L)).thenAnswer(slow(12L));
        when(videoCache.getExposedVideoIdsByVisitor("v1")).thenAnswer(slow(21L));
        when(videoCache.getSeenVideoIdsByVisitor("v1")).thenAnswer(slow(22L));

        long start = System.nanoTime();
        Set<Long> history = loader(400).load(1L, "v1");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(set(11L, 12L, 21L, 22L), history);
        assertTrue(elapsedMs < 300, "四份应并发读取，实际 " + elapsedMs + "ms");
    }

    private static org.mockito.stubbing.Answer<Set<Long>> slow(Long id) {
        return invocation -> {
            Thread.sleep(150);
            return set(id);
        };
    }
}
