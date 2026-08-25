package com.minispread.recommend.recall;

import com.minispread.recommend.config.RecallProperties;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RecallManager 单元测试 — 验证多策略按配置顺序合并、去重保序、未知策略跳过
 */
class RecallManagerTest {

    /** 返回固定 ID 列表的假策略 */
    private static class FakeStrategy implements RecallStrategy {
        private final String name;
        private final List<Long> ids;

        FakeStrategy(String name, List<Long> ids) {
            this.name = name;
            this.ids = ids;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public List<Long> recall(int size) {
            return ids;
        }
    }

    /** 按配置名列表构造 RecallProperties */
    private RecallProperties props(String... names) {
        RecallProperties p = new RecallProperties();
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

    @Test
    void 多策略按配置顺序合并去重保序() {
        RecallManager manager = new RecallManager(Arrays.asList(
                new FakeStrategy("new", Arrays.asList(3L, 1L, 2L)),
                new FakeStrategy("popular", Arrays.asList(2L, 4L, 5L))),
                props("new", "popular"));

        assertEquals(Arrays.asList(3L, 1L, 2L, 4L, 5L), manager.recall());
    }

    @Test
    void 配置顺序决定输出顺序() {
        RecallManager manager = new RecallManager(Arrays.asList(
                new FakeStrategy("new", Arrays.asList(1L, 2L)),
                new FakeStrategy("popular", Arrays.asList(3L, 4L))),
                props("popular", "new"));

        assertEquals(Arrays.asList(3L, 4L, 1L, 2L), manager.recall());
    }

    @Test
    void 配置不存在的策略跳过() {
        RecallManager manager = new RecallManager(Arrays.asList(
                new FakeStrategy("popular", Arrays.asList(3L))),
                props("new", "ghost", "popular"));

        assertEquals(Arrays.asList(3L), manager.recall());
    }

    @Test
    void 无策略配置返回空列表() {
        RecallManager manager = new RecallManager(
                Arrays.asList(new FakeStrategy("popular", Arrays.asList(3L))),
                props());

        assertTrue(manager.recall().isEmpty());
    }
}
