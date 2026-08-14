package com.minispread.recommend.controller;

import com.minispread.recommend.service.RecommendService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * 视频推荐接口
 *
 * GET /api/video/recommend — 个性化推荐视频流
 */
@RestController
@RequestMapping("/api/video")
@RequiredArgsConstructor
public class RecommendController {

    private final RecommendService recommendService;

    /**
     * 获取个性化推荐视频列表
     * GET /api/video/recommend?userId=1&page=1&size=10&uuid=xxx
     *
     * 召回只读 Redis，按 ID 补全读 MySQL，过滤已下发历史
     */
    @GetMapping("/recommend")
    public ResponseEntity<Map<String, Object>> recommend(
            @RequestParam Long userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            // 设备 UUID — 占位参数，当前推荐策略未使用，为后续个性化/设备维度分析预留
            @RequestParam(required = false) String uuid) {

        Map<String, Object> data = recommendService.getRecommend(userId, page, size);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }
}
