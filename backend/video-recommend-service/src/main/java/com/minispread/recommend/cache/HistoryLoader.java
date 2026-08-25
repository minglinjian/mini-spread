package com.minispread.recommend.cache;

import com.minispread.recommend.concurrent.DeadlineTaskRunner;
import com.minispread.recommend.concurrent.DeadlineTaskRunner.Task;
import com.minispread.recommend.config.RecallProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 去重数据加载器 — 并发读取曝光 + 下发两类 ZSet 并合并为一个集合
 *
 * 按身份选 key（与写入侧一致）: 有 userId 读 user 两份，有 visitorId 读 visitor 两份；
 * token 里两者互斥，同时传入时四份全读（防御性保留）。
 *
 * 并发执行，整体预算 mini-spread.recommend.history-timeout-ms；
 * 某一份超时/异常按空集处理 —— 后果是那部分已看过的视频可能被重复下发，
 * 与 VideoCache 内部「Redis 读失败降级为空集」的后果一致，不阻塞推荐。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HistoryLoader {

    private final VideoCache videoCache;
    private final RecallProperties props;
    private final DeadlineTaskRunner runner;

    /**
     * 读取该身份下的全部去重数据（曝光 + 下发）
     *
     * @return 已看过的视频 ID 集合；无身份或全部读取失败时为空集
     */
    public Set<Long> load(Long userId, String visitorId) {
        List<Task<Set<Long>>> tasks = new ArrayList<>();
        if (userId != null && userId > 0) {
            tasks.add(Task.of("user:exposure", () -> videoCache.getExposedVideoIds(userId)));
            tasks.add(Task.of("user:history", () -> videoCache.getSeenVideoIds(userId)));
        }
        if (visitorId != null && !visitorId.isEmpty()) {
            tasks.add(Task.of("visitor:exposure", () -> videoCache.getExposedVideoIdsByVisitor(visitorId)));
            tasks.add(Task.of("visitor:history", () -> videoCache.getSeenVideoIdsByVisitor(visitorId)));
        }
        if (tasks.isEmpty()) {
            return Collections.emptySet();
        }

        Set<Long> history = new HashSet<>();
        for (Set<Long> ids : runner.runAll(tasks, props.getHistoryTimeoutMs())) {
            if (ids != null) {
                history.addAll(ids);   // null = 该份超时/异常，runner 内已 warn
            }
        }
        return history;
    }
}
