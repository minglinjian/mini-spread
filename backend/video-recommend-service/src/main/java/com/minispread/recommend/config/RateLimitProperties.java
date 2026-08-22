package com.minispread.recommend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 限流配置
 *
 * mini-spread.rate-limit.enabled      限流总开关，默认 true
 * mini-spread.rate-limit.global-qps   /api/video/** 全局每秒上限（<= 0 = 不限）
 * mini-spread.rate-limit.user-qps     登录用户每秒配额（<= 0 = 不限）
 * mini-spread.rate-limit.visitor-qps  游客每秒配额（<= 0 = 不限，建议低于 user-qps）
 */
@Data
@Component
@ConfigurationProperties(prefix = "mini-spread.rate-limit")
public class RateLimitProperties {

    /** 限流总开关（默认开启） */
    private boolean enabled = true;

    /** 全局每秒上限，<= 0 = 不限 */
    private int globalQps = 0;

    /** 登录用户每秒配额，<= 0 = 不限 */
    private int userQps = 0;

    /** 游客每秒配额，<= 0 = 不限 */
    private int visitorQps = 0;
}
