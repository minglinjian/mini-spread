package com.minispread.admin.service;

import com.minispread.admin.dto.BatchUploadResult;
import com.minispread.admin.dto.PrepareUploadResponse;
import com.minispread.admin.entity.Video;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * 视频管理服务接口
 */
public interface VideoAdminService {

    /**
     * 上传视频（服务端中转，已废弃 — 推荐用 prepareUpload + saveVideo 直传方案）
     */
    Video upload(String title, MultipartFile videoFile, MultipartFile coverFile);

    /**
     * 准备上传 — 生成 COS key 和预签名 URL
     * @param title    视频标题
     * @param videoExt 视频扩展名
     * @param coverExt 封面扩展名
     * @return COS key + 预签名上传 URL
     */
    PrepareUploadResponse prepareUpload(String title, String videoExt, String coverExt);

    /**
     * 保存视频记录 — 前端直传 COS 成功后调用
     * @param title    视频标题
     * @param videoKey 视频 COS key
     * @param coverKey 封面 COS key
     * @return 保存的视频实体
     */
    Video saveVideo(String title, String videoKey, String coverKey);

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

    /**
     * 批量上传视频 — 解析 CSV，从本地路径读取文件并入库
     * @param file CSV 文件
     * @return 批量上传结果（总数/成功数/失败明细）
     */
    BatchUploadResult batchUpload(MultipartFile file);
}
