package com.minispread.job;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 定时任务服务 — 纯后台运行，无 HTTP 端点
 * 端口: 8085
 *
 * 职责:
 *   1. 聚合 t_video_action_log → upsert t_video_stat 计数（统计，与召回解耦）
 *   2. 召回缓存模块化重建（recall/ 包独立调度，配置块删留启停）:
 *      PopularRecallJob → video:popular、NewRecallJob → video:new
 *   3. 重写视频特征缓存 video:feature:{id}（每 10 分钟，只写 status=1）
 */
@SpringBootApplication(scanBasePackages = "com.minispread")
@EnableScheduling
public class JobServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(JobServiceApplication.class, args);
    }
}
