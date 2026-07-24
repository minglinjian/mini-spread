package com.minispread.log.controller;

import com.minispread.log.dto.ActionRequest;
import com.minispread.log.service.LogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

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
     * 上报行为日志
     * POST /api/log/action
     *
     * action 枚举:
     *   login    — 用户登录（仅 userId，与视频无关）
     *   refresh  — 下拉刷新（仅 userId，与视频无关）
     *   exposure — 视频曝光
     *   play     — 视频播放
     *   like     — 点赞
     *   share    — 分享
     *   fav      — 收藏
     *   click    — 点击
     */
    @PostMapping("/action")
    public ResponseEntity<Map<String, Object>> report(@RequestBody ActionRequest request) {
        // 异步写入，立即返回
        logService.process(request.getUserId(), request.getVideoId(), request.getAction());

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", null);
        return ResponseEntity.ok(result);
    }
}
