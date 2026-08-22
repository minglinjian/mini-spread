package com.minispread.recommend.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.Collections;

/**
 * 限流拦截器（注册于 AuthInterceptor 之后，身份来自其注入的 request attribute）
 * 两级限速：全局（rl:video:global）+ 按身份（rl:video:user:{userId} / rl:video:visitor:{visitorId}）
 * 固定窗口 INCR 计数（Lua 原子，窗口 = TTL = 1 秒，阈值即 QPS；边界双倍误差对服务自保可接受）；
 * 超限 → HTTP 200 + {"code":429}（项目 envelope 约定，小程序只认 200+200，429 走错误分支）；
 * Redis 计数失败 fail-open 放行（限流器不成为新增故障源）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RateLimitInterceptor implements HandlerInterceptor {

    /** 全局限流计数 key */
    private static final String GLOBAL_KEY = "rl:video:global";

    /** 身份限流计数 key 前缀（有 userId 用 user:，否则用 visitor:，与去重 ZSet 同逻辑） */
    private static final String USER_KEY_PREFIX = "rl:video:user:";
    private static final String VISITOR_KEY_PREFIX = "rl:video:visitor:";

    /** 固定窗口与 TTL（秒）：INCR+EXPIRE 计数器的 TTL 即窗口长度，1 秒 = 阈值即 QPS */
    private static final long WINDOW_TTL_SECONDS = 1;

    /** 原子计数脚本：INCR + 首次设 TTL（防 key 永不过期） */
    private static final DefaultRedisScript<Long> INCR_SCRIPT = new DefaultRedisScript<>(
            "local n = redis.call('INCR', KEYS[1]) "
            + "if n == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end "
            + "return n", Long.class);

    private final RateLimitProperties properties;
    private final StringRedisTemplate redisTemplate;

    @Override
    public boolean preHandle(HttpServletRequest request,
                             HttpServletResponse response,
                             Object handler) throws Exception {
        if (!properties.isEnabled()) {
            return true;
        }

        // ① 全局限流
        if (properties.getGlobalQps() > 0 && overLimit(GLOBAL_KEY, properties.getGlobalQps())) {
            return reject(response, request.getRequestURI(), "global");
        }

        // ② 按身份限流（属性缺失属防御分支，正常链路 AuthInterceptor 必注入其一）
        Long userId = (Long) request.getAttribute(AuthInterceptor.ATTR_USER_ID);
        String visitorId = (String) request.getAttribute(AuthInterceptor.ATTR_VISITOR_ID);
        if (userId != null) {
            if (properties.getUserQps() > 0
                    && overLimit(USER_KEY_PREFIX + userId, properties.getUserQps())) {
                return reject(response, request.getRequestURI(), "user:" + userId);
            }
        } else if (visitorId != null) {
            if (properties.getVisitorQps() > 0
                    && overLimit(VISITOR_KEY_PREFIX + visitorId, properties.getVisitorQps())) {
                return reject(response, request.getRequestURI(), "visitor:" + visitorId);
            }
        }
        return true;
    }

    /** 计数并判断是否超限；Redis 故障 fail-open 放行 */
    private boolean overLimit(String key, int qps) {
        try {
            Long count = redisTemplate.execute(
                    INCR_SCRIPT, Collections.singletonList(key), String.valueOf(WINDOW_TTL_SECONDS));
            return count != null && count > qps;
        } catch (Exception e) {
            log.warn("限流计数失败, fail-open 放行: key={}", key, e);
            return false;
        }
    }

    /** 429 响应（HTTP 200 + 非 200 code，项目 envelope 约定） */
    private boolean reject(HttpServletResponse response, String uri, String who) throws Exception {
        log.warn("限流拦截: uri={}, 超限={}", uri, who);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":429,\"message\":\"请求过于频繁，请稍后再试\"}");
        return false;
    }
}
