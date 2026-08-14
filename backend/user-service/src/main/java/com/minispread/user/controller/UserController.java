package com.minispread.user.controller;

import com.minispread.user.dto.LoginRequest;
import com.minispread.user.dto.LoginResponse;
import com.minispread.user.exception.WechatApiException;
import com.minispread.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * 用户接口
 * POST /api/user/login — 登录/注册
 */
@Slf4j
@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    /**
     * 用户登录/注册
     * 接收微信小程序 wx.login() 返回的 code
     * POST /api/user/login
     */
    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody LoginRequest request) {
        // 校验登录凭证
        if (request.getCode() == null || request.getCode().trim().isEmpty()) {
            return error("登录凭证缺失");
        }

        try {
            LoginResponse data = userService.login(request.getCode());

            Map<String, Object> result = new HashMap<>();
            result.put("code", 200);
            result.put("data", data);
            return ResponseEntity.ok(result);
        } catch (WechatApiException e) {
            // 微信接口失败（code 无效、secret 错误、超时等），提示用户重试
            log.warn("用户登录失败: {}", e.getMessage());
            return error(e.getMessage());
        }
    }

    /**
     * 业务错误响应 — HTTP 200 + 业务码 500（与前端 api.js 约定一致）
     */
    private ResponseEntity<Map<String, Object>> error(String message) {
        Map<String, Object> result = new HashMap<>();
        result.put("code", 500);
        result.put("message", message);
        return ResponseEntity.ok(result);
    }
}
