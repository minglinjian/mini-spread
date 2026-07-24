package com.minispread.user.dto;

import lombok.Data;

/**
 * 登录请求 — 接收微信 login code
 */
@Data
public class LoginRequest {
    /**
     * 微信小程序 wx.login() 返回的 code
     */
    private String code;
}
