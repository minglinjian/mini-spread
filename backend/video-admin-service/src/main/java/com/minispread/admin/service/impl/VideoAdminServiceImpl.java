package com.minispread.admin.service.impl;

import com.minispread.admin.entity.Video;
import com.minispread.admin.mapper.VideoMapper;
import com.minispread.admin.service.VideoAdminService;
import com.minispread.admin.storage.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 视频管理服务实现
 * 负责视频的上传、修改、下架、发布、分页列表，以及文件落盘
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VideoAdminServiceImpl implements VideoAdminService {

    private final VideoMapper videoMapper;
    private final FileStorageService fileStorageService;

    @Value("${mini-spread.upload.admin-base-url:http://localhost:8082}")
    private String adminBaseUrl;

    /**
     * 上传视频
     */
    @Override
    public Video upload(String title, MultipartFile videoFile, MultipartFile coverFile) {
        try {
            String videoPath = fileStorageService.saveVideo(videoFile);
            String coverPath = fileStorageService.saveCover(coverFile);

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
                String coverPath = fileStorageService.saveCover(coverFile);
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

        // 组装完整 URL
        for (Video v : records) {
            v.setCoverUrl(adminBaseUrl + "/uploads/" + v.getCoverPath());
            v.setVideoUrl(adminBaseUrl + "/uploads/" + v.getFilePath());
        }

        Map<String, Object> result = new HashMap<>();
        result.put("records", records);
        result.put("total", total);
        result.put("page", page);
        result.put("size", size);
        return result;
    }
}
