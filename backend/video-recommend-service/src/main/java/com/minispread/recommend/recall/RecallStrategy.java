package com.minispread.recommend.recall;

import java.util.List;

/**
 * 召回策略接口 — 只允许读 Redis，禁止访问 MySQL
 *
 * 扩展方式: 实现本接口并注册为 Spring Bean，再在配置
 * mini-spread.recommend.recall.strategies 中启用
 */
public interface RecallStrategy {

    /** 策略名（与配置中的 name 对应，建议用 Bean 名） */
    String name();

    /** 从 Redis 召回候选视频 ID 列表（按优先级排序） */
    List<Long> recall(int size);
}
