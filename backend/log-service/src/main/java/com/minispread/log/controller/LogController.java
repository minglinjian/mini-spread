package com.minispread.log.controller;

import com.minispread.log.dto.ActionRequest;
import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;
import com.minispread.log.service.LogService;
import com.minispread.log.util.ParsedIdentity;
import com.minispread.log.util.TokenPayloadParser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;

/**
 * 日志上报接口（不鉴权: 不验签不验过期，仅解析 token payload 取身份）
 *
 * POST /api/log/action — 行为日志上报（身份从 token 解析）
 * token 缺失/解析失败 → 不入库 + warn 告警（HTTP 仍 200）
 */
@Slf4j
@RestController
@RequestMapping("/api/log")
@RequiredArgsConstructor
public class LogController {

    private final LogService logService;
    private final TokenPayloadParser tokenPayloadParser;

    /**
     * 上报分享（写 t_share_log）
     * POST /api/log/share
     */
    @PostMapping("/share")
    public ResponseEntity<Map<String, Object>> reportShare(@RequestBody ShareLogRequest request,
                                                           HttpServletRequest httpRequest) {
        String ip = resolveClientIp(httpRequest);

        // 不验签仅解析: 身份从 token payload 取；解析失败不入库
        ParsedIdentity identity = tokenPayloadParser.parse(httpRequest.getHeader("Authorization"));
        if (identity == null) {
            log.warn("分享上报 token 缺失或解析失败, 不入库: ip={}", ip);
        } else {
            logService.processShare(identity.getUserId(), identity.getVisitorId(), request, ip);
        }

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
        String ip = resolveClientIp(httpRequest);

        // 不验签仅解析: 点击者身份从 token payload 取；解析失败不入库
        ParsedIdentity identity = tokenPayloadParser.parse(httpRequest.getHeader("Authorization"));
        if (identity == null) {
            log.warn("点击卡片上报 token 缺失或解析失败, 不入库: ip={}", ip);
        } else {
            logService.processShareClick(identity.getUserId(), identity.getVisitorId(), request, ip);
        }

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
     *   click    — 点击
     */
    @PostMapping("/action")
    public ResponseEntity<Map<String, Object>> report(@RequestBody ActionRequest request,
                                                      HttpServletRequest httpRequest) {
        String ip = resolveClientIp(httpRequest);

        // 不验签仅解析: 身份从 token payload 取；解析失败不入库（含曝光 ZSet 也不写）
        ParsedIdentity identity = tokenPayloadParser.parse(httpRequest.getHeader("Authorization"));
        if (identity == null) {
            log.warn("action 上报 token 缺失或解析失败, 不入库: ip={}", ip);
        } else {
            logService.process(identity.getUserId(), request.getVideoId(), request.getAction(),
                    identity.getVisitorId(), ip);
        }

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
