package com.minispread.log.controller;

import com.minispread.log.dto.ActionRequest;
import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;
import com.minispread.log.service.LogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;

/**
 * 日志上报接口
 *
 * POST /api/log/action — 行为日志上报
 * 前端统一调一个接口，后端内部根据 action 路由到不同表
 */
@RestController
@RequestMapping("/api/log")
@RequiredArgsConstructor
public class LogController {

    private final LogService logService;

    /**
     * 上报分享（写 t_share_log）
     * POST /api/log/share
     * 分享计数仍走 POST /api/log/action 的 action=share（双上报保底）
     */
    @PostMapping("/share")
    public ResponseEntity<Map<String, Object>> reportShare(@RequestBody ShareLogRequest request,
                                                           HttpServletRequest httpRequest) {
        // 解析客户端真实 IP（nginx 已配置 X-Forwarded-For / X-Real-IP 透传）
        String ip = resolveClientIp(httpRequest);

        // 异步写入，立即返回
        logService.processShare(request, ip);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", null);
        return ResponseEntity.ok(result);
    }

    /**
     * 上报点击分享卡片（写 t_share_click_log）
     * POST /api/log/share-click
     */
    @PostMapping("/share-click")
    public ResponseEntity<Map<String, Object>> reportShareClick(@RequestBody ShareClickLogRequest request,
                                                                HttpServletRequest httpRequest) {
        // 解析客户端真实 IP（nginx 已配置 X-Forwarded-For / X-Real-IP 透传）
        String ip = resolveClientIp(httpRequest);

        // 异步写入，立即返回
        logService.processShareClick(request, ip);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", null);
        return ResponseEntity.ok(result);
    }

    /**
     * 上报行为日志
     * POST /api/log/action
     *
     * action 枚举:
     *   login    — 用户登录（仅 userId，与视频无关）
     *   exposure — 视频曝光
     *   play     — 视频播放
     *   share    — 分享
     *   click    — 点击
     */
    @PostMapping("/action")
    public ResponseEntity<Map<String, Object>> report(@RequestBody ActionRequest request,
                                                      HttpServletRequest httpRequest) {
        // 解析客户端真实 IP（nginx 已配置 X-Forwarded-For / X-Real-IP 透传）
        String ip = resolveClientIp(httpRequest);

        // 异步写入，立即返回
        logService.process(request.getUserId(), request.getVideoId(), request.getAction(),
                request.getVisitorId(), ip);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", null);
        return ResponseEntity.ok(result);
    }

    /**
     * 解析客户端真实 IP
     * 优先级: X-Forwarded-For 第一个地址 → X-Real-IP → 直连地址
     * X-Forwarded-For 是链式头，如 "1.2.3.4, 10.0.0.2"，第一个是客户端真实地址
     */
    private String resolveClientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isEmpty()) {
            int comma = ip.indexOf(',');
            return comma > 0 ? ip.substring(0, comma).trim() : ip.trim();
        }

        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.isEmpty()) {
            return ip.trim();
        }

        return request.getRemoteAddr();
    }
}
