package com.minispread.admin.storage;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.PostConstruct;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;

/**
 * 本地文件存储服务
 * 视频存 uploads/videos/，封面存 uploads/covers/
 */
@Slf4j
@Service
public class FileStorageService {

    @Value("${mini-spread.upload.path}")
    private String uploadPath;

    @Value("${mini-spread.upload.video-dir}")
    private String videoDir;

    @Value("${mini-spread.upload.cover-dir}")
    private String coverDir;

    private Path basePath;

    /**
     * 将相对路径转为绝对路径，避免 Tomcat 临时目录问题
     */
    @PostConstruct
    public void init() {
        Path path = Paths.get(uploadPath);
        if (!path.isAbsolute()) {
            path = Paths.get(System.getProperty("user.dir")).resolve(path);
        }
        this.basePath = path.toAbsolutePath().normalize();
        log.info("文件存储根目录: {}", basePath);
    }

    /**
     * 保存视频文件
     * @param file 上传的视频文件
     * @return 相对路径，如 "videos/uuid.mp4"
     */
    public String saveVideo(MultipartFile file) throws IOException {
        return saveFile(file, videoDir);
    }

    /**
     * 保存封面图片
     * @param file 上传的封面文件
     * @return 相对路径，如 "covers/uuid.jpg"
     */
    public String saveCover(MultipartFile file) throws IOException {
        return saveFile(file, coverDir);
    }

    /**
     * 从本地路径复制文件到 uploads 目录（批量上传用）
     * @param sourcePath 源文件本地绝对路径
     * @param subDir 目标子目录（videos 或 covers）
     * @return 相对路径，如 "videos/uuid.mp4"
     */
    public String saveFromLocalPath(String sourcePath, String subDir) throws IOException {
        Path source = Paths.get(sourcePath);
        if (!Files.exists(source)) {
            throw new IOException("文件不存在: " + sourcePath);
        }

        String fileName = source.getFileName().toString();
        String extension = "";
        int dot = fileName.lastIndexOf('.');
        if (dot >= 0) {
            extension = fileName.substring(dot);
        }
        String newName = UUID.randomUUID().toString() + extension;

        Path dirPath = basePath.resolve(subDir);
        Files.createDirectories(dirPath);

        Path targetPath = dirPath.resolve(newName);
        Files.copy(source, targetPath);

        log.info("文件从 {} 复制到 {}", sourcePath, targetPath);

        return subDir + "/" + newName;
    }

    /**
     * 通用保存方法
     * 生成 UUID 文件名，保留原始扩展名
     */
    private String saveFile(MultipartFile file, String subDir) throws IOException {
        // 确保目录存在（基于绝对路径）
        Path dirPath = basePath.resolve(subDir);
        Files.createDirectories(dirPath);

        // 生成唯一文件名: uuid.扩展名
        String originalName = file.getOriginalFilename();
        String extension = "";
        if (originalName != null && originalName.contains(".")) {
            extension = originalName.substring(originalName.lastIndexOf("."));
        }
        String fileName = UUID.randomUUID().toString() + extension;

        // 保存文件
        Path filePath = dirPath.resolve(fileName);
        file.transferTo(filePath.toFile());

        log.info("文件保存成功: {}", filePath);

        // 返回相对路径（用于存库和访问）
        return subDir + "/" + fileName;
    }
}
