package com.minispread.recommend;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 视频推荐服务 — 推荐列表、热门视频、Redis 用户历史
 * 端口: 8083
 * 只读: t_video
 * Redis: user:history:{userId} (TTL 24h), video:popular (sorted set, 由 job-service 写入)
 */
@SpringBootApplication
@MapperScan("com.minispread.recommend.mapper")
public class RecommendServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(RecommendServiceApplication.class, args);
    }
}
