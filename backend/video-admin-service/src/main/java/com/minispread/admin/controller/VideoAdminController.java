package com.minispread.admin.controller;

import com.minispread.admin.dto.VideoUpdateRequest;
import com.minispread.admin.entity.Video;
import com.minispread.admin.service.VideoAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.HashMap;
import java.util.Map;

/**
 * 视频管理接口
 *
 * POST   /api/admin/video/upload   — 上传视频
 * PUT    /api/admin/video/{id}     — 修改标题
 * PUT    /api/admin/video/{id}/cover — 修改封面
 * POST   /api/admin/video/{id}/offline — 下架视频
 */
@RestController
@RequestMapping("/api/admin/video")
@RequiredArgsConstructor
public class VideoAdminController {

    private final VideoAdminService videoAdminService;

    /**
     * 上传视频
     */
    @PostMapping("/upload")
    public ResponseEntity<Map<String, Object>> upload(
            @RequestParam("title") String title,
            @RequestParam("videoFile") MultipartFile videoFile,
            @RequestParam("coverFile") MultipartFile coverFile) {

        Video video = videoAdminService.upload(title, videoFile, coverFile);

        Map<String, Object> data = new HashMap<>();
        data.put("id", video.getId());

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 修改视频标题
     */
    @PutMapping("/{id}")
    public ResponseEntity<Map<String, Object>> update(
            @PathVariable Long id,
            @RequestBody VideoUpdateRequest request) {

        Video video = videoAdminService.updateTitle(id, request.getTitle());

        Map<String, Object> data = new HashMap<>();
        data.put("id", video.getId());
        data.put("title", video.getTitle());

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 修改视频封面
     */
    @PutMapping("/{id}/cover")
    public ResponseEntity<Map<String, Object>> updateCover(
            @PathVariable Long id,
            @RequestParam("coverFile") MultipartFile coverFile) {

        Video video = videoAdminService.updateCover(id, coverFile);

        Map<String, Object> data = new HashMap<>();
        data.put("id", video.getId());

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 下架视频
     */
    @PostMapping("/{id}/offline")
    public ResponseEntity<Map<String, Object>> offline(@PathVariable Long id) {
        videoAdminService.offline(id);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", null);
        return ResponseEntity.ok(result);
    }
}
