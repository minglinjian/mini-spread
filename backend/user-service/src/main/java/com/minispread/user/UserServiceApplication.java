package com.minispread.user;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 用户服务 — 负责用户登录/注册
 * 端口: 8081
 * 数据表: t_user
 */
@SpringBootApplication(scanBasePackages = "com.minispread")
@MapperScan("com.minispread.user.mapper")
public class UserServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(UserServiceApplication.class, args);
    }
}
