package com.minispread.log.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 曝光索引配置
 *
 * mini-spread.log.exposure.max-size      曝光 ZSet 最大容量，默认 500
 * mini-spread.log.exposure.ttl-seconds   曝光 ZSet TTL（秒），默认 604800（7 天）
 */
@Data
@Component
@ConfigurationProperties(prefix = "mini-spread.log.exposure")
public class ExposureProperties {

    /** 曝光 ZSet 最大容量（超出按时间保留最新） */
    private int maxSize = 500;

    /** 曝光 ZSet TTL（秒） */
    private long ttlSeconds = 604800;
}
