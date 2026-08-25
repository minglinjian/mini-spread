package com.minispread.job.recall;

/**
 * 召回模块契约 — 每个实现 = 一个独立 @Scheduled 组件，只负责一个 Redis 召回 ZSet
 *
 * 约定:
 * - 实现类用 @ConditionalOnProperty(name = "job.recall.<模块>.interval-ms") 做开关:
 *   配置块存在 = 启用，删除配置块 = 停用。必须锚定叶子键 interval-ms——
 *   @ConditionalOnProperty 是 Environment.containsProperty 精确匹配，
 *   YAML 嵌套块扁平化后只有叶子键，job.recall.<模块> 中间键不存在，条件永远为 false
 * - execute() 上挂 @Scheduled(fixedDelayString = "${job.recall.<模块>.interval-ms}")
 * - 方法内部自带 try/catch，单模块失败不影响其他模块
 */
public interface RecallModule {

    /** 执行一轮召回缓存重建 */
    void execute();
}
