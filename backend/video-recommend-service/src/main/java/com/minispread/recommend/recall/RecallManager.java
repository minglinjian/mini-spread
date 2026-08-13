package com.minispread.recommend.recall;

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
 * Spring 自动收集所有 RecallStrategy 实现，
 * 按配置顺序执行启用的策略，合并去重（保持先后顺序）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RecallManager {

    private final List<RecallStrategy> strategies;
    private final RecallProperties props;

    /**
     * 执行召回，返回候选视频 ID 列表（去重保序）
     */
    public List<Long> recall() {
        Map<String, RecallStrategy> byName = new HashMap<>();
        for (RecallStrategy s : strategies) {
            byName.put(s.name(), s);
        }

        List<Long> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();

        for (RecallProperties.Strategy cfg : props.getRecall().getStrategies()) {
            RecallStrategy strategy = byName.get(cfg.getName());
            if (strategy == null) {
                log.warn("配置的召回策略不存在，跳过: {}", cfg.getName());
                continue;
            }
            List<Long> ids = strategy.recall(cfg.getSize());
            for (Long id : ids) {
                if (seen.add(id)) {
                    result.add(id);
                }
            }
            log.info("召回策略[{}] 返回 {} 条，合并后候选 {} 条", cfg.getName(), ids.size(), result.size());
        }
        return result;
    }
}
