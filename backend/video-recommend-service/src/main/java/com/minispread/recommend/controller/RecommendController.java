package com.minispread.recommend.controller;

import com.minispread.recommend.dto.VideoVO;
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
     * GET /api/video/recommend?userId=1&page=1&size=4&visitorId=xxx&shareId=xxx
     *
     * 召回只读 Redis，按 ID 补全读 MySQL，过滤曝光/下发去重数据（user/visitor 双维度）
     * userId 可为空（visitorId 模式）: 未登录访客仅靠 visitorId 去重
     * shareId 可选（分享归因备用）: 仅记录与回显，不参与任何召回/过滤逻辑
     */
    @GetMapping("/recommend")
    public ResponseEntity<Map<String, Object>> recommend(
            @RequestParam(required = false) Long userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "4") int size,
            // 访客ID（可为空）: 参与曝光/下发去重数据的合并过滤
            @RequestParam(required = false) String visitorId,
            // 分享ID（备用）: 仅记录与回显，为后续内容打散/多样性策略预留
            @RequestParam(required = false) String shareId) {

        Map<String, Object> data = recommendService.getRecommend(userId, page, size, visitorId, shareId);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 按 video_id 获取单个视频信息（与推荐列表数据一致）
     * GET /api/video/info?videoId=1
     *
     * 供分享卡片进入时获取卡片视频；仅返回 status=1 的上架视频
     */
    @GetMapping("/info")
    public ResponseEntity<Map<String, Object>> info(
            @RequestParam(required = false) Long videoId) {

        Map<String, Object> result = new HashMap<>();

        // videoId 必填且为正整数
        if (videoId == null || videoId <= 0) {
            result.put("code", 400);
            result.put("message", "参数错误: videoId 必须为正整数");
            return ResponseEntity.ok(result);
        }

        VideoVO video = recommendService.getVideoInfo(videoId);
        if (video == null) {
            result.put("code", 404);
            result.put("message", "视频不存在或已下架");
            return ResponseEntity.ok(result);
        }

        result.put("code", 200);
        result.put("data", video);
        return ResponseEntity.ok(result);
    }
}
