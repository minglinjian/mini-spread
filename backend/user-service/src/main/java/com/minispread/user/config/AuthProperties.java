package com.minispread.user.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 小程序端 JWT 鉴权配置
 * secret 生产必须通过环境变量提供，严禁写入代码仓库
 */
@Data
@Component
@ConfigurationProperties(prefix = "mini-spread.auth")
public class AuthProperties {

    /** 签发/校验共享密钥（user-service 签发、recommend-service 校验；与 admin 的 MINI_SPREAD_ADMIN_JWT_SECRET 相互独立） */
    private String secret;

    /** user token 有效期（秒，默认 7 天） */
    private long userTokenTtlSeconds = 604800;

    /** visitor token 有效期（秒，默认 24 小时） */
    private long visitorTokenTtlSeconds = 86400;

    /** 后端生成的 visitorId 长度（BASE62 字符数，默认 12） */
    private int visitorIdLength = 12;
}
