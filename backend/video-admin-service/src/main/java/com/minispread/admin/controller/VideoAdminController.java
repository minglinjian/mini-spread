package com.minispread.admin.controller;

import com.minispread.admin.dto.BatchUploadResult;
import com.minispread.admin.dto.PrepareUploadRequest;
import com.minispread.admin.dto.PrepareUploadResponse;
import com.minispread.admin.dto.SaveVideoRequest;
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
 * POST   /api/admin/video/upload       — 上传视频
 * GET    /api/admin/video/list         — 分页列表 + 搜索
 * PUT    /api/admin/video/{id}         — 修改视频（标题/封面）
 * POST   /api/admin/video/{id}/publish — 发布视频
 * POST   /api/admin/video/{id}/offline — 下架视频
 * POST   /api/admin/video/batch-upload — 批量上传（CSV）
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
     * 准备上传 — 前端直传 COS 前获取预签名 URL 和 COS key
     * POST /api/admin/video/prepare-upload
     */
    @PostMapping("/prepare-upload")
    public ResponseEntity<Map<String, Object>> prepareUpload(@RequestBody PrepareUploadRequest req) {
        PrepareUploadResponse resp = videoAdminService.prepareUpload(
                req.getTitle(), req.getVideoExt(), req.getCoverExt());

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", resp);
        return ResponseEntity.ok(result);
    }

    /**
     * 保存视频记录 — 前端直传 COS 成功后保存数据库
     * POST /api/admin/video/save
     */
    @PostMapping("/save")
    public ResponseEntity<Map<String, Object>> saveVideo(@RequestBody SaveVideoRequest req) {
        Video video = videoAdminService.saveVideo(req.getTitle(), req.getVideoKey(), req.getCoverKey());

        Map<String, Object> data = new HashMap<>();
        data.put("id", video.getId());

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 分页查询视频列表（支持搜索）
     */
    @GetMapping("/list")
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Long id,
            @RequestParam(required = false) String title,
            @RequestParam(required = false) Integer status) {

        Map<String, Object> data = videoAdminService.listVideos(page, size, id, title, status);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 修改视频（合并标题和封面修改）
     * title 和 coverFile 至少传一个
     */
    @PutMapping("/{id}")
    public ResponseEntity<Map<String, Object>> update(
            @PathVariable Long id,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "coverFile", required = false) MultipartFile coverFile) {

        Video video = videoAdminService.update(id, title, coverFile);

        Map<String, Object> data = new HashMap<>();
        data.put("id", video.getId());
        data.put("title", video.getTitle());

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 发布视频（重新上架）
     */
    @PostMapping("/{id}/publish")
    public ResponseEntity<Map<String, Object>> publish(@PathVariable Long id) {
        videoAdminService.publish(id);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", null);
        return ResponseEntity.ok(result);
    }

    /**
     * 批量上传视频 — 上传 CSV 文件，逐行解析并入库
     */
    @PostMapping("/batch-upload")
    public ResponseEntity<Map<String, Object>> batchUpload(
            @RequestParam("file") MultipartFile file) {

        BatchUploadResult data = videoAdminService.batchUpload(file);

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
