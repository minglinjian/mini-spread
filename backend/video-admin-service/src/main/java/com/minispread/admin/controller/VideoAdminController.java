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
 * GET    /api/admin/video/list         — 分页列表 + 搜索（id/title/cate/status）
 * PUT    /api/admin/video/{id}         — 修改视频（标题/分类/关键词/标签/封面，表单全量覆盖）
 * POST   /api/admin/video/{id}/publish — 发布视频（未上架 → 已发布）
 * POST   /api/admin/video/{id}/offline — 下架视频
 * POST   /api/admin/video/prepare-upload — 获取预签名 URL（前端直传 COS）
 * POST   /api/admin/video/save         — 直传完成后保存记录（status 默认 0 未上架）
 * POST   /api/admin/video/batch-upload — 批量上传（CSV 6 列）
 */
@RestController
@RequestMapping("/api/admin/video")
@RequiredArgsConstructor
public class VideoAdminController {

    private final VideoAdminService videoAdminService;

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
     * status 默认 0（未上架），人工审核后手动发布
     * POST /api/admin/video/save
     */
    @PostMapping("/save")
    public ResponseEntity<Map<String, Object>> saveVideo(@RequestBody SaveVideoRequest req) {
        Video video = videoAdminService.saveVideo(
                req.getTitle(), req.getCate(), req.getKeyword(), req.getTags(),
                req.getVideoKey(), req.getCoverKey());

        Map<String, Object> data = new HashMap<>();
        data.put("id", video.getId());

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 分页查询视频列表（支持 ID 精确匹配、标题模糊搜索、分类精确匹配、状态过滤）
     */
    @GetMapping("/list")
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Long id,
            @RequestParam(required = false) String title,
            @RequestParam(required = false) String cate,
            @RequestParam(required = false) Integer status) {

        Map<String, Object> data = videoAdminService.listVideos(page, size, id, title, cate, status);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 修改视频 — 表单全量覆盖 title/cate/keyword/tags，coverFile 可选（不传不换封面）
     */
    @PutMapping("/{id}")
    public ResponseEntity<Map<String, Object>> update(
            @PathVariable Long id,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "cate", required = false) String cate,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "tags", required = false) String tags,
            @RequestParam(value = "coverFile", required = false) MultipartFile coverFile) {

        Video video = videoAdminService.update(id, title, cate, keyword, tags, coverFile);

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
     * 批量上传视频 — 上传 CSV 文件（6 列），逐行解析并入库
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
