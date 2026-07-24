package com.minispread.admin.service.impl;

import com.minispread.admin.entity.Video;
import com.minispread.admin.mapper.VideoMapper;
import com.minispread.admin.service.VideoAdminService;
import com.minispread.admin.storage.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * 视频管理服务实现
 * 负责视频的上传、修改、下架，以及文件落盘
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VideoAdminServiceImpl implements VideoAdminService {

    private final VideoMapper videoMapper;
    private final FileStorageService fileStorageService;

    /**
     * 上传视频
     * 1. 视频和封面存本地
     * 2. 写入 t_video 记录
     */
    @Override
    public Video upload(String title, MultipartFile videoFile, MultipartFile coverFile) {
        try {
            // 保存文件到本地
            String videoPath = fileStorageService.saveVideo(videoFile);
            String coverPath = fileStorageService.saveCover(coverFile);

            // 写入数据库
            Video video = new Video();
            video.setTitle(title);
            video.setFilePath(videoPath);
            video.setCoverPath(coverPath);
            video.setDuration(0);  // 后续可通过 FFmpeg 获取真实时长
            video.setStatus(1);     // 默认上架

            videoMapper.insert(video);
            log.info("视频上传成功: id={}, title={}", video.getId(), title);

            return video;
        } catch (IOException e) {
            log.error("视频上传失败", e);
            throw new RuntimeException("视频上传失败: " + e.getMessage());
        }
    }

    /**
     * 修改标题
     */
    @Override
    public Video updateTitle(Long id, String title) {
        Video video = videoMapper.selectById(id);
        if (video == null) {
            throw new RuntimeException("视频不存在: id=" + id);
        }
        video.setTitle(title);
        videoMapper.updateById(video);
        log.info("视频标题已更新: id={}, title={}", id, title);
        return video;
    }

    /**
     * 修改封面
     */
    @Override
    public Video updateCover(Long id, MultipartFile coverFile) {
        Video video = videoMapper.selectById(id);
        if (video == null) {
            throw new RuntimeException("视频不存在: id=" + id);
        }
        try {
            String coverPath = fileStorageService.saveCover(coverFile);
            video.setCoverPath(coverPath);
            videoMapper.updateById(video);
            log.info("视频封面已更新: id={}", id);
            return video;
        } catch (IOException e) {
            log.error("封面更新失败", e);
            throw new RuntimeException("封面更新失败: " + e.getMessage());
        }
    }

    /**
     * 下架视频（软删除，不删文件）
     */
    @Override
    public void offline(Long id) {
        Video video = videoMapper.selectById(id);
        if (video == null) {
            throw new RuntimeException("视频不存在: id=" + id);
        }
        video.setStatus(0);
        videoMapper.updateById(video);
        log.info("视频已下架: id={}", id);
    }
}
