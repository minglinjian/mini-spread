package com.minispread.admin.service.impl;

import com.minispread.admin.dto.BatchUploadResult;
import com.minispread.admin.dto.PrepareUploadResponse;
import com.minispread.admin.entity.Video;
import com.minispread.admin.mapper.VideoMapper;
import com.minispread.admin.service.VideoAdminService;
import com.minispread.admin.config.CosConfig;
import com.minispread.admin.storage.CosStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.model.ObjectMetadata;

import java.time.LocalDateTime;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 视频管理服务实现
 * 负责视频的上传、修改、下架、发布、分页列表，以及文件落盘
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VideoAdminServiceImpl implements VideoAdminService {

    private final VideoMapper videoMapper;
    private final CosStorageService cosStorageService;
    private final CosConfig cosConfig;
    private final COSClient cosClient;

    /**
     * 上传视频
     */
    @Override
    public Video upload(String title, MultipartFile videoFile, MultipartFile coverFile) {
        try {
            String videoPath = cosStorageService.saveVideo(videoFile);
            String coverPath = cosStorageService.saveCover(coverFile);

            Video video = new Video();
            video.setTitle(title);
            video.setFilePath(videoPath);
            video.setCoverPath(coverPath);
            video.setDuration(0);
            video.setStatus(1);

            videoMapper.insert(video);
            log.info("视频上传成功: id={}, title={}", video.getId(), title);

            return video;
        } catch (IOException e) {
            log.error("视频上传失败", e);
            throw new RuntimeException("视频上传失败: " + e.getMessage());
        }
    }

    /**
     * 准备上传 — 生成 COS key 和预签名 URL
     */
    @Override
    public PrepareUploadResponse prepareUpload(String title, String videoExt, String coverExt) {
        // 生成唯一 COS key
        String videoKey = cosStorageService.generateKey("videos", videoExt);
        String coverKey = cosStorageService.generateKey("covers", coverExt);

        // 生成预签名 PUT URL（10 分钟有效）
        Date expiration = new Date(System.currentTimeMillis() + 600_000);
        URL videoUrl = cosStorageService.generatePresignedUploadUrl(videoKey, expiration);
        URL coverUrl = cosStorageService.generatePresignedUploadUrl(coverKey, expiration);

        return new PrepareUploadResponse(
                videoKey, coverKey,
                videoUrl.toString(), coverUrl.toString());
    }

    /**
     * 保存视频记录 — 前端直传 COS 完成后保存元数据
     */
    @Override
    public Video saveVideo(String title, String videoKey, String coverKey) {
        Video video = new Video();
        video.setTitle(title);
        video.setFilePath(videoKey);
        video.setCoverPath(coverKey);
        video.setDuration(0);
        video.setStatus(1);

        videoMapper.insert(video);
        log.info("视频记录保存成功: id={}, title={}, videoKey={}", video.getId(), title, videoKey);
        return video;
    }

    /**
     * 修改视频 — 合并标题和封面修改
     * title 和 coverFile 至少一个不为空
     */
    @Override
    public Video update(Long id, String title, MultipartFile coverFile) {
        Video video = videoMapper.selectById(id);
        if (video == null) {
            throw new RuntimeException("视频不存在: id=" + id);
        }

        boolean changed = false;

        if (title != null && !title.trim().isEmpty()) {
            video.setTitle(title.trim());
            changed = true;
        }

        if (coverFile != null && !coverFile.isEmpty()) {
            try {
                String coverPath = cosStorageService.saveCover(coverFile);
                video.setCoverPath(coverPath);
                changed = true;
            } catch (IOException e) {
                log.error("封面更新失败", e);
                throw new RuntimeException("封面更新失败: " + e.getMessage());
            }
        }

        if (!changed) {
            throw new RuntimeException("至少需要提供标题或封面文件");
        }

        video.setUpdatedAt(LocalDateTime.now());
        videoMapper.updateById(video);
        log.info("视频已更新: id={}", id);
        return video;
    }

    /**
     * 下架视频（软删除）
     */
    @Override
    public void offline(Long id) {
        Video video = videoMapper.selectById(id);
        if (video == null) {
            throw new RuntimeException("视频不存在: id=" + id);
        }
        video.setStatus(0);
        video.setUpdatedAt(LocalDateTime.now());
        videoMapper.updateById(video);
        log.info("视频已下架: id={}", id);
    }

    /**
     * 发布视频（重新上架）
     */
    @Override
    public void publish(Long id) {
        Video video = videoMapper.selectById(id);
        if (video == null) {
            throw new RuntimeException("视频不存在: id=" + id);
        }
        video.setStatus(1);
        video.setUpdatedAt(LocalDateTime.now());
        videoMapper.updateById(video);
        log.info("视频已发布: id={}", id);
    }

    /**
     * 分页查询视频列表（支持搜索）
     */
    @Override
    public Map<String, Object> listVideos(int page, int size, Long id, String title, Integer status) {
        String tl = (title != null && !title.trim().isEmpty()) ? title.trim() : null;

        long offset = (long) (page - 1) * size;
        List<Video> records = videoMapper.selectPageWithSearch(id, tl, status, offset, size);
        long total = videoMapper.countWithSearch(id, tl, status);

        // 组装 CDN URL（CDN 回源鉴权访问私有 bucket）
        String cdn = cosConfig.getCdnDomain();
        for (Video v : records) {
            v.setCoverUrl(cdn + "/" + v.getCoverPath());
            v.setVideoUrl(cdn + "/" + v.getFilePath());
        }

        Map<String, Object> result = new HashMap<>();
        result.put("records", records);
        result.put("total", total);
        result.put("page", page);
        result.put("size", size);
        return result;
    }

    /**
     * 批量上传视频 — 解析 CSV，从本地路径上传文件到 COS 并入库
     */
    @Override
    public BatchUploadResult batchUpload(MultipartFile file) {
        BatchUploadResult result = new BatchUploadResult();
        int lineNumber = 0;

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {

            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                line = line.trim();
                if (line.isEmpty()) continue;

                String[] parts = parseCSVLine(line);
                if (parts.length < 3) {
                    result.addFailure(lineNumber, "", "格式错误：需要 3 列（标题,封面路径,视频路径），实际 " + parts.length + " 列");
                    continue;
                }

                String title = parts[0].trim();
                String coverPath = parts[1].trim();
                String videoPath = parts[2].trim();

                if (title.isEmpty()) {
                    result.addFailure(lineNumber, "", "标题为空");
                    continue;
                }

                try {
                    // 从本地路径读取文件上传到 COS
                    java.io.File coverFile = new java.io.File(coverPath);
                    java.io.File videoFile = new java.io.File(videoPath);

                    if (!coverFile.exists()) {
                        result.addFailure(lineNumber, title, "封面文件不存在: " + coverPath);
                        continue;
                    }
                    if (!videoFile.exists()) {
                        result.addFailure(lineNumber, title, "视频文件不存在: " + videoPath);
                        continue;
                    }

                    String coverExt = getExtension(coverPath);
                    String coverKey = "covers/" + UUID.randomUUID().toString() + coverExt;
                    String videoExt = getExtension(videoPath);
                    String videoKey = "videos/" + UUID.randomUUID().toString() + videoExt;

                    ObjectMetadata coverMeta = new ObjectMetadata();
                    coverMeta.setContentType("image/jpeg");
                    coverMeta.setContentLength(coverFile.length());

                    ObjectMetadata videoMeta = new ObjectMetadata();
                    videoMeta.setContentType("video/mp4");
                    videoMeta.setContentLength(videoFile.length());

                    try (java.io.FileInputStream coverFis = new java.io.FileInputStream(coverFile);
                         java.io.FileInputStream videoFis = new java.io.FileInputStream(videoFile)) {
                        cosClient.putObject(cosConfig.getBucket(), coverKey, coverFis, coverMeta);
                        cosClient.putObject(cosConfig.getBucket(), videoKey, videoFis, videoMeta);
                    }

                    Video video = new Video();
                    video.setTitle(title);
                    video.setCoverPath(coverKey);
                    video.setFilePath(videoKey);
                    video.setDuration(0);
                    video.setStatus(1);
                    videoMapper.insert(video);

                    result.setSuccess(result.getSuccess() + 1);
                    log.info("批量上传成功 [行{}]: title={}", lineNumber, title);
                } catch (Exception e) {
                    log.error("批量上传失败 [行{}]: title={}, reason={}", lineNumber, title, e.getMessage());
                    result.addFailure(lineNumber, title, e.getMessage());
                }
            }
        } catch (IOException e) {
            log.error("读取 CSV 文件失败", e);
            result.addFailure(0, "", "读取 CSV 文件失败: " + e.getMessage());
        }

        result.setTotal(lineNumber);
        return result;
    }

    private String getExtension(String path) {
        int dot = path.lastIndexOf('.');
        return dot >= 0 ? path.substring(dot) : "";
    }

    /**
     * 解析 CSV 行，处理双引号包裹的字段
     */
    private String[] parseCSVLine(String line) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                inQuotes = !inQuotes;
            } else if (ch == ',' && !inQuotes) {
                parts.add(current.toString().trim());
                current = new StringBuilder();
            } else {
                current.append(ch);
            }
        }
        parts.add(current.toString().trim());

        return parts.toArray(new String[0]);
    }
}
