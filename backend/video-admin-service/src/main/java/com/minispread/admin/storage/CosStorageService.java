package com.minispread.admin.storage;

import com.minispread.admin.config.CosConfig;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.model.ObjectMetadata;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URL;
import java.util.Date;
import java.util.UUID;

/**
 * 腾讯云 COS 文件存储服务
 * 视频存 videos/，封面存 covers/
 * 返回 COS key，URL 由调用方拼接 cdnDomain
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CosStorageService {

    private final COSClient cosClient;
    private final CosConfig cosConfig;

    /**
     * 上传视频到 COS
     * @param file 上传的视频文件
     * @return COS key，如 "videos/uuid.mp4"
     */
    public String saveVideo(MultipartFile file) throws IOException {
        return saveFile(file, "videos", "video/mp4");
    }

    /**
     * 上传封面到 COS
     * @param file 上传的封面文件
     * @return COS key，如 "covers/uuid.jpg"
     */
    public String saveCover(MultipartFile file) throws IOException {
        return saveFile(file, "covers", "image/jpeg");
    }

    /**
     * 删除 COS 对象
     */
    public void delete(String key) {
        cosClient.deleteObject(cosConfig.getBucket(), key);
        log.info("COS 文件已删除: {}", key);
    }

    /**
     * 生成预签名上传 URL（前端直传 COS）
     * @param key        COS 对象 key，如 "videos/uuid.mp4"
     * @param expiration 过期时间
     * @return 预签名 PUT URL
     */
    public URL generatePresignedUploadUrl(String key, Date expiration) {
        return cosClient.generatePresignedUrl(
                cosConfig.getBucket(), key, expiration, HttpMethodName.PUT);
    }

    /**
     * 生成预签名下载 URL（私有 bucket 访问）
     * @param key        COS 对象 key，如 "videos/uuid.mp4"
     * @param expiration 过期时间
     * @return 预签名 GET URL
     */
    public URL generatePresignedDownloadUrl(String key, Date expiration) {
        return cosClient.generatePresignedUrl(
                cosConfig.getBucket(), key, expiration, HttpMethodName.GET);
    }

    /**
     * 生成 COS key
     * @param dir       目录前缀，如 "videos" 或 "covers"
     * @param extension 文件扩展名，如 ".mp4"
     * @return COS key，如 "videos/uuid.mp4"
     */
    public String generateKey(String dir, String extension) {
        return dir + "/" + UUID.randomUUID().toString() + extension;
    }

    /**
     * 通用上传方法
     * 生成 UUID 文件名，保留原始扩展名
     */
    private String saveFile(MultipartFile file, String dir, String defaultContentType) throws IOException {
        String originalName = file.getOriginalFilename();
        String extension = "";
        if (originalName != null && originalName.contains(".")) {
            extension = originalName.substring(originalName.lastIndexOf("."));
        }
        String key = dir + "/" + UUID.randomUUID().toString() + extension;

        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(file.getSize());
        metadata.setContentType(defaultContentType);

        cosClient.putObject(cosConfig.getBucket(), key, file.getInputStream(), metadata);
        log.info("COS 上传成功: {}", key);

        return key;
    }
}
