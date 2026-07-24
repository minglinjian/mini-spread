package com.minispread.admin;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 视频管理服务 — 负责视频上传、下架、修改标题/封面、静态文件服务
 * 端口: 8082
 * 数据表: t_video
 */
@SpringBootApplication
@MapperScan("com.minispread.admin.mapper")
public class AdminServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AdminServiceApplication.class, args);
    }
}
