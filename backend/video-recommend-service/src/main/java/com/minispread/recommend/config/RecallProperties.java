package com.minispread.recommend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 推荐配置
 *
 * mini-spread.recommend.history-ttl-hours     下发历史 TTL（小时），默认 1
 * mini-spread.recommend.recall.strategies[]   启用的召回策略列表（按配置顺序执行）
 *   - name: popular                           策略名（= RecallStrategy.name()）
 *     size: 20                                该策略召回数量
 */
@Data
@Component
@ConfigurationProperties(prefix = "mini-spread.recommend")
public class RecallProperties {

    /** 下发历史 TTL（小时） */
    private int historyTtlHours = 1;

    private Recall recall = new Recall();

    @Data
    public static class Recall {
        private List<Strategy> strategies = new ArrayList<>();
    }

    @Data
    public static class Strategy {
        private String name;
        private int size = 20;
    }
}
