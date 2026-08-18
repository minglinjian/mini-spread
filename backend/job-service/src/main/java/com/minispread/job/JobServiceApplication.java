package com.minispread.job;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 定时任务服务 — 纯后台运行，无 HTTP 端点
 * 端口: 8085
 *
 * 职责:
 *   1. 聚合 t_video_action_log → upsert t_video_stat 计数
 *   2. 重建 Redis video:popular ZSet
 */
@SpringBootApplication
@EnableScheduling
public class JobServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(JobServiceApplication.class, args);
    }
}
