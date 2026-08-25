package com.minispread.recommend.concurrent;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 推荐链路并发线程池 — 多路召回与去重数据读取共用
 *
 * 任务全是阻塞式 Redis 读（单次 1~3ms），每个推荐请求提交
 * 「召回策略数 + 去重数据份数」个任务（当前 2 + 4 = 6 个），core 8 足够撑住。
 *
 * 队列刻意做小（64）: 召回/去重都带 300~400ms 整体预算，长队列只会让任务
 * 排到超时被丢弃、还白占一个线程；宁可快速 reject 走降级（AbortPolicy →
 * DeadlineTaskRunner 捕获后该路返回 null）。JDK 线程池是「先填队列再扩线程」，
 * 队列小才能让 maxPoolSize 在突发流量下真正起作用。
 *
 * 声明为 @Bean 即可: Spring 自动调 afterPropertiesSet() 初始化、容器关闭时 shutdown()。
 */
@Configuration
public class RecommendExecutorConfig {

    /** 线程池 Bean 名（DeadlineTaskRunner 按名注入） */
    public static final String BEAN_NAME = "recommendExecutor";

    @Bean(name = BEAN_NAME)
    public ThreadPoolTaskExecutor recommendExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(8);
        executor.setMaxPoolSize(32);
        executor.setQueueCapacity(64);
        executor.setThreadNamePrefix("recommend-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        return executor;
    }
}
