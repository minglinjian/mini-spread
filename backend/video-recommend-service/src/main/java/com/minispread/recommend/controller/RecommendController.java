package com.minispread.recommend.controller;

import com.minispread.recommend.config.AuthInterceptor;
import com.minispread.recommend.dto.VideoVO;
import com.minispread.recommend.service.RecommendService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;

/**
 * 视频推荐接口（全部需鉴权，见 AuthInterceptor）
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
     * GET /api/video/recommend?page=1&size=4&shareId=xxx
     *
     * 身份由 AuthInterceptor 从 token 解析注入（userId/visitorId 不再是请求参数）
     * page 不参与分页切片（feed 语义靠 exposure/history 去重），仅回显并记录会话请求次数
     * shareId 可选（分享归因备用）: 仅记录与回显，不参与任何召回/过滤逻辑
     */
    @GetMapping("/recommend")
    public ResponseEntity<Map<String, Object>> recommend(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "4") int size,
            @RequestParam(required = false) String shareId,
            HttpServletRequest request) {

        // 身份来自 token（AuthInterceptor 注入），请求参数中的明文身份已不存在
        Long userId = (Long) request.getAttribute(AuthInterceptor.ATTR_USER_ID);
        String visitorId = (String) request.getAttribute(AuthInterceptor.ATTR_VISITOR_ID);

        Map<String, Object> data = recommendService.getRecommend(userId, page, size, visitorId, shareId);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 按 video_id 获取单个视频信息（与推荐列表数据一致）
     * GET /api/video/info?videoId=1
     * （需有效 token——visitor 可访问；业务逻辑不变）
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
