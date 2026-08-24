package com.minispread.log.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * @Async 线程池配置（日志上报发 MQ 用）
 *
 * 默认 SimpleAsyncTaskExecutor 每次提交都新建线程，MQ 故障 + 流量下会无界起线程；
 * 改为有界线程池 + CallerRunsPolicy: 队列满时由调用线程（HTTP 线程）直接发送——
 * 保证日志不被静默丢弃（send 内部自带重试+丢弃语义，MQ 发送是内网快操作，阻塞代价可忽略）
 */
@Configuration
public class AsyncConfig implements AsyncConfigurer {

    @Override
    public Executor getAsyncExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(1000);
        executor.setThreadNamePrefix("log-send-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }
}
