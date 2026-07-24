package com.minispread.admin.controller;

import com.minispread.admin.config.JwtUtil;
import com.minispread.admin.dto.AdminLoginRequest;
import com.minispread.admin.dto.AdminLoginResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * 管理员认证接口
 * POST /api/admin/login — 登录获取 JWT Token
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AuthController {

    private final JwtUtil jwtUtil;

    @Value("${admin.username}")
    private String adminUsername;

    @Value("${admin.password}")
    private String adminPassword;

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody AdminLoginRequest request) {

        Map<String, Object> result = new HashMap<>();

        // 校验用户名密码
        if (!adminUsername.equals(request.getUsername())
                || !adminPassword.equals(request.getPassword())) {
            result.put("code", 401);
            result.put("message", "用户名或密码错误");
            return ResponseEntity.status(401).body(result);
        }

        // 生成 Token
        String token = jwtUtil.generateToken(adminUsername);
        AdminLoginResponse data = new AdminLoginResponse(token);

        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }
}
