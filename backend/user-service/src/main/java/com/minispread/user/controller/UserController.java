package com.minispread.user.controller;

import com.minispread.user.dto.LoginRequest;
import com.minispread.user.dto.LoginResponse;
import com.minispread.user.exception.TokenIssueException;
import com.minispread.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * 用户接口
 * POST /api/user/login — 登录/注册（一次请求: user 优先，失败回落 visitor）
 */
@Slf4j
@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    /**
     * 用户登录/注册（免鉴权）
     * code 为空 → visitor 模式；code 无效 → 服务端回落 visitor；双失败 → 401
     */
    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody LoginRequest request) {
        try {
            LoginResponse data = userService.loginOrVisitor(request.getCode());

            Map<String, Object> result = new HashMap<>();
            result.put("code", 200);
            result.put("data", data);
            return ResponseEntity.ok(result);
        } catch (TokenIssueException e) {
            // 凭证签发失败（微信不可用且 visitorId 生成失败）
            log.error("凭证签发失败: {}", e.getMessage());
            Map<String, Object> result = new HashMap<>();
            result.put("code", 401);
            result.put("message", e.getMessage());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(result);
        }
    }
}
