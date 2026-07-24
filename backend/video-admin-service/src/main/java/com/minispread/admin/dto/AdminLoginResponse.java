package com.minispread.admin.dto;

import lombok.Data;
import lombok.AllArgsConstructor;

/**
 * 管理员登录响应 — 返回 JWT Token
 */
@Data
@AllArgsConstructor
public class AdminLoginResponse {
    private String token;
}
