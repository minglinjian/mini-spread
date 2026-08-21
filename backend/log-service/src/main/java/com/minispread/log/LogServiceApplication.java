package com.minispread.log;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * 日志服务 — 行为日志接收、路由写库
 * 端口: 8084
 * 数据表: t_login_log, t_video_action_log, t_share_log, t_share_click_log
 *
 * 纯上报服务: 不调任何其他服务，不做计数或统计
 */
@SpringBootApplication(scanBasePackages = "com.minispread")
@MapperScan("com.minispread.log.mapper")
@EnableAsync  // 开启异步（日志异步写入）
public class LogServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(LogServiceApplication.class, args);
    }
}
