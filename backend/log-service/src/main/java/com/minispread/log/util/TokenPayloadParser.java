package com.minispread.log.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 上报 token 解析器（不验签、不验过期 —— 上报路径不设防，spec 明确接受此风险）
 * 仅解析 Authorization Bearer token 的 payload 取 sub/type，映射为写库身份
 * token 缺失/解析失败 → 返回 null（调用方不入库 + 告警）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TokenPayloadParser {

    private final ObjectMapper objectMapper;

    /**
     * 解析 Authorization header → ParsedIdentity；失败返回 null
     */
    public ParsedIdentity parse(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return null;
        }
        return parseToken(authHeader.substring(7));
    }

    private ParsedIdentity parseToken(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) {
                return null;
            }
            // 只解 payload 段（第 2 段），不验签
            JsonNode payload = objectMapper.readTree(base64UrlDecode(parts[1]));

            String sub = payload.path("sub").asText(null);
            String type = payload.path("type").asText(null);

            if ("user".equals(type)) {
                Long userId = Long.parseLong(sub);
                if (userId == null || userId <= 0) {
                    return null;
                }
                return new ParsedIdentity(userId, "");
            }
            if ("visitor".equals(type)) {
                if (sub == null || sub.isEmpty()) {
                    return null;
                }
                return new ParsedIdentity(0L, sub);
            }
            return null; // type 非法
        } catch (Exception e) {
            // 非合法 base64url / 非 JSON / sub 非数字 统一在此兜住
            log.warn("上报 token payload 解析失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * base64url 解码为 UTF-8 字符串（JWT payload 无 padding，先补齐）
     */
    private String base64UrlDecode(String s) {
        String padded = s.replace('-', '+').replace('_', '/');
        while (padded.length() % 4 != 0) {
            padded += "=";
        }
        return new String(Base64.getUrlDecoder().decode(padded), StandardCharsets.UTF_8);
    }
}
