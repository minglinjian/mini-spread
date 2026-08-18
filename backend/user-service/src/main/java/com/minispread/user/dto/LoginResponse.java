package com.minispread.user.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 登录响应 — 返回用户信息和新老用户标识
 */
@Data
@AllArgsConstructor
public class LoginResponse {
    /**
     * 用户ID
     */
    private Long userId;

    /**
     * 微信真实 openId（服务端 jscode2session 换取）
     */
    private String openId;

    /**
     * 是否为新用户（首次登录）
     */
    private Boolean isNew;
}
