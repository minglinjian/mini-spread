package com.minispread.recommend.config;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;

/**
 * JWT 校验工具（recommend-service 只校验不签发）
 * 验签 + 过期检查交给 jjwt；任何失败（验签/过期/格式/type 非法/sub 非法）→ 返回 null
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtUtil {

    private final AuthProperties authProperties;

    private SecretKey getSigningKey() {
        return Keys.hmacShaKeyFor(authProperties.getSecret().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 验签并解析 token → AuthIdentity；失败返回 null
     */
    public AuthIdentity parse(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(getSigningKey())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String type = claims.get("type", String.class);
            String sub = claims.getSubject();

            if ("user".equals(type)) {
                Long userId = Long.parseLong(sub);
                if (userId == null || userId <= 0) {
                    return null;
                }
                return new AuthIdentity(type, userId, null);
            }
            if ("visitor".equals(type)) {
                if (sub == null || sub.isEmpty()) {
                    return null;
                }
                return new AuthIdentity(type, null, sub);
            }
            return null; // type 非法
        } catch (JwtException | IllegalArgumentException e) {
            // 验签失败 / 过期 / 格式错误 / sub 非数字 统一在此兜住
            log.warn("Token 校验失败: {}", e.getMessage());
            return null;
        }
    }
}
