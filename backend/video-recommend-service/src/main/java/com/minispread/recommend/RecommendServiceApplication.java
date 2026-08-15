package com.minispread.recommend;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * 视频推荐服务 — 个性化推荐视频流
 * 端口: 8083
 * 两步流水线: 召回只读 Redis，按 ID 补全读 MySQL(t_video_info)
 * Redis: user/visitor:history:{id} 与 user/visitor:exposure:{id}（ZSet 去重，TTL 可配置）, video:popular (ZSet, 由 job-service 写入)
 */
@SpringBootApplication
@EnableAsync
@MapperScan("com.minispread.recommend.mapper")
public class RecommendServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(RecommendServiceApplication.class, args);
    }
}
