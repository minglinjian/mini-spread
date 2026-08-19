package com.minispread.user.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 登录响应 — 只返回 token 与是否新用户
 * 身份与类型都在 token claims 中，客户端按需解码，响应不与 token 冗余
 */
@Data
@AllArgsConstructor
public class LoginResponse {

    /**
     * 登录凭证（JWT）：user token / visitor token
     */
    private String token;

    /**
     * 是否为新用户（仅 user 模式返回，visitor 模式为 null）
     */
    private Boolean isNew;
}
