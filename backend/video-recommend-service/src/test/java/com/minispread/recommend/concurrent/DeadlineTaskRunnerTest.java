package com.minispread.recommend.concurrent;

import com.minispread.recommend.concurrent.DeadlineTaskRunner.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DeadlineTaskRunner 单元测试 — 验证并发执行、整体 deadline、逐任务降级为 null、结果保序
 */
class DeadlineTaskRunnerTest {

    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final DeadlineTaskRunner runner = new DeadlineTaskRunner(pool);

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    /** 睡够 millis 再返回 value 的任务 */
    private static <T> Supplier<T> slow(long millis, T value) {
        return () -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return value;
        };
    }

    @Test
    void 全部按时完成时按提交顺序返回结果() {
        List<Task<String>> tasks = Arrays.asList(
                Task.of("a", () -> "A"),
                Task.of("b", () -> "B"),
                Task.of("c", () -> "C"));

        assertEquals(Arrays.asList("A", "B", "C"), runner.runAll(tasks, 400));
    }

    @Test
    void 超时任务返回null且不影响已完成的后序任务() {
        List<Task<String>> tasks = Arrays.asList(
                Task.of("slow", slow(600, "SLOW")),
                Task.of("fast", () -> "FAST"));

        // 预算 200ms: slow 拿不到结果；fast 早已完成，即使预算耗尽也应取到值
        assertEquals(Arrays.asList(null, "FAST"), runner.runAll(tasks, 200));
    }

    @Test
    void 任务抛异常返回null不影响其他任务() {
        List<Task<String>> tasks = Arrays.asList(
                Task.of("boom", () -> {
                    throw new RuntimeException("任务内部炸了");
                }),
                Task.of("ok", () -> "OK"));

        assertEquals(Arrays.asList(null, "OK"), runner.runAll(tasks, 400));
    }

    @Test
    void 线程池拒绝时返回null() {
        DeadlineTaskRunner rejecting = new DeadlineTaskRunner(command -> {
            throw new RejectedExecutionException("池满");
        });
        List<Task<String>> tasks = Arrays.asList(
                Task.of("a", () -> "A"),
                Task.of("b", () -> "B"));

        assertEquals(Arrays.asList(null, null), rejecting.runAll(tasks, 400));
    }

    @Test
    void 任务并发执行而非串行() {
        // 4 个各 200ms 的任务，预算 500ms:
        // 串行需 800ms —— 第 3 个起必然超时拿到 null；并发则 ~200ms 全部拿到
        List<Task<String>> tasks = Arrays.asList(
                Task.of("t1", slow(200, "T1")),
                Task.of("t2", slow(200, "T2")),
                Task.of("t3", slow(200, "T3")),
                Task.of("t4", slow(200, "T4")));

        long start = System.nanoTime();
        List<String> results = runner.runAll(tasks, 500);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(Arrays.asList("T1", "T2", "T3", "T4"), results);
        assertTrue(elapsedMs < 500, "并发执行总耗时应远小于串行，实际 " + elapsedMs + "ms");
    }

    @Test
    void 空任务列表返回空列表() {
        assertTrue(runner.runAll(Collections.emptyList(), 400).isEmpty());
    }
}
