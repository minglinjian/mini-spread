package com.minispread.admin.service;

import com.minispread.admin.entity.Video;
import org.springframework.web.multipart.MultipartFile;

/**
 * 视频管理服务接口
 */
public interface VideoAdminService {

    /**
     * 上传视频
     * @param title     标题
     * @param videoFile 视频文件
     * @param coverFile 封面文件
     * @return 保存后的 Video 实体
     */
    Video upload(String title, MultipartFile videoFile, MultipartFile coverFile);

    /**
     * 修改视频标题
     * @param id    视频ID
     * @param title 新标题
     */
    Video updateTitle(Long id, String title);

    /**
     * 修改视频封面
     * @param id        视频ID
     * @param coverFile 新封面文件
     */
    Video updateCover(Long id, MultipartFile coverFile);

    /**
     * 下架视频（软删除）
     * @param id 视频ID
     */
    void offline(Long id);
}
