package com.minispread.recommend.concurrent;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * 并发任务收割器 — 一次提交多个任务，整体只等一个 deadline
 *
 * 语义:
 *   - 全部任务并发提交到 {@link RecommendExecutorConfig} 的线程池，整体最多阻塞 timeoutMs
 *     （deadline 在提交前记录，线程池排队等待也计入预算，与任务数量无关）
 *   - 返回列表与入参任务列表**一一对应且保序**，调用方据此按原顺序合并
 *   - 单个任务超时 / 抛异常 / 被线程池拒绝 → 该位置为 null（降级跳过），不牵连其他任务
 *   - 已完成的任务即使预算已耗尽仍能取到结果（CompletableFuture.get 先查结果再判超时）
 *
 * 用于推荐链路的两处并发只读 Redis: 多路召回、去重数据读取
 */
@Slf4j
@Component
public class DeadlineTaskRunner {

    private final Executor executor;

    public DeadlineTaskRunner(@Qualifier(RecommendExecutorConfig.BEAN_NAME) Executor executor) {
        this.executor = executor;
    }

    /**
     * 并发执行全部任务并在整体 deadline 内收割
     *
     * @param tasks     待执行任务（带标签，仅用于降级日志）
     * @param timeoutMs 整体超时预算（毫秒）
     * @return 与 tasks 等长且同序的结果；失败/超时/被拒的位置为 null
     */
    public <T> List<T> runAll(List<Task<T>> tasks, long timeoutMs) {
        if (tasks == null || tasks.isEmpty()) {
            return Collections.emptyList();
        }
        // deadline 在提交前记录: 排队等待也算进整体预算
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);

        List<CompletableFuture<T>> futures = new ArrayList<>(tasks.size());
        for (Task<T> task : tasks) {
            try {
                futures.add(CompletableFuture.supplyAsync(task.supplier, executor));
            } catch (RejectedExecutionException e) {
                // 线程池饱和（AbortPolicy）: 放弃该任务，其余任务照常提交
                log.warn("并发任务[{}] 被线程池拒绝，降级跳过", task.label);
                futures.add(null);
            }
        }

        List<T> results = new ArrayList<>(tasks.size());
        for (int i = 0; i < futures.size(); i++) {
            results.add(await(futures.get(i), tasks.get(i).label, deadline, timeoutMs));
        }
        return results;
    }

    /**
     * 在剩余预算内等待单个任务，任何失败都降级为 null
     */
    private <T> T await(CompletableFuture<T> future, String label, long deadline, long timeoutMs) {
        if (future == null) {
            return null;   // 提交阶段已被线程池拒绝
        }
        try {
            long remainNanos = Math.max(deadline - System.nanoTime(), 0L);
            return future.get(remainNanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            // cancel(false): 不打断已在跑的线程（打断阻塞中的 Redis 读会污染连接状态），
            // 仅丢弃其结果，线程随该次 Redis 读自然结束而释放
            future.cancel(false);
            log.warn("并发任务[{}] 超时({}ms)，降级跳过", label, timeoutMs);
            return null;
        } catch (ExecutionException e) {
            log.warn("并发任务[{}] 执行失败，降级跳过", label, e.getCause());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("并发任务[{}] 等待被中断，降级跳过", label);
            return null;
        }
    }

    /**
     * 带标签的任务 — 标签只用于降级日志定位是哪一路失败
     */
    public static class Task<T> {

        final String label;
        final Supplier<T> supplier;

        private Task(String label, Supplier<T> supplier) {
            this.label = label;
            this.supplier = supplier;
        }

        public static <T> Task<T> of(String label, Supplier<T> supplier) {
            return new Task<>(label, supplier);
        }

        /** 供调用方在按序合并结果时定位是哪一路（日志用） */
        public String getLabel() {
            return label;
        }
    }
}
