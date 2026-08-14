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
     * GET /api/video/recommend?userId=1&page=1&size=4&visitorId=xxx
     *
     * 召回只读 Redis，按 ID 补全读 MySQL，过滤曝光/下发去重数据（user/visitor 双维度）
     * userId 可为空（visitorId 模式）: 未登录访客仅靠 visitorId 去重
     */
    @GetMapping("/recommend")
    public ResponseEntity<Map<String, Object>> recommend(
            @RequestParam(required = false) Long userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "4") int size,
            // 访客ID（可为空）: 参与曝光/下发去重数据的合并过滤
            @RequestParam(required = false) String visitorId) {

        Map<String, Object> data = recommendService.getRecommend(userId, page, size, visitorId);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }
}
