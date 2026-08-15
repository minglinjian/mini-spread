package com.minispread.job.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Jackson 配置 — 提供 ObjectMapper Bean 用于视频特征 JSON 序列化
 *
 * 说明: job-service 无 spring-boot-starter-web，Boot 的 Jackson 自动装配
 * 依赖 spring-web 中的 Jackson2ObjectMapperBuilder，此处不会生效，
 * 故手动声明（特征 DTO 仅 String 字段，默认配置即可）
 */
@Configuration
public class JacksonConfig {

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }
}
