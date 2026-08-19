package com.minispread.user.config;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 签发工具（user-service 只签发不校验）
 * claims: sub=身份主体（user=userId 十进制字符串 / visitor=visitorId）、type=user|visitor、exp=签发+TTL
 */
@Component
@RequiredArgsConstructor
public class JwtUtil {

    /** token 类型: 登录用户 */
    public static final String TYPE_USER = "user";

    /** token 类型: 匿名访客 */
    public static final String TYPE_VISITOR = "visitor";

    private final AuthProperties authProperties;

    private SecretKey getSigningKey() {
        return Keys.hmacShaKeyFor(authProperties.getSecret().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 签发 token（TTL 按类型差异化: user 7 天 / visitor 24 小时）
     */
    public String issueToken(String sub, String type) {
        long ttlSeconds = TYPE_USER.equals(type)
                ? authProperties.getUserTokenTtlSeconds()
                : authProperties.getVisitorTokenTtlSeconds();
        Date now = new Date();
        return Jwts.builder()
                .subject(sub)
                .claim("type", type)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + ttlSeconds * 1000))
                .signWith(getSigningKey())
                .compact();
    }
}
