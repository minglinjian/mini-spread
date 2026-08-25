package com.minispread.recommend.recall;

import com.minispread.recommend.concurrent.DeadlineTaskRunner;
import com.minispread.recommend.config.RecallProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RecallManager 单元测试 — 验证多策略并发召回、按配置顺序合并、去重保序、
 * 未知策略跳过、单路超时降级
 */
class RecallManagerTest {

    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final DeadlineTaskRunner runner = new DeadlineTaskRunner(pool);

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    /** 返回固定 ID 列表的假策略，可指定耗时（模拟慢 Redis） */
    private static class FakeStrategy implements RecallStrategy {
        private final String name;
        private final List<Long> ids;
        private final long delayMs;

        FakeStrategy(String name, List<Long> ids) {
            this(name, ids, 0);
        }

        FakeStrategy(String name, List<Long> ids, long delayMs) {
            this.name = name;
            this.ids = ids;
            this.delayMs = delayMs;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public List<Long> recall(int size) {
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return ids;
        }
    }

    /** 按配置名列表构造 RecallProperties（超时用默认 400ms） */
    private RecallProperties props(String... names) {
        return props(400, names);
    }

    /** 按配置名列表 + 指定召回超时构造 RecallProperties */
    private RecallProperties props(long timeoutMs, String... names) {
        RecallProperties p = new RecallProperties();
        p.getRecall().setTimeoutMs(timeoutMs);
        List<RecallProperties.Strategy> strategies = new ArrayList<>();
        for (String name : names) {
            RecallProperties.Strategy s = new RecallProperties.Strategy();
            s.setName(name);
            s.setSize(20);
            strategies.add(s);
        }
        p.getRecall().setStrategies(strategies);
        return p;
    }

    private RecallManager manager(RecallProperties props, RecallStrategy... strategies) {
        return new RecallManager(Arrays.asList(strategies), props, runner);
    }

    @Test
    void 多策略按配置顺序合并去重保序() {
        RecallManager manager = manager(props("new", "popular"),
                new FakeStrategy("new", Arrays.asList(3L, 1L, 2L)),
                new FakeStrategy("popular", Arrays.asList(2L, 4L, 5L)));

        assertEquals(Arrays.asList(3L, 1L, 2L, 4L, 5L), manager.recall());
    }

    @Test
    void 配置顺序决定输出顺序() {
        RecallManager manager = manager(props("popular", "new"),
                new FakeStrategy("new", Arrays.asList(1L, 2L)),
                new FakeStrategy("popular", Arrays.asList(3L, 4L)));

        assertEquals(Arrays.asList(3L, 4L, 1L, 2L), manager.recall());
    }

    @Test
    void 配置不存在的策略跳过() {
        RecallManager manager = manager(props("new", "ghost", "popular"),
                new FakeStrategy("popular", Arrays.asList(3L)));

        assertEquals(Arrays.asList(3L), manager.recall());
    }

    @Test
    void 无策略配置返回空列表() {
        RecallManager manager = manager(props(),
                new FakeStrategy("popular", Arrays.asList(3L)));

        assertTrue(manager.recall().isEmpty());
    }

    @Test
    void 策略超时被跳过其余策略结果照常合并() {
        RecallManager manager = manager(props(200, "new", "popular"),
                new FakeStrategy("new", Arrays.asList(1L, 2L), 600),  // 远超预算
                new FakeStrategy("popular", Arrays.asList(3L, 4L)));

        assertEquals(Arrays.asList(3L, 4L), manager.recall());
    }

    @Test
    void 多路并发执行且输出顺序仍由配置顺序决定() {
        // 两路各 150ms: 串行需 300ms，并发只需 ~150ms
        RecallManager manager = manager(props(400, "new", "popular"),
                new FakeStrategy("new", Arrays.asList(1L, 2L), 150),
                new FakeStrategy("popular", Arrays.asList(3L, 4L), 150));

        long start = System.nanoTime();
        List<Long> ids = manager.recall();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(Arrays.asList(1L, 2L, 3L, 4L), ids);
        assertTrue(elapsedMs < 250, "两路应并发执行，实际 " + elapsedMs + "ms");
    }
}
