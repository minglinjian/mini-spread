package com.minispread.recommend.recall;

import com.minispread.recommend.concurrent.DeadlineTaskRunner;
import com.minispread.recommend.concurrent.DeadlineTaskRunner.Task;
import com.minispread.recommend.config.RecallProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 召回管理器
 *
 * Spring 自动收集所有 RecallStrategy 实现，按配置启用的策略**并发**执行
 * （整体预算 mini-spread.recommend.recall.timeout-ms），再回到调用线程
 * 按配置顺序串行合并去重 —— 并发只影响耗时，不影响输出顺序。
 *
 * 单路超时/异常降级为跳过（不牵连其他路），全部失败则返回空列表
 * （表现与 Redis 整体不可用一致: feed 为空）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RecallManager {

    private final List<RecallStrategy> strategies;
    private final RecallProperties props;
    private final DeadlineTaskRunner runner;

    /**
     * 执行召回，返回候选视频 ID 列表（去重保序）
     */
    public List<Long> recall() {
        Map<String, RecallStrategy> byName = new HashMap<>();
        for (RecallStrategy s : strategies) {
            byName.put(s.name(), s);
        }

        // 1. 按配置顺序组装任务（未注册的策略直接跳过，不占位）
        List<Task<List<Long>>> tasks = new ArrayList<>();
        for (RecallProperties.Strategy cfg : props.getRecall().getStrategies()) {
            RecallStrategy strategy = byName.get(cfg.getName());
            if (strategy == null) {
                log.warn("配置的召回策略不存在，跳过: {}", cfg.getName());
                continue;
            }
            int size = cfg.getSize();
            tasks.add(Task.of(cfg.getName(), () -> strategy.recall(size)));
        }

        // 2. 并发执行，整体预算 timeout-ms；超时/失败的那一路结果为 null
        List<List<Long>> recalled = runner.runAll(tasks, props.getRecall().getTimeoutMs());

        // 3. 回到调用线程串行合并去重 —— 顺序仍由配置顺序决定
        List<Long> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < recalled.size(); i++) {
            List<Long> ids = recalled.get(i);
            if (ids == null) {
                continue;   // 该路超时/异常/被拒，runner 内已 warn
            }
            for (Long id : ids) {
                if (seen.add(id)) {
                    result.add(id);
                }
            }
            log.info("召回策略[{}] 返回 {} 条，合并后候选 {} 条",
                    tasks.get(i).getLabel(), ids.size(), result.size());
        }
        return result;
    }
}
