package com.minispread.admin;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 视频管理服务 — 负责视频上传、下架、修改标题/封面
 * 端口: 8082
 * 数据表: t_video_info
 */
@SpringBootApplication(scanBasePackages = "com.minispread")
@MapperScan("com.minispread.admin.mapper")
public class AdminServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AdminServiceApplication.class, args);
    }
}
