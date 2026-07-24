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
 * GET /api/video/popular   — 热门视频
 */
@RestController
@RequestMapping("/api/video")
@RequiredArgsConstructor
public class RecommendController {

    private final RecommendService recommendService;

    /**
     * 获取个性化推荐视频列表
     * GET /api/video/recommend?userId=1&page=1&size=10
     *
     * 根据用户下发历史过滤，推荐未看过的视频
     */
    @GetMapping("/recommend")
    public ResponseEntity<Map<String, Object>> recommend(
            @RequestParam Long userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {

        Map<String, Object> data = recommendService.getRecommend(userId, page, size);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 获取热门视频
     * GET /api/video/popular?size=10
     *
     * Redis ZSet 优先，降级 MySQL
     */
    @GetMapping("/popular")
    public ResponseEntity<Map<String, Object>> popular(
            @RequestParam(defaultValue = "10") int size) {

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", recommendService.getPopular(size));
        return ResponseEntity.ok(result);
    }
}
