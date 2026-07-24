package com.minispread.admin.service;

import com.minispread.admin.entity.Video;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * 视频管理服务接口
 */
public interface VideoAdminService {

    /**
     * 上传视频
     */
    Video upload(String title, MultipartFile videoFile, MultipartFile coverFile);

    /**
     * 修改视频（标题和/或封面，至少一个不为空）
     */
    Video update(Long id, String title, MultipartFile coverFile);

    /**
     * 下架视频（软删除）
     */
    void offline(Long id);

    /**
     * 发布视频（重新上架）
     */
    void publish(Long id);

    /**
     * 分页查询视频列表（支持 ID 精确匹配、标题模糊搜索、状态过滤）
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @param id 视频 ID 精确匹配（可选）
     * @param title 标题模糊搜索（可选）
     * @param status 状态过滤：null=全部, 0=下架, 1=已发布（可选）
     * @return { records: [...], total: N, page: N, size: N }
     */
    Map<String, Object> listVideos(int page, int size, Long id, String title, Integer status);
}
