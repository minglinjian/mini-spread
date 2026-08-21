package com.minispread.recommend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 小程序端 JWT 鉴权配置（校验侧，只需共享密钥）
 */
@Data
@Component
@ConfigurationProperties(prefix = "mini-spread.auth")
public class AuthProperties {

    /** 验签共享密钥（与 user-service 一致；与 admin 的 ADMIN_AUTH_SECRET 相互独立） */
    private String secret;
}
