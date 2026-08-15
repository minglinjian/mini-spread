# t_video → t_video_info 重构 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将视频主表从 `t_video` 迁移到新表 `t_video_info`，计数拆分到 `t_video_stat`，全链路（管理后台 + 三个服务）支持 cate/keyword/tags 字段，上传默认 status=0。

**Architecture:** 新建两张表（旧 `t_video` 保留不动，不迁移数据）；video-admin-service 写 `t_video_info`（status 默认 0）、video-recommend-service 读 `t_video_info` LEFT JOIN `t_video_stat` 补全计数、job-service upsert `t_video_stat` 并以 JOIN 重建 `video:popular`；管理后台 5 处 UI（过滤/展示/编辑/上传/批量上传）支持新字段。推荐接口响应字段不变，小程序零改动。

**Tech Stack:** Java 8 + Spring Boot 2.7.18（MyBatis-Plus、JdbcTemplate）、React 19 + Vite 8 + TS + Ant Design 6、MySQL 8、Redis 7。

**Spec:** [docs/superpowers/specs/2026-08-15-t-video-info-refactor-design.md](../specs/2026-08-15-t-video-info-refactor-design.md) — 本计划按该 spec 展开，执行前先读 spec。

## Global Constraints

- Java 8：只用 `javax.*`，禁用 var/records/text blocks
- 全库注释、文档、UI 文案、commit message 均为中文；conventional commits（`feat:`/`docs:` 等）
- 全仓库无自动化测试（spec 明确不引入）——本计划以「编译/构建通过 + Task 11 手动联调」为验证手段，不写测试
- 提交直接上 main（项目惯例，无 PR 流程）
- 后端无 mvnw wrapper：编译用 `cd backend/<service> && mvn -s settings.xml compile`
- 前端构建用 `cd frontends/video-admin-web && npm run build`（tsc 全量类型检查）
- 禁止读写 `.env`（本计划不涉及）；不修改 Redis 配置前缀
- 本地验证依赖：MySQL 8（localhost:3306/mini_spread，root/root）、Redis 7（localhost:6379 无密码）已就绪

---

### Task 1: schema.sql 新增 t_video_info 与 t_video_stat

**Files:**
- Modify: `backend/data/schema.sql:26-45`（在 t_video 定义后插入两张新表）

**Interfaces:**
- Produces: 表 `t_video_info`（11 字段）与 `t_video_stat`（6 字段），供 Task 2/3/4 的实体与 SQL 使用

- [ ] **Step 1: 在 t_video 建表语句之后插入两张新表**

在 `backend/data/schema.sql` 中 `t_video` 建表语句结束（原第 45 行 `) ENGINE=InnoDB ... COMMENT='视频表';`）之后，插入以下内容：

```sql
-- ============================================================
-- 2b. 视频信息表 (视频管理服务 :8082 管理)
--     原 t_video 拆分而来：元数据入 t_video_info，计数入 t_video_stat
--     旧 t_video 表已废弃（待手动删除），数据不迁移
-- ============================================================
CREATE TABLE IF NOT EXISTS t_video_info (
    id          BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '视频ID',
    title       VARCHAR(128)    NOT NULL DEFAULT ''      COMMENT '标题',
    cover_path  VARCHAR(512)    NOT NULL DEFAULT ''      COMMENT '封面图 COS key',
    video_path  VARCHAR(512)    NOT NULL DEFAULT ''      COMMENT '视频文件 COS key',
    cate        VARCHAR(32)     NOT NULL DEFAULT ''      COMMENT '分类ID（离线映射，只存ID不做校验）',
    keyword     VARCHAR(256)    NOT NULL DEFAULT ''      COMMENT '关键词，逗号分隔',
    tags        VARCHAR(256)    NOT NULL DEFAULT ''      COMMENT '标签，逗号分隔',
    status      TINYINT         NOT NULL DEFAULT 0       COMMENT '状态: 1-已发布 0-未上架(上传默认0，人工审核后发布)',
    duration    INT             NOT NULL DEFAULT 0       COMMENT '时长(秒)',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上传时间',
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (id),
    KEY idx_status (status),
    KEY idx_cate (cate)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='视频信息表';

CREATE TABLE IF NOT EXISTS t_video_stat (
    id          BIGINT          NOT NULL                 COMMENT '视频ID，对应 t_video_info.id',
    like_count  INT             NOT NULL DEFAULT 0       COMMENT '点赞数(定时聚合)',
    share_count INT             NOT NULL DEFAULT 0       COMMENT '分享数(定时聚合)',
    fav_count   INT             NOT NULL DEFAULT 0       COMMENT '收藏数(定时聚合)',
    play_count  INT             NOT NULL DEFAULT 0       COMMENT '播放数(定时聚合)',
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后聚合时间',
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='视频计数表';
```

- [ ] **Step 2: 将 t_video 建表语句标注为废弃**

把原第 27-28 行注释：

```sql
-- 2. 视频表 (视频管理服务 :8082 管理)
--    计数由推荐服务定时任务聚合 t_video_action_log 后更新
```

替换为：

```sql
-- 2. 视频表 (已废弃，迁移至 t_video_info + t_video_stat，待手动删除)
--    仅保留建表语句供旧环境兼容，新代码不再读写此表
```

- [ ] **Step 3: 本地 MySQL 执行验证 DDL 幂等**

Run:

```bash
docker exec -i $(docker ps -qf name=mysql) mysql -uroot -proot mini_spread < backend/data/schema.sql
# 无容器时用宿主 mysql 客户端：
# mysql -h127.0.0.1 -uroot -proot mini_spread < backend/data/schema.sql
```

Expected: 无报错；再执行一次同样成功（幂等）。

- [ ] **Step 4: 确认两张新表结构**

Run: `docker exec -i $(docker ps -qf name=mysql) mysql -uroot -proot mini_spread -e "SHOW CREATE TABLE t_video_info\G SHOW CREATE TABLE t_video_stat\G"`
Expected: 表结构与 Step 1 一致，`t_video` 仍在且未被改动。

- [ ] **Step 5: Commit**

```bash
git add backend/data/schema.sql
git commit -m "feat: schema 新增 t_video_info 与 t_video_stat，t_video 标注废弃"
```

---

### Task 2: video-admin-service 迁移 t_video_info 并支持新字段

**Files:**
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/entity/Video.java`（整体替换）
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/mapper/VideoMapper.java`（整体替换）
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/dto/SaveVideoRequest.java`（整体替换）
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/service/VideoAdminService.java`（整体替换）
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/service/impl/VideoAdminServiceImpl.java`（整体替换）
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/controller/VideoAdminController.java`（整体替换）

**Interfaces:**
- Consumes: Task 1 的表结构
- Produces: `saveVideo(title, cate, keyword, tags, videoKey, coverKey)`、`update(id, title, cate, keyword, tags, coverFile)`、`listVideos(page, size, id, title, cate, status)`；`/api/admin/video/list` 新增 `cate` 参数；`/api/admin/video/save` 请求体含 cate/keyword/tags、入库 status=0 —— Task 5/6/7/8/9 前端按此对接

- [ ] **Step 1: 替换实体 Video.java**

`entity/Video.java` 整体替换为：

```java
package com.minispread.admin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 视频实体 — 映射 t_video_info 表
 */
@Data
@TableName("t_video_info")
public class Video {

    /**
     * 视频ID，自增主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 视频标题
     */
    private String title;

    /**
     * 封面图 COS key
     */
    private String coverPath;

    /**
     * 视频文件 COS key
     */
    private String videoPath;

    /**
     * 分类ID（离线映射，只存ID不做校验）
     */
    private String cate;

    /**
     * 关键词，逗号分隔
     */
    private String keyword;

    /**
     * 标签，逗号分隔
     */
    private String tags;

    /**
     * 视频时长（秒）
     */
    private Integer duration;

    /**
     * 状态: 1-已发布 0-未上架
     */
    private Integer status;

    /**
     * 上传时间
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createdAt;

    /**
     * 最后更新时间
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime updatedAt;

    /**
     * 封面完整 URL — 非数据库字段，列表查询时由服务层拼接
     */
    @TableField(exist = false)
    private String coverUrl;

    /**
     * 视频完整 URL — 非数据库字段，列表查询时由服务层拼接
     */
    @TableField(exist = false)
    private String videoUrl;
}
```

- [ ] **Step 2: 替换 Mapper VideoMapper.java**

`mapper/VideoMapper.java` 整体替换为：

```java
package com.minispread.admin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.admin.entity.Video;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 视频 Mapper — MyBatis-Plus BaseMapper 提供通用 CRUD
 */
@Mapper
public interface VideoMapper extends BaseMapper<Video> {

    /**
     * 分页搜索视频
     * 支持按 ID 精确匹配、标题模糊搜索、分类精确匹配、状态过滤，按 created_at 倒序
     */
    @Select("<script>" +
        "SELECT * FROM t_video_info " +
        "<where>" +
        "  <if test='id != null'>" +
        "    AND id = #{id}" +
        "  </if>" +
        "  <if test='title != null and title != \"\"'>" +
        "    AND title LIKE CONCAT('%', #{title}, '%')" +
        "  </if>" +
        "  <if test='cate != null and cate != \"\"'>" +
        "    AND cate = #{cate}" +
        "  </if>" +
        "  <if test='status != null'>" +
        "    AND status = #{status}" +
        "  </if>" +
        "</where>" +
        "ORDER BY created_at DESC " +
        "LIMIT #{offset}, #{size}" +
        "</script>")
    List<Video> selectPageWithSearch(
            @Param("id") Long id,
            @Param("title") String title,
            @Param("cate") String cate,
            @Param("status") Integer status,
            @Param("offset") long offset,
            @Param("size") long size);

    /**
     * 搜索条件下的总数
     */
    @Select("<script>" +
        "SELECT COUNT(*) FROM t_video_info " +
        "<where>" +
        "  <if test='id != null'>" +
        "    AND id = #{id}" +
        "  </if>" +
        "  <if test='title != null and title != \"\"'>" +
        "    AND title LIKE CONCAT('%', #{title}, '%')" +
        "  </if>" +
        "  <if test='cate != null and cate != \"\"'>" +
        "    AND cate = #{cate}" +
        "  </if>" +
        "  <if test='status != null'>" +
        "    AND status = #{status}" +
        "  </if>" +
        "</where>" +
        "</script>")
    long countWithSearch(
            @Param("id") Long id,
            @Param("title") String title,
            @Param("cate") String cate,
            @Param("status") Integer status);
}
```

- [ ] **Step 3: 替换 SaveVideoRequest.java**

`dto/SaveVideoRequest.java` 整体替换为：

```java
package com.minispread.admin.dto;

import lombok.Data;

/**
 * 保存视频请求 — 前端直传 COS 完成后，通知服务端保存记录
 * cate/keyword/tags 可选，不传或为空时入库空串
 */
@Data
public class SaveVideoRequest {
    /** 视频标题 */
    private String title;
    /** 分类ID（离线映射，可选） */
    private String cate;
    /** 关键词，逗号分隔（可选） */
    private String keyword;
    /** 标签，逗号分隔（可选） */
    private String tags;
    /** 视频 COS key */
    private String videoKey;
    /** 封面 COS key */
    private String coverKey;
}
```

- [ ] **Step 4: 替换服务接口 VideoAdminService.java**

`service/VideoAdminService.java` 整体替换为：

```java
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
     * 准备上传 — 生成 COS key 和预签名 URL
     * @param title    视频标题
     * @param videoExt 视频扩展名
     * @param coverExt 封面扩展名
     * @return COS key + 预签名上传 URL
     */
    PrepareUploadResponse prepareUpload(String title, String videoExt, String coverExt);

    /**
     * 保存视频记录 — 前端直传 COS 成功后调用
     * status 默认 0（未上架），人工审核后通过 publish 接口上架
     * @param title    视频标题
     * @param cate     分类ID（可空，入库空串）
     * @param keyword  关键词（可空，入库空串）
     * @param tags     标签（可空，入库空串）
     * @param videoKey 视频 COS key
     * @param coverKey 封面 COS key
     * @return 保存的视频实体
     */
    Video saveVideo(String title, String cate, String keyword, String tags, String videoKey, String coverKey);

    /**
     * 修改视频 — 表单全量覆盖 title/cate/keyword/tags，coverFile 可选（不传不换封面）
     * title 必填非空
     */
    Video update(Long id, String title, String cate, String keyword, String tags, MultipartFile coverFile);

    /**
     * 下架视频（软删除）
     */
    void offline(Long id);

    /**
     * 发布视频（重新上架）
     */
    void publish(Long id);

    /**
     * 分页查询视频列表（支持 ID 精确匹配、标题模糊搜索、分类精确匹配、状态过滤）
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @param id 视频 ID 精确匹配（可选）
     * @param title 标题模糊搜索（可选）
     * @param cate 分类ID精确匹配（可选）
     * @param status 状态过滤：null=全部, 0=未上架, 1=已发布（可选）
     * @return { records: [...], total: N, page: N, size: N }
     */
    Map<String, Object> listVideos(int page, int size, Long id, String title, String cate, Integer status);

    /**
     * 批量上传视频 — 解析 CSV（6 列），从 HTTP(S) URL 下载文件上传到 COS 并入库
     * @param file CSV 文件
     * @return 批量上传结果（总数/成功数/失败明细）
     */
    BatchUploadResult batchUpload(MultipartFile file);
}
```

- [ ] **Step 5: 替换服务实现 VideoAdminServiceImpl.java**

`service/impl/VideoAdminServiceImpl.java` 整体替换为（含原文件 4 个未变动的私有方法，可直接整文件覆盖）：

```java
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
 * 负责视频的上传、修改、下架、发布、分页列表
 * 上传的 status 默认 0（未上架），人工审核后通过发布接口上架
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VideoAdminServiceImpl implements VideoAdminService {

    /** 上传默认状态：未上架（人工审核后发布） */
    private static final int STATUS_UNPUBLISHED = 0;

    private final VideoMapper videoMapper;
    private final CosStorageService cosStorageService;
    private final CosConfig cosConfig;
    private final COSClient cosClient;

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
     * status 默认 0（未上架），人工审核后手动发布
     */
    @Override
    public Video saveVideo(String title, String cate, String keyword, String tags, String videoKey, String coverKey) {
        Video video = new Video();
        video.setTitle(title);
        video.setCate(trimToEmpty(cate));
        video.setKeyword(trimToEmpty(keyword));
        video.setTags(trimToEmpty(tags));
        video.setVideoPath(videoKey);
        video.setCoverPath(coverKey);
        video.setDuration(0);
        video.setStatus(STATUS_UNPUBLISHED);

        videoMapper.insert(video);
        log.info("视频记录保存成功: id={}, title={}, cate={}, status={}",
                video.getId(), title, video.getCate(), video.getStatus());
        return video;
    }

    /**
     * 修改视频 — 表单全量覆盖 title/cate/keyword/tags，coverFile 可选（不传不换封面）
     */
    @Override
    public Video update(Long id, String title, String cate, String keyword, String tags, MultipartFile coverFile) {
        Video video = videoMapper.selectById(id);
        if (video == null) {
            throw new RuntimeException("视频不存在: id=" + id);
        }

        if (title == null || title.trim().isEmpty()) {
            throw new RuntimeException("标题不能为空");
        }

        video.setTitle(title.trim());
        video.setCate(trimToEmpty(cate));
        video.setKeyword(trimToEmpty(keyword));
        video.setTags(trimToEmpty(tags));

        if (coverFile != null && !coverFile.isEmpty()) {
            try {
                String coverPath = cosStorageService.saveCover(coverFile);
                video.setCoverPath(coverPath);
            } catch (IOException e) {
                log.error("封面更新失败", e);
                throw new RuntimeException("封面更新失败: " + e.getMessage());
            }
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
     * 分页查询视频列表（支持 ID 精确匹配、标题模糊搜索、分类精确匹配、状态过滤）
     */
    @Override
    public Map<String, Object> listVideos(int page, int size, Long id, String title, String cate, Integer status) {
        String tl = (title != null && !title.trim().isEmpty()) ? title.trim() : null;
        String cl = (cate != null && !cate.trim().isEmpty()) ? cate.trim() : null;

        long offset = (long) (page - 1) * size;
        List<Video> records = videoMapper.selectPageWithSearch(id, tl, cl, status, offset, size);
        long total = videoMapper.countWithSearch(id, tl, cl, status);

        // 组装 CDN URL（CDN 回源鉴权访问私有 bucket）
        String cdn = cosConfig.getCdnDomain();
        for (Video v : records) {
            v.setCoverUrl(cdn + "/" + v.getCoverPath());
            v.setVideoUrl(cdn + "/" + v.getVideoPath());
        }

        Map<String, Object> result = new HashMap<>();
        result.put("records", records);
        result.put("total", total);
        result.put("page", page);
        result.put("size", size);
        return result;
    }

    /**
     * 批量上传视频 — 解析 CSV（6 列），从 HTTP(S) URL 下载文件上传到 COS 并入库
     * CSV 每行: 标题,分类,关键词,标签,封面URL,视频URL；入库 status=0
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
                if (parts.length < 6) {
                    result.addFailure(lineNumber, "",
                            "格式错误：需要 6 列（标题,分类,关键词,标签,封面URL,视频URL），实际 " + parts.length + " 列");
                    continue;
                }

                String title = parts[0].trim();
                String cate = parts[1].trim();
                String keyword = parts[2].trim();
                String tags = parts[3].trim();
                String coverPath = parts[4].trim();
                String videoPath = parts[5].trim();

                if (title.isEmpty()) {
                    result.addFailure(lineNumber, "", "标题为空");
                    continue;
                }

                String coverKey = null;
                String videoKey = null;
                try {
                    String coverExt = getExtension(coverPath);
                    coverKey = "covers/" + UUID.randomUUID().toString() + coverExt;
                    String videoExt = getExtension(videoPath);
                    videoKey = "videos/" + UUID.randomUUID().toString() + videoExt;

                    uploadToCos(coverPath, coverKey, "image/jpeg");
                    uploadToCos(videoPath, videoKey, "video/mp4");

                    Video video = new Video();
                    video.setTitle(title);
                    video.setCate(cate);
                    video.setKeyword(keyword);
                    video.setTags(tags);
                    video.setCoverPath(coverKey);
                    video.setVideoPath(videoKey);
                    video.setDuration(0);
                    video.setStatus(STATUS_UNPUBLISHED);
                    videoMapper.insert(video);

                    result.setSuccess(result.getSuccess() + 1);
                    log.info("批量上传成功 [行{}]: title={}, cate={}", lineNumber, title, cate);
                } catch (Exception e) {
                    // 清理本行已上传的 COS 对象，避免孤儿文件
                    cleanupCosObject(coverKey);
                    cleanupCosObject(videoKey);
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

    /**
     * null 归一化为空串，避免 DB 写入 null
     */
    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    /**
     * 删除 COS 对象（失败清理用，忽略删除异常）
     */
    private void cleanupCosObject(String key) {
        if (key == null) return;
        try {
            cosClient.deleteObject(cosConfig.getBucket(), key);
            log.info("已清理 COS 对象: {}", key);
        } catch (Exception e) {
            log.warn("清理 COS 对象失败: {}, reason={}", key, e.getMessage());
        }
    }

    private String getExtension(String path) {
        // 去掉 URL query 参数再取扩展名
        String p = path;
        int q = p.indexOf('?');
        if (q >= 0) {
            p = p.substring(0, q);
        }
        int dot = p.lastIndexOf('.');
        return dot >= 0 ? p.substring(dot) : "";
    }

    /**
     * 上传文件到 COS，仅支持 HTTP(S) URL
     * 手动跟随重定向：Java 8 HttpURLConnection 自动跟随 301 后
     * getInputStream() 返回空流，导致 COS 写入 0 字节
     */
    private void uploadToCos(String path, String cosKey, String contentType) throws IOException {
        if (!path.startsWith("http://") && !path.startsWith("https://")) {
            throw new IOException("仅支持 HTTP(S) 地址: " + path);
        }

        java.net.HttpURLConnection conn = null;
        String currentUrl = path;
        boolean ok = false;

        for (int redirect = 0; redirect <= 5; redirect++) {
            java.net.URL url = new java.net.URL(currentUrl);
            conn = (java.net.HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(60000);
            int code = conn.getResponseCode();

            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null) {
                    throw new IOException("重定向缺少 Location 头: " + currentUrl);
                }
                // 支持相对路径 Location
                currentUrl = new java.net.URL(new java.net.URL(currentUrl), location).toString();
                log.info("跟随重定向: {} -> {}", path, currentUrl);
                continue;
            }
            if (code != 200) {
                conn.disconnect();
                throw new IOException("下载失败 [" + code + "]: " + currentUrl);
            }
            ok = true;
            break;
        }

        if (!ok) {
            throw new IOException("重定向次数超过 5 次: " + path);
        }

        long contentLength = conn.getContentLengthLong();
        try (java.io.InputStream s = conn.getInputStream()) {
            ObjectMetadata meta = new ObjectMetadata();
            meta.setContentType(contentType);
            meta.setContentLength(contentLength);
            cosClient.putObject(cosConfig.getBucket(), cosKey, s, meta);
            log.info("文件上传成功: {} -> {}", path, cosKey);
        }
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
```

- [ ] **Step 6: 替换 Controller VideoAdminController.java**

`controller/VideoAdminController.java` 整体替换为：

```java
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
```

- [ ] **Step 7: 编译验证**

Run: `cd backend/video-admin-service && mvn -s settings.xml compile`
Expected: BUILD SUCCESS，无编译错误。

- [ ] **Step 8: 全库 grep 确认无 t_video 残留引用**

Run: `grep -rn "t_video\b" backend/video-admin-service/src/main/java/ || echo "无残留"`
Expected: 输出「无残留」（`t_video_action_log` 不出现在本服务，可忽略误报检查）。

- [ ] **Step 9: Commit**

```bash
git add backend/video-admin-service/src/main/java/com/minispread/admin/
git commit -m "feat: video-admin-service 迁移 t_video_info，支持 cate/keyword/tags 且上传默认未上架"
```

---

### Task 3: video-recommend-service 迁移 t_video_info + JOIN 统计表

**Files:**
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/entity/Video.java`（整体替换）
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/mapper/VideoMapper.java`（整体替换）
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/dto/VideoVO.java`（整体替换）

**Interfaces:**
- Consumes: Task 1 的表结构
- Produces: `selectByIdsIn(ids)` 返回含计数（JOIN 填充）的视频列表；VideoVO 响应字段与现状一致（含 4 个计数，不含 cate/keyword/tags）

- [ ] **Step 1: 替换实体 Video.java**

`entity/Video.java` 整体替换为：

```java
package com.minispread.recommend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 视频实体（只读） — 映射 t_video_info 表
 * 计数来自 t_video_stat（LEFT JOIN 填充，无统计行时为 0）
 * 推荐服务只查询，不修改
 */
@Data
@TableName("t_video_info")
public class Video {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String title;

    private String coverPath;

    private String videoPath;

    private Integer duration;

    /** 点赞数 — JOIN t_video_stat 填充 */
    private Integer likeCount;

    /** 分享数 — JOIN t_video_stat 填充 */
    private Integer shareCount;

    /** 收藏数 — JOIN t_video_stat 填充 */
    private Integer favCount;

    /** 播放数 — JOIN t_video_stat 填充 */
    private Integer playCount;

    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
```

- [ ] **Step 2: 替换 Mapper VideoMapper.java**

`mapper/VideoMapper.java` 整体替换为：

```java
package com.minispread.recommend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.recommend.entity.Video;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 视频 Mapper — 只用于步骤②按 ID 补全信息（召回禁止走 MySQL）
 * 补全时 LEFT JOIN t_video_stat 取计数，无统计行的视频计数为 0
 */
@Mapper
public interface VideoMapper extends BaseMapper<Video> {

    /**
     * 按 ID 列表查询上架视频及其计数
     *
     * @param ids 召回切片后的视频 ID（Java 侧按此顺序重排）
     * @return 视频列表（含计数，无统计行时计数为 0）
     */
    @Select("<script>" +
            "SELECT v.*, " +
            "  COALESCE(s.like_count, 0)  AS like_count, " +
            "  COALESCE(s.share_count, 0) AS share_count, " +
            "  COALESCE(s.fav_count, 0)   AS fav_count, " +
            "  COALESCE(s.play_count, 0)  AS play_count " +
            "FROM t_video_info v " +
            "LEFT JOIN t_video_stat s ON v.id = s.id " +
            "WHERE v.status = 1 AND v.id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            "</script>")
    List<Video> selectByIdsIn(@Param("ids") List<Long> ids);
}
```

- [ ] **Step 3: 替换 VideoVO.java（仅 filePath → videoPath）**

`dto/VideoVO.java` 整体替换为：

```java
package com.minispread.recommend.dto;

import com.minispread.recommend.entity.Video;
import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 视频视图对象 — 返回给前端的视频数据
 * 本地路径转为完整 URL；响应字段与旧版完全一致（含计数，不含 cate/keyword/tags）
 */
@Data
@AllArgsConstructor
public class VideoVO {

    private Long id;
    private String title;
    private String coverUrl;       // 完整封面 URL
    private String videoUrl;       // 完整视频 URL
    private Integer duration;
    private Integer likeCount;
    private Integer shareCount;
    private Integer favCount;
    private Integer playCount;

    /**
     * 从 Video 实体转换，拼接 CDN 域名
     */
    public static VideoVO from(Video video, String cdnDomain) {
        return new VideoVO(
                video.getId(),
                video.getTitle(),
                cdnDomain + "/" + video.getCoverPath(),
                cdnDomain + "/" + video.getVideoPath(),
                video.getDuration(),
                video.getLikeCount(),
                video.getShareCount(),
                video.getFavCount(),
                video.getPlayCount()
        );
    }
}
```

- [ ] **Step 4: 编译验证**

Run: `cd backend/video-recommend-service && mvn -s settings.xml compile`
Expected: BUILD SUCCESS。

- [ ] **Step 5: 确认无残留引用**

Run: `grep -rn "t_video\b\|getFilePath" backend/video-recommend-service/src/main/java/ || echo "无残留"`
Expected: 输出「无残留」。

- [ ] **Step 6: Commit**

```bash
git add backend/video-recommend-service/src/main/java/com/minispread/recommend/
git commit -m "feat: video-recommend-service 改读 t_video_info 并 JOIN t_video_stat 取计数"
```

---

### Task 4: job-service 计数回写迁移 t_video_stat

**Files:**
- Modify: `backend/job-service/src/main/java/com/minispread/job/schedule/CountAggregateJob.java`（整体替换）

**Interfaces:**
- Consumes: Task 1 的表结构
- Produces: `t_video_stat` 计数 upsert 写入；`video:popular` ZSet 按 `t_video_info LEFT JOIN t_video_stat` 重建（key 与 member 格式不变，Task 11 验证）

- [ ] **Step 1: 替换 CountAggregateJob.java**

`schedule/CountAggregateJob.java` 整体替换为：

```java
package com.minispread.job.schedule;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 计数聚合定时任务
 *
 * 每 5 分钟执行一次:
 * 1. 从 t_video_action_log 聚合 play/like/share/fav 计数
 * 2. upsert 写入 t_video_stat 对应计数字段
 * 3. JOIN t_video_info/t_video_stat 按 play_count 重建 Redis 热门 ZSet
 *
 * 说明: 计数是最终一致性的，有 5 分钟延迟
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CountAggregateJob {

    private static final String POPULAR_KEY = "video:popular";

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redisTemplate;

    /**
     * 每 5 分钟执行一次增量聚合
     */
    @Scheduled(fixedDelayString = "${job.aggregate.interval-ms}")
    public void aggregate() {
        log.info("===== 定时聚合开始 =====");

        try {
            // 1. 从日志表聚合各 action 计数
            String sql = "SELECT video_id, action, COUNT(*) AS cnt " +
                    "FROM t_video_action_log " +
                    "GROUP BY video_id, action";
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);

            if (rows.isEmpty()) {
                log.info("无日志数据，跳过聚合");
                return;
            }

            // 2. 按 video_id 汇总各 action 次数
            Map<Long, Map<String, Integer>> videoStats = new HashMap<>();
            for (Map<String, Object> row : rows) {
                Long videoId = ((Number) row.get("video_id")).longValue();
                String action = (String) row.get("action");
                int cnt = ((Number) row.get("cnt")).intValue();

                videoStats.computeIfAbsent(videoId, k -> new HashMap<>())
                        .merge(action, cnt, Integer::sum);
            }

            // 3. upsert 写入 t_video_stat（新视频可能无统计行，纯 UPDATE 会漏写）
            for (Map.Entry<Long, Map<String, Integer>> entry : videoStats.entrySet()) {
                Long videoId = entry.getKey();
                Map<String, Integer> stats = entry.getValue();

                int likes = stats.getOrDefault("like", 0);
                int shares = stats.getOrDefault("share", 0);
                int favs = stats.getOrDefault("fav", 0);
                int plays = stats.getOrDefault("play", 0);

                jdbcTemplate.update(
                        "INSERT INTO t_video_stat (id, like_count, share_count, fav_count, play_count) " +
                                "VALUES (?, ?, ?, ?, ?) " +
                                "ON DUPLICATE KEY UPDATE " +
                                "like_count = VALUES(like_count), " +
                                "share_count = VALUES(share_count), " +
                                "fav_count = VALUES(fav_count), " +
                                "play_count = VALUES(play_count)",
                        videoId, likes, shares, favs, plays);
            }

            // 4. 重建 Redis 热门 ZSet（按 play_count 排序，只取已发布视频）
            List<Map<String, Object>> hotList = jdbcTemplate.queryForList(
                    "SELECT v.id, COALESCE(s.play_count, 0) AS play_count " +
                            "FROM t_video_info v " +
                            "LEFT JOIN t_video_stat s ON v.id = s.id " +
                            "WHERE v.status = 1 " +
                            "ORDER BY play_count DESC LIMIT 100");

            Map<Long, Double> scores = new HashMap<>();
            for (Map<String, Object> row : hotList) {
                Long videoId = ((Number) row.get("id")).longValue();
                int playCount = ((Number) row.get("play_count")).intValue();
                scores.put(videoId, (double) playCount);
            }
            updatePopularScores(scores);

            log.info("定时聚合完成: 更新 {} 个视频, 热门缓存 {} 条", videoStats.size(), scores.size());

        } catch (Exception e) {
            log.error("定时聚合失败", e);
        }

        log.info("===== 定时聚合结束 =====");
    }

    /**
     * 更新热门视频 ZSet — 先清空再写入
     */
    private void updatePopularScores(Map<Long, Double> videoScores) {
        try {
            redisTemplate.delete(POPULAR_KEY);
            videoScores.forEach((videoId, score) ->
                    redisTemplate.opsForZSet().add(POPULAR_KEY, String.valueOf(videoId), score));
            log.info("热门视频缓存已更新, 共 {} 条", videoScores.size());
        } catch (Exception e) {
            log.warn("Redis 更新热门视频失败", e);
        }
    }
}
```

- [ ] **Step 2: 编译验证**

Run: `cd backend/job-service && mvn -s settings.xml compile`
Expected: BUILD SUCCESS。

- [ ] **Step 3: Commit**

```bash
git add backend/job-service/src/main/java/com/minispread/job/schedule/CountAggregateJob.java
git commit -m "feat: job-service 计数回写迁移 t_video_stat（upsert），热门重建 JOIN t_video_info"
```

---

### Task 5: 管理后台 types + api 层

**Files:**
- Modify: `frontends/video-admin-web/src/types/video.ts`（整体替换）
- Modify: `frontends/video-admin-web/src/api/video.ts`（整体替换）

**Interfaces:**
- Consumes: Task 2 的接口契约
- Produces: `Video` 类型含 cate/keyword/tags/videoPath（无计数）；`listVideos(page,size,id?,title?,status?,cate?)`；`saveVideo(title,videoKey,coverKey,cate?,keyword?,tags?)`；`updateVideo(id,title?,coverFile?,cate?,keyword?,tags?)` —— Task 6/7/8/9 使用这些签名

> 说明：三个函数的新参数均追加在尾部且可选，Task 6-9 逐页改造前现有调用点仍可编译。

- [ ] **Step 1: 替换 types/video.ts**

`types/video.ts` 整体替换为：

```ts
export interface Video {
  id: number;
  title: string;
  coverPath: string;
  coverUrl: string;
  videoPath: string;
  videoUrl: string;
  cate: string; // 分类ID（离线映射）
  keyword: string; // 关键词，逗号分隔
  tags: string; // 标签，逗号分隔
  duration: number;
  status: number; // 1-已发布 0-未上架
  createdAt: string;
  updatedAt: string;
}

export interface VideoPageResponse {
  records: Video[];
  total: number;
  page: number;
  size: number;
}
```

- [ ] **Step 2: 替换 api/video.ts**

`api/video.ts` 整体替换为：

```ts
import client from './client';
import type { Video, VideoPageResponse } from '../types/video';

// 登录
export async function login(
  username: string,
  password: string
): Promise<{ token: string }> {
  const res = await client.post('/admin/login', { username, password });
  return res.data.data;
}

// 分页列表 + ID精确匹配 + 标题模糊搜索 + 分类精确匹配 + 状态过滤
export async function listVideos(
  page: number,
  size: number,
  id?: number,
  title?: string,
  status?: number,
  cate?: string
): Promise<VideoPageResponse> {
  const res = await client.get('/admin/video/list', {
    params: {
      page,
      size,
      id: id || undefined,
      title: title || undefined,
      status: status !== undefined ? status : undefined,
      cate: cate || undefined,
    },
  });
  return res.data.data;
}

// 预签名上传响应
export interface PrepareUploadData {
  videoKey: string;
  coverKey: string;
  videoUploadUrl: string;
  coverUploadUrl: string;
}

// 准备上传 — 获取预签名 URL
export async function prepareUpload(
  title: string,
  videoExt: string,
  coverExt: string
): Promise<PrepareUploadData> {
  const res = await client.post('/admin/video/prepare-upload', {
    title, videoExt, coverExt,
  });
  return res.data.data;
}

// 保存视频记录 — 直传 COS 成功后通知服务端（status 默认 0 未上架）
export async function saveVideo(
  title: string,
  videoKey: string,
  coverKey: string,
  cate?: string,
  keyword?: string,
  tags?: string
): Promise<{ id: number }> {
  const res = await client.post('/admin/video/save', {
    title,
    videoKey,
    coverKey,
    cate: cate ?? '',
    keyword: keyword ?? '',
    tags: tags ?? '',
  });
  return res.data.data;
}

// 直传文件到 COS 预签名 URL
export async function uploadToCos(url: string, file: File): Promise<void> {
  await fetch(url, {
    method: 'PUT',
    body: file,
    headers: {
      'Content-Type': file.type,
    },
  });
}

// 修改视频（表单全量提交：title/cate/keyword/tags 必发，coverFile 可选）
export async function updateVideo(
  id: number,
  title?: string,
  coverFile?: File,
  cate?: string,
  keyword?: string,
  tags?: string
): Promise<Video> {
  const formData = new FormData();
  formData.append('title', title ?? '');
  formData.append('cate', cate ?? '');
  formData.append('keyword', keyword ?? '');
  formData.append('tags', tags ?? '');
  if (coverFile) {
    formData.append('coverFile', coverFile);
  }

  const res = await client.put(`/admin/video/${id}`, formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
  return res.data.data;
}

// 下架视频
export async function offlineVideo(id: number): Promise<void> {
  await client.post(`/admin/video/${id}/offline`);
}

// 发布视频
export async function publishVideo(id: number): Promise<void> {
  await client.post(`/admin/video/${id}/publish`);
}

// 批量上传结果类型
export interface BatchUploadResult {
  total: number;
  success: number;
  failures: Array<{ line: number; title: string; reason: string }>;
}

// 批量上传
export async function batchUpload(file: File): Promise<BatchUploadResult> {
  const formData = new FormData();
  formData.append('file', file);
  const res = await client.post('/admin/video/batch-upload', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
  return res.data.data;
}
```

- [ ] **Step 3: 构建验证**

Run: `cd frontends/video-admin-web && npm run build`
Expected: 构建成功（现有页面调用旧签名仍可编译，因新参数可选）。

- [ ] **Step 4: Commit**

```bash
git add frontends/video-admin-web/src/types/video.ts frontends/video-admin-web/src/api/video.ts
git commit -m "feat: 管理后台类型与 API 层支持 cate/keyword/tags"
```

---

### Task 6: 视频列表页（过滤 + 展示 + 状态文案）

**Files:**
- Modify: `frontends/video-admin-web/src/pages/videos/VideoListPage.tsx`（整体替换）

**Interfaces:**
- Consumes: Task 5 的 `listVideos(page,size,id?,title?,status?,cate?)` 与 `Video` 类型

- [ ] **Step 1: 替换 VideoListPage.tsx**

`pages/videos/VideoListPage.tsx` 整体替换为：

```tsx
import { useState, useEffect, useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import { Table, Button, Input, Select, Space, Tag, Image, Modal, message } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { SearchOutlined, PlusOutlined, PlayCircleOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { listVideos, offlineVideo, publishVideo } from '../../api/video';
import type { Video } from '../../types/video';
import EditVideoModal from './EditVideoModal';

export default function VideoListPage() {
  const navigate = useNavigate();
  const [data, setData] = useState<Video[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [searchId, setSearchId] = useState<number | undefined>(undefined);
  const [searchTitle, setSearchTitle] = useState('');
  const [cateFilter, setCateFilter] = useState('');
  const [statusFilter, setStatusFilter] = useState<number | undefined>(undefined);
  const [loading, setLoading] = useState(false);
  const [editModalOpen, setEditModalOpen] = useState(false);
  const [editingVideo, setEditingVideo] = useState<Video | null>(null);
  const [videoModalOpen, setVideoModalOpen] = useState(false);
  const [playingVideo, setPlayingVideo] = useState<Video | null>(null);

  const fetchData = useCallback(
    async (p: number, id?: number, tl?: string, ct?: string, st?: number) => {
      setLoading(true);
      try {
        const res = await listVideos(p, 10, id, tl, st, ct);
        setData(res.records);
        setTotal(res.total);
        setPage(res.page);
      } catch {
        // error handled in interceptor
      } finally {
        setLoading(false);
      }
    },
    []
  );

  useEffect(() => {
    fetchData(1, undefined, '', '', undefined);
  }, [fetchData]);

  const handleSearch = () => {
    fetchData(1, searchId, searchTitle, cateFilter, statusFilter);
  };

  const handleReset = () => {
    setSearchId(undefined);
    setSearchTitle('');
    setCateFilter('');
    setStatusFilter(undefined);
    fetchData(1, undefined, '', '', undefined);
  };

  const handleStatusChange = (value: number | undefined) => {
    setStatusFilter(value);
    fetchData(1, searchId, searchTitle, cateFilter, value);
  };

  const handlePageChange = (p: number) => {
    fetchData(p, searchId, searchTitle, cateFilter, statusFilter);
  };

  const handleOffline = (video: Video) => {
    Modal.confirm({
      title: '确认下架',
      content: `确定要下架视频「${video.title}」吗？`,
      okText: '确定',
      cancelText: '取消',
      onOk: async () => {
        await offlineVideo(video.id);
        message.success('下架成功');
        fetchData(page, searchId, searchTitle, cateFilter, statusFilter);
      },
    });
  };

  const handlePublish = (video: Video) => {
    Modal.confirm({
      title: '确认发布',
      content: `确定要发布视频「${video.title}」吗？`,
      okText: '确定',
      cancelText: '取消',
      onOk: async () => {
        await publishVideo(video.id);
        message.success('发布成功');
        fetchData(page, searchId, searchTitle, cateFilter, statusFilter);
      },
    });
  };

  const handleEdit = (video: Video) => {
    setEditingVideo(video);
    setEditModalOpen(true);
  };

  const handlePlay = (video: Video) => {
    setPlayingVideo(video);
    setVideoModalOpen(true);
  };

  const columns: ColumnsType<Video> = [
    {
      title: 'ID',
      dataIndex: 'id',
      width: 80,
    },
    {
      title: '标题',
      dataIndex: 'title',
      width: 200,
      ellipsis: true,
    },
    {
      title: '分类',
      dataIndex: 'cate',
      width: 90,
      ellipsis: true,
    },
    {
      title: '关键词',
      dataIndex: 'keyword',
      width: 140,
      ellipsis: true,
    },
    {
      title: '标签',
      dataIndex: 'tags',
      width: 140,
      ellipsis: true,
    },
    {
      title: '封面',
      dataIndex: 'coverUrl',
      width: 120,
      render: (url: string, record: Video) => (
        <div
          style={{ position: 'relative', width: 80, height: 60, cursor: 'pointer' }}
          onClick={() => handlePlay(record)}
        >
          <Image
            src={url}
            width={80}
            height={60}
            preview={false}
            loading="lazy"
            style={{ objectFit: 'cover', borderRadius: 4 }}
            fallback="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII="
          />
          <PlayCircleOutlined
            style={{
              position: 'absolute',
              top: '50%',
              left: '50%',
              transform: 'translate(-50%, -50%)',
              fontSize: 24,
              color: 'rgba(255,255,255,0.9)',
              filter: 'drop-shadow(0 1px 3px rgba(0,0,0,0.5))',
            }}
          />
        </div>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 80,
      render: (status: number) =>
        status === 1 ? (
          <Tag color="green">已发布</Tag>
        ) : (
          <Tag color="orange">未上架</Tag>
        ),
    },
    {
      title: '上传时间',
      dataIndex: 'createdAt',
      width: 180,
      render: (val: string) => dayjs(val).format('YYYY-MM-DD HH:mm:ss'),
    },
    {
      title: '最后编辑时间',
      dataIndex: 'updatedAt',
      width: 180,
      render: (val: string) => dayjs(val).format('YYYY-MM-DD HH:mm:ss'),
    },
    {
      title: '操作',
      width: 180,
      render: (_: unknown, record: Video) => (
        <Space>
          <Button type="link" size="small" onClick={() => handleEdit(record)}>
            编辑
          </Button>
          {record.status === 1 ? (
            <Button type="link" size="small" danger onClick={() => handleOffline(record)}>
              下架
            </Button>
          ) : (
            <Button type="link" size="small" onClick={() => handlePublish(record)}>
              发布
            </Button>
          )}
        </Space>
      ),
    },
  ];

  return (
    <div>
      <div style={{ marginBottom: 16, display: 'flex', justifyContent: 'space-between' }}>
        <Space>
          <Input
            placeholder="视频ID"
            value={searchId ?? ''}
            onChange={(e) => {
              const v = e.target.value;
              setSearchId(v ? Number(v) : undefined);
            }}
            onPressEnter={handleSearch}
            style={{ width: 120 }}
            allowClear
          />
          <Input
            placeholder="标题（模糊搜索）"
            value={searchTitle}
            onChange={(e) => setSearchTitle(e.target.value)}
            onPressEnter={handleSearch}
            style={{ width: 200 }}
            prefix={<SearchOutlined />}
            allowClear
          />
          <Input
            placeholder="分类ID（精确匹配）"
            value={cateFilter}
            onChange={(e) => setCateFilter(e.target.value)}
            onPressEnter={handleSearch}
            style={{ width: 160 }}
            allowClear
          />
          <Select
            placeholder="全部状态"
            value={statusFilter}
            onChange={handleStatusChange}
            allowClear
            style={{ width: 120 }}
            options={[
              { value: 1, label: '已发布' },
              { value: 0, label: '未上架' },
            ]}
          />
          <Button type="primary" onClick={handleSearch}>
            搜索
          </Button>
          <Button onClick={handleReset}>重置</Button>
        </Space>
        <Button type="primary" icon={<PlusOutlined />} onClick={() => navigate('/videos/upload')}>
          上传视频
        </Button>
      </div>

      <Table
        columns={columns}
        dataSource={data}
        rowKey="id"
        loading={loading}
        pagination={{
          current: page,
          total: total,
          pageSize: 10,
          showSizeChanger: false,
          onChange: handlePageChange,
          showTotal: (t) => `共 ${t} 条`,
        }}
      />

      <EditVideoModal
        open={editModalOpen}
        video={editingVideo}
        onClose={() => setEditModalOpen(false)}
        onSuccess={() => fetchData(page, searchId, searchTitle, cateFilter, statusFilter)}
      />

      <Modal
        title={playingVideo ? `播放 — ${playingVideo.title}` : '播放'}
        open={videoModalOpen}
        footer={null}
        width={720}
        onCancel={() => {
          setVideoModalOpen(false);
          setPlayingVideo(null);
        }}
        destroyOnClose
      >
        {playingVideo && (
          <video
            controls
            autoPlay
            preload="metadata"
            poster={playingVideo.coverUrl}
            style={{ width: '100%', maxHeight: 480, borderRadius: 4 }}
            src={playingVideo.videoUrl}
          >
            您的浏览器不支持视频播放
          </video>
        )}
      </Modal>
    </div>
  );
}
```

- [ ] **Step 2: 构建验证**

Run: `cd frontends/video-admin-web && npm run build`
Expected: 构建成功。

- [ ] **Step 3: Commit**

```bash
git add frontends/video-admin-web/src/pages/videos/VideoListPage.tsx
git commit -m "feat: 视频列表页增加分类过滤、新字段展示列，状态文案改为未上架"
```

---

### Task 7: 编辑弹窗（全量表单 + 新字段）

**Files:**
- Modify: `frontends/video-admin-web/src/pages/videos/EditVideoModal.tsx`（整体替换）

**Interfaces:**
- Consumes: Task 5 的 `updateVideo(id,title?,coverFile?,cate?,keyword?,tags?)` 与 `Video` 类型

- [ ] **Step 1: 替换 EditVideoModal.tsx**

`pages/videos/EditVideoModal.tsx` 整体替换为：

```tsx
import { useState, useEffect } from 'react';
import { Modal, Form, Input, Upload, message } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import { updateVideo } from '../../api/video';
import type { Video } from '../../types/video';

interface Props {
  open: boolean;
  video: Video | null;
  onClose: () => void;
  onSuccess: () => void;
}

export default function EditVideoModal({ open, video, onClose, onSuccess }: Props) {
  const [form] = Form.useForm();
  const [loading, setLoading] = useState(false);
  const [coverFile, setCoverFile] = useState<File | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string>('');

  useEffect(() => {
    if (open && video) {
      form.setFieldsValue({
        title: video.title,
        cate: video.cate,
        keyword: video.keyword,
        tags: video.tags,
      });
      setPreviewUrl(video.coverUrl);
      setCoverFile(null);
    }
  }, [open, video, form]);

  const handleSubmit = async () => {
    if (!video) return;

    // 表单全量提交：title/cate/keyword/tags 总是发送当前值（新字段允许清空）
    const title = (form.getFieldValue('title') ?? '').trim();
    if (!title) {
      message.warning('请输入标题');
      return;
    }

    setLoading(true);
    try {
      await updateVideo(
        video.id,
        title,
        coverFile || undefined,
        form.getFieldValue('cate'),
        form.getFieldValue('keyword'),
        form.getFieldValue('tags')
      );
      message.success('修改成功');
      onSuccess();
      onClose();
    } catch {
      // 错误在拦截器中处理
    } finally {
      setLoading(false);
    }
  };

  const handleCancel = () => {
    form.resetFields();
    setCoverFile(null);
    setPreviewUrl('');
    onClose();
  };

  const beforeUpload = (file: File) => {
    const isImage = file.type === 'image/jpeg' || file.type === 'image/png';
    if (!isImage) {
      message.error('只支持 JPG/PNG 格式');
      return false;
    }
    const isLt5M = file.size / 1024 / 1024 < 5;
    if (!isLt5M) {
      message.error('封面文件不能超过 5MB');
      return false;
    }
    setCoverFile(file);
    const reader = new FileReader();
    reader.onload = (e) => setPreviewUrl(e.target?.result as string);
    reader.readAsDataURL(file);
    return false; // 阻止自动上传
  };

  return (
    <Modal
      title={`编辑视频 #${video?.id ?? ''}`}
      open={open}
      onOk={handleSubmit}
      onCancel={handleCancel}
      confirmLoading={loading}
      okText="保存"
      cancelText="取消"
      destroyOnClose
    >
      <Form form={form} layout="vertical">
        <Form.Item
          name="title"
          label="标题"
          rules={[{ required: true, message: '请输入视频标题' }]}
        >
          <Input placeholder="输入标题" />
        </Form.Item>
        <Form.Item name="cate" label="分类ID">
          <Input placeholder="输入分类ID（离线映射，可选）" />
        </Form.Item>
        <Form.Item name="keyword" label="关键词">
          <Input placeholder="输入关键词，逗号分隔（可选）" />
        </Form.Item>
        <Form.Item name="tags" label="标签">
          <Input placeholder="输入标签，逗号分隔（可选）" />
        </Form.Item>
        <Form.Item label="封面">
          <div style={{ marginBottom: 8 }}>
            {previewUrl && (
              <img
                src={previewUrl}
                alt="封面预览"
                style={{ width: 160, height: 120, objectFit: 'cover', borderRadius: 4 }}
              />
            )}
          </div>
          <Upload
            beforeUpload={beforeUpload}
            showUploadList={false}
            accept="image/jpeg,image/png"
            maxCount={1}
          >
            <button type="button" style={{ border: 0, background: 'none', padding: 0, cursor: 'pointer' }}>
              <PlusOutlined /> 选择新封面
            </button>
          </Upload>
        </Form.Item>
      </Form>
    </Modal>
  );
}
```

- [ ] **Step 2: 构建验证**

Run: `cd frontends/video-admin-web && npm run build`
Expected: 构建成功。

- [ ] **Step 3: Commit**

```bash
git add frontends/video-admin-web/src/pages/videos/EditVideoModal.tsx
git commit -m "feat: 编辑弹窗支持分类/关键词/标签，改为表单全量提交"
```

---

### Task 8: 单条上传页（新字段 + 默认未上架提示）

**Files:**
- Modify: `frontends/video-admin-web/src/pages/upload/UploadPage.tsx`（整体替换）

**Interfaces:**
- Consumes: Task 5 的 `saveVideo(title,videoKey,coverKey,cate?,keyword?,tags?)`

- [ ] **Step 1: 替换 UploadPage.tsx**

`pages/upload/UploadPage.tsx` 整体替换为：

```tsx
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Form, Input, Upload, Button, message, Card } from 'antd';
import { UploadOutlined } from '@ant-design/icons';
import { prepareUpload, saveVideo, uploadToCos } from '../../api/video';

export default function UploadPage() {
  const navigate = useNavigate();
  const [form] = Form.useForm();
  const [loading, setLoading] = useState(false);
  const [videoFile, setVideoFile] = useState<File | null>(null);
  const [coverFile, setCoverFile] = useState<File | null>(null);

  const beforeVideoUpload = (file: File): boolean => {
    const isMP4 = file.type === 'video/mp4';
    if (!isMP4) {
      message.error('只支持 MP4 格式');
      return false;
    }
    const isLt100M = file.size / 1024 / 1024 < 100;
    if (!isLt100M) {
      message.error('视频文件不能超过 100MB');
      return false;
    }
    setVideoFile(file);
    return false;
  };

  const beforeCoverUpload = (file: File): boolean => {
    const isImage = file.type === 'image/jpeg' || file.type === 'image/png';
    if (!isImage) {
      message.error('只支持 JPG/PNG 格式');
      return false;
    }
    const isLt5M = file.size / 1024 / 1024 < 5;
    if (!isLt5M) {
      message.error('封面文件不能超过 5MB');
      return false;
    }
    setCoverFile(file);
    return false;
  };

  const handleSubmit = async () => {
    const title: string = form.getFieldValue('title');
    if (!title?.trim()) {
      message.warning('请输入标题');
      return;
    }
    if (!videoFile) {
      message.warning('请选择视频文件');
      return;
    }
    if (!coverFile) {
      message.warning('请选择封面文件');
      return;
    }

    // cate/keyword/tags 可选，不填时入库空串
    const cate: string = form.getFieldValue('cate') ?? '';
    const keyword: string = form.getFieldValue('keyword') ?? '';
    const tags: string = form.getFieldValue('tags') ?? '';

    setLoading(true);
    try {
      // 1. 获取预签名上传 URL
      const { videoKey, coverKey, videoUploadUrl, coverUploadUrl } =
        await prepareUpload(
          title.trim(),
          getExtension(videoFile.name),
          getExtension(coverFile.name)
        );

      // 2. 直传视频和封面到 COS（并行）
      await Promise.all([
        uploadToCos(videoUploadUrl, videoFile),
        uploadToCos(coverUploadUrl, coverFile),
      ]);

      // 3. 通知服务端保存记录（status 默认 0 未上架）
      await saveVideo(title.trim(), videoKey, coverKey, cate.trim(), keyword.trim(), tags.trim());

      message.success('上传成功，默认未上架，请在列表中审核后发布');
      navigate('/videos');
    } catch (err: any) {
      // Axios 错误由拦截器统一提示，这里只处理 fetch 直传 COS 的错误
      if (!err?.response && err?.message) {
        message.error('COS 上传失败: ' + err.message);
      }
    } finally {
      setLoading(false);
    }
  };

  return (
    <Card title="上传视频（直传 COS）" style={{ maxWidth: 600 }}>
      <Form form={form} layout="vertical" onFinish={handleSubmit}>
        <Form.Item
          name="title"
          label="标题"
          rules={[{ required: true, message: '请输入视频标题' }]}
        >
          <Input placeholder="输入视频标题" />
        </Form.Item>

        <Form.Item name="cate" label="分类ID（可选）">
          <Input placeholder="输入分类ID（离线映射）" />
        </Form.Item>

        <Form.Item name="keyword" label="关键词（可选）">
          <Input placeholder="输入关键词，逗号分隔" />
        </Form.Item>

        <Form.Item name="tags" label="标签（可选）">
          <Input placeholder="输入标签，逗号分隔" />
        </Form.Item>

        <Form.Item
          label="视频文件"
          required
          rules={[{ required: true, message: '请选择视频文件' }]}
        >
          <Upload
            beforeUpload={beforeVideoUpload}
            showUploadList={true}
            accept="video/mp4"
            maxCount={1}
            onRemove={() => setVideoFile(null)}
          >
            <Button icon={<UploadOutlined />}>选择视频文件 (MP4, ≤100MB)</Button>
          </Upload>
        </Form.Item>

        <Form.Item
          label="封面文件"
          required
          rules={[{ required: true, message: '请选择封面文件' }]}
        >
          <Upload
            beforeUpload={beforeCoverUpload}
            showUploadList={true}
            accept="image/jpeg,image/png"
            maxCount={1}
            onRemove={() => setCoverFile(null)}
          >
            <Button icon={<UploadOutlined />}>选择封面文件 (JPG/PNG, ≤5MB)</Button>
          </Upload>
        </Form.Item>

        <Form.Item>
          <Button type="primary" htmlType="submit" loading={loading} block size="large">
            上传（直传 COS，不消耗 CVM 带宽）
          </Button>
        </Form.Item>
      </Form>
    </Card>
  );
}

/** 获取文件扩展名，如 ".mp4" */
function getExtension(filename: string): string {
  const dot = filename.lastIndexOf('.');
  return dot >= 0 ? filename.substring(dot) : '';
}
```

- [ ] **Step 2: 构建验证**

Run: `cd frontends/video-admin-web && npm run build`
Expected: 构建成功。

- [ ] **Step 3: Commit**

```bash
git add frontends/video-admin-web/src/pages/upload/UploadPage.tsx
git commit -m "feat: 单条上传支持分类/关键词/标签，上传后默认未上架"
```

---

### Task 9: 批量上传（CSV 6 列 + 新字段透传 + 文案）

**Files:**
- Modify: `frontends/video-admin-web/src/pages/upload/batchUtils.ts`（整体替换）
- Modify: `frontends/video-admin-web/src/pages/upload/BatchUploadPage.tsx`（6 处精确编辑）

**Interfaces:**
- Consumes: Task 5 的 `saveVideo` 签名；Task 2 的服务端 6 列解析契约

- [ ] **Step 1: 替换 batchUtils.ts**

`pages/upload/batchUtils.ts` 整体替换为：

```ts
/** 批量上传纯函数工具 — 独立模块便于单元测试 */

export interface ParsedRow {
  key: number;
  title: string;
  cate: string;
  keyword: string;
  tags: string;
  coverPath: string;
  videoPath: string;
}

/**
 * 解析 CSV 文本（处理双引号包裹的逗号）
 * 每行 6 列：标题,分类,关键词,标签,封面路径,视频路径
 * key 为 CSV 文件中的原始行号（跳过空行但保留行号，方便对照文件定位）
 */
export function parseCSV(text: string): ParsedRow[] {
  return text
    .split('\n')
    .map((line, index) => ({ line: line.trim(), num: index + 1 }))
    .filter((x) => x.line.length > 0)
    .map(({ line, num }) => {
      const parts: string[] = [];
      let current = '';
      let inQuotes = false;
      for (const ch of line) {
        if (ch === '"') {
          inQuotes = !inQuotes;
          continue;
        }
        if (ch === ',' && !inQuotes) {
          parts.push(current.trim());
          current = '';
          continue;
        }
        current += ch;
      }
      parts.push(current.trim());

      return {
        key: num,
        title: parts[0] || '',
        cate: parts[1] || '',
        keyword: parts[2] || '',
        tags: parts[3] || '',
        coverPath: parts[4] || '',
        videoPath: parts[5] || '',
      };
    });
}

/** 取文件扩展名（含点），无扩展名返回空串 */
export function extOf(name: string): string {
  const i = name.lastIndexOf('.');
  return i >= 0 ? name.slice(i) : '';
}

/** 归一化相对路径：反斜杠转正斜杠，去掉 ./ 前缀 */
export function normalizePath(p: string): string {
  return p.replace(/\\/g, '/').replace(/^\.\//, '');
}

/** 判断是否为 HTTP(S) 地址 */
export function isHttpUrl(p: string): boolean {
  return p.startsWith('http://') || p.startsWith('https://');
}

/**
 * 从文件夹文件 Map（key 为 webkitRelativePath 归一化结果）中查找文件
 * 找不到返回 undefined
 *
 * 降级匹配策略（兼容不同浏览器的 webkitRelativePath 差异）：
 * ① 精确匹配        conver/001.jpg == conver/001.jpg
 * ② 去掉首层再匹配  20260813/conver/001.jpg → conver/001.jpg
 *    （macOS Chrome 会把所选文件夹名作为第一层带上）
 */
export function findFile(
  fileMap: Map<string, File>,
  path: string
): File | undefined {
  const target = normalizePath(path);

  // ① 精确匹配
  const exact = fileMap.get(target);
  if (exact) return exact;

  // ② 去掉首层后匹配（唯一才返回，多个同名则视为不匹配，避免静默选错文件）
  let strippedMatch: File | undefined;
  let matchCount = 0;
  for (const [key, file] of fileMap) {
    const slash = key.indexOf('/');
    if (slash > 0 && key.slice(slash + 1) === target) {
      strippedMatch = file;
      matchCount++;
    }
  }
  return matchCount === 1 ? strippedMatch : undefined;
}

/**
 * 从 FileList 构建 webkitRelativePath → File 的 Map
 */
export function buildFileMap(files: FileList): Map<string, File> {
  const map = new Map<string, File>();
  for (const f of Array.from(files)) {
    const rel = (f as File & { webkitRelativePath?: string }).webkitRelativePath;
    if (rel) map.set(normalizePath(rel), f);
  }
  return map;
}
```

- [ ] **Step 2: 编辑 BatchUploadPage.tsx ①—previewColumns（模式 B 预览表）加 3 列**

在 `pages/upload/BatchUploadPage.tsx` 中找到 previewColumns 定义，把「标题」列对象：

```tsx
  {
    title: '标题',
    dataIndex: 'title',
    ellipsis: true,
    render: (val: string) =>
      val ? val : <Text type="danger" italic>(空)</Text>,
  },
```

替换为「标题 + 分类 + 关键词 + 标签」四个列对象：

```tsx
  {
    title: '标题',
    dataIndex: 'title',
    ellipsis: true,
    render: (val: string) =>
      val ? val : <Text type="danger" italic>(空)</Text>,
  },
  { title: '分类', dataIndex: 'cate', ellipsis: true },
  { title: '关键词', dataIndex: 'keyword', ellipsis: true },
  { title: '标签', dataIndex: 'tags', ellipsis: true },
```

- [ ] **Step 3: 编辑 BatchUploadPage.tsx ②—localColumns（模式 A 执行表）加 3 列**

找到 localColumns 中的「标题」列对象：

```tsx
    { title: '标题', dataIndex: 'title', ellipsis: true },
```

替换为：

```tsx
    { title: '标题', dataIndex: 'title', ellipsis: true },
    { title: '分类', dataIndex: 'cate', ellipsis: true },
    { title: '关键词', dataIndex: 'keyword', ellipsis: true },
    { title: '标签', dataIndex: 'tags', ellipsis: true },
```

- [ ] **Step 4: 编辑 BatchUploadPage.tsx ③—saveVideo 调用透传新字段**

在 `handleLocalSubmit` 中找到：

```tsx
        await saveVideo(row.title, data.videoKey, data.coverKey);
```

替换为：

```tsx
        await saveVideo(row.title, data.videoKey, data.coverKey, row.cate, row.keyword, row.tags);
```

- [ ] **Step 5: 编辑 BatchUploadPage.tsx ④—模式 A Alert 文案（CSV 6 列）**

找到：

```tsx
                    message="CSV 使用相对路径（相对所选文件夹），前端直传 COS，不经过服务器"
                    description="CSV 格式：标题,封面相对路径,视频相对路径。例：养生视频,covers/001.jpg,videos/001.mp4。仅 Chrome/Edge 支持文件夹选择。"
```

替换为：

```tsx
                    message="CSV 使用相对路径（相对所选文件夹），前端直传 COS，不经过服务器"
                    description="CSV 格式：标题,分类,关键词,标签,封面相对路径,视频相对路径。例：养生视频,food,养生,食疗,covers/001.jpg,videos/001.mp4。仅 Chrome/Edge 支持文件夹选择。"
```

- [ ] **Step 6: 编辑 BatchUploadPage.tsx ⑤—模式 B Alert 文案（CSV 6 列）**

找到：

```tsx
                    message="CSV 使用 HTTP(S) 地址，服务器下载后上传 COS"
                    description="CSV 格式：标题,封面URL,视频URL。例：养生视频,https://xx.com/covers/001.jpg,https://xx.com/videos/001.mp4"
```

替换为：

```tsx
                    message="CSV 使用 HTTP(S) 地址，服务器下载后上传 COS"
                    description="CSV 格式：标题,分类,关键词,标签,封面URL,视频URL。例：养生视频,food,养生,食疗,https://xx.com/covers/001.jpg,https://xx.com/videos/001.mp4"
```

- [ ] **Step 7: 编辑 BatchUploadPage.tsx ⑥—模式 A 完成提示补充未上架说明**

找到：

```tsx
    message.info(`完成：成功 ${success} 条，失败 ${failed} 条`);
```

替换为：

```tsx
    message.info(`完成：成功 ${success} 条，失败 ${failed} 条（新上传视频均为未上架状态）`);
```

- [ ] **Step 8: 构建验证**

Run: `cd frontends/video-admin-web && npm run build`
Expected: 构建成功。

- [ ] **Step 9: Commit**

```bash
git add frontends/video-admin-web/src/pages/upload/batchUtils.ts frontends/video-admin-web/src/pages/upload/BatchUploadPage.tsx
git commit -m "feat: 批量上传 CSV 扩为 6 列（分类/关键词/标签）并默认未上架"
```

---

### Task 10: design.md 与 CLAUDE.md 文档同步

**Files:**
- Modify: `docs/design.md`（下述 29 处精确替换）
- Modify: `CLAUDE.md`（下述 5 处精确替换）

**Interfaces:**
- 无代码依赖；与 Task 1-9 的实现保持描述一致

- [ ] **Step 1: design.md 架构图 job-service 描述（L81）**

```diff
-                       ──► 更新 t_video 计数
+                       ──► 更新 t_video_stat 计数
```

- [ ] **Step 2: design.md 服务职责表（L92、L95）**

```diff
-| **视频管理服务** | 8082 | 上传、下架、发布、修改、分页列表搜索、JWT 登录认证 | `t_video` |
+| **视频管理服务** | 8082 | 上传、下架、发布、修改、分页列表搜索、JWT 登录认证 | `t_video_info` |
```

```diff
-| **定时任务服务** | 8085 | 定时聚合 t_video_action_log → 更新计数 → 写 Redis 热门 ZSet | — |
+| **定时任务服务** | 8085 | 定时聚合 t_video_action_log → upsert t_video_stat 计数 → 写 Redis 热门 ZSet | `t_video_stat` |
```

- [ ] **Step 3: design.md 批量上传 CSV 示例（L296、L307）**

```diff
-CSV: 标题,covers/001.jpg,videos/001.mp4
+CSV: 标题,分类,关键词,标签,covers/001.jpg,videos/001.mp4
```

```diff
-CSV: 标题,https://xx.com/covers/001.jpg,https://xx.com/videos/001.mp4
+CSV: 标题,分类,关键词,标签,https://xx.com/covers/001.jpg,https://xx.com/videos/001.mp4
```

- [ ] **Step 4: design.md 视频表节整体替换（L324-339）**

把 `### 视频表 \`t_video\` — 视频管理服务管理` 标题及原字段表整节替换为：

```markdown
### 视频信息表 `t_video_info` — 视频管理服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| title | VARCHAR(128) | 标题 |
| cover_path | VARCHAR(512) | 封面图 COS Key |
| video_path | VARCHAR(512) | 视频文件 COS Key |
| cate | VARCHAR(32) | 分类ID（离线映射，只存ID不做校验） |
| keyword | VARCHAR(256) | 关键词，逗号分隔 |
| tags | VARCHAR(256) | 标签，逗号分隔 |
| status | TINYINT DEFAULT 0 | 1-已发布 0-未上架（上传默认 0，人工审核后手动发布） |
| duration | INT DEFAULT 0 | 时长（秒） |
| created_at | DATETIME | 创建时间 |
| updated_at | DATETIME | 最后更新时间 |

索引：`idx_status (status)`、`idx_cate (cate)`

### 视频计数表 `t_video_stat` — job-service 管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 视频ID（对应 t_video_info.id，非自增） |
| like_count | INT DEFAULT 0 | 点赞数（job-service 定时聚合） |
| share_count | INT DEFAULT 0 | 分享数（job-service 定时聚合） |
| fav_count | INT DEFAULT 0 | 收藏数（job-service 定时聚合） |
| play_count | INT DEFAULT 0 | 播放数（job-service 定时聚合） |
| updated_at | DATETIME | 最后聚合时间 |

> 旧 `t_video` 表已废弃（迁移至 t_video_info + t_video_stat，待手动删除），数据不迁移。
```

- [ ] **Step 5: design.md save 接口请求体与逻辑（L485、L488）**

```diff
-请求: { "title": "...", "videoKey": "videos/uuid.mp4", "coverKey": "covers/uuid.jpg" }
+请求: { "title": "...", "cate": "food", "keyword": "养生,食疗", "tags": "美食,健康", "videoKey": "videos/uuid.mp4", "coverKey": "covers/uuid.jpg" }
```

```diff
-逻辑：前端直传 COS 成功后调用，写入 `t_video`，status 默认 1（已发布）。
+逻辑：前端直传 COS 成功后调用，写入 `t_video_info`，status 默认 0（未上架，人工审核后手动发布）。cate/keyword/tags 可选，不传入库空串。
```

- [ ] **Step 6: design.md list 接口参数（L494-503）**

```diff
   id     - 视频 ID 精确匹配（可选）
   title  - 标题模糊搜索（可选）
-  status - 状态过滤：不传=全部, 0=已下架, 1=已发布（可选）
+  cate   - 分类ID精确匹配（可选）
+  status - 状态过滤：不传=全部, 0=未上架, 1=已发布（可选）
```

- [ ] **Step 7: design.md list 响应示例（L510-527 records 对象）**

```diff
-        "id": 1, "title": "视频标题",
-        "coverPath": "covers/uuid.jpg",
-        "coverUrl": "https://cdn.example.com/covers/uuid.jpg",
-        "filePath": "videos/uuid.mp4",
-        "videoUrl": "https://cdn.example.com/videos/uuid.mp4",
-        "duration": 30,
-        "likeCount": 100, "shareCount": 50,
-        "favCount": 30, "playCount": 1000,
+        "id": 1, "title": "视频标题",
+        "coverPath": "covers/uuid.jpg",
+        "coverUrl": "https://cdn.example.com/covers/uuid.jpg",
+        "videoPath": "videos/uuid.mp4",
+        "videoUrl": "https://cdn.example.com/videos/uuid.mp4",
+        "cate": "food", "keyword": "养生,食疗", "tags": "美食,健康",
+        "duration": 30,
```

- [ ] **Step 8: design.md update 接口块整体替换（L532-544）**

把 `#### 5. 修改视频信息` 整块替换为：

```markdown
#### 5. 修改视频信息
```
PUT /api/admin/video/{id}
Content-Type: multipart/form-data

请求（表单全量覆盖）:
  title     - 新标题（必填非空）
  cate      - 分类ID（允许清空）
  keyword   - 关键词，逗号分隔（允许清空）
  tags      - 标签，逗号分隔（允许清空）
  coverFile - 新封面文件（可选，不传不换封面）

响应: { "code": 200, "data": { "id": 1, "title": "新标题" } }
```
```

- [ ] **Step 9: design.md publish/offline 逻辑（L550、L556）**

```diff
-逻辑：`UPDATE t_video SET status = 1 WHERE id = ?`，同时更新 `updated_at`。
+逻辑：`UPDATE t_video_info SET status = 1 WHERE id = ?`，同时更新 `updated_at`。（人工审核通过后手动发布）
```

```diff
-逻辑：`UPDATE t_video SET status = 0 WHERE id = ?`，同时更新 `updated_at`。
+逻辑：`UPDATE t_video_info SET status = 0 WHERE id = ?`，同时更新 `updated_at`。
```

- [ ] **Step 10: design.md 推荐步骤②（L620）**

```diff
-  e. SELECT * FROM t_video WHERE status=1 AND id IN (切片ID)
+  e. SELECT v.*, COALESCE(s.like_count,0) AS like_count, COALESCE(s.share_count,0) AS share_count,
+       COALESCE(s.fav_count,0) AS fav_count, COALESCE(s.play_count,0) AS play_count
+     FROM t_video_info v LEFT JOIN t_video_stat s ON v.id = s.id
+     WHERE v.status=1 AND v.id IN (切片ID)
```

- [ ] **Step 11: design.md 定时聚合逻辑（L703-708）**

```diff
   1. SELECT video_id, action, COUNT(*) FROM t_video_action_log GROUP BY video_id, action
   2. 按 video_id 汇总 like/share/fav/play 次数
-  3. UPDATE t_video SET like_count=?, share_count=?, fav_count=?, play_count=? WHERE id=?
-  4. SELECT id, play_count FROM t_video WHERE status=1 ORDER BY play_count DESC LIMIT 100
+  3. INSERT INTO t_video_stat (id, like_count, share_count, fav_count, play_count)
+     VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE like_count=VALUES(like_count), ...（新视频无统计行，纯 UPDATE 会漏写）
+  4. SELECT v.id, COALESCE(s.play_count,0) AS play_count FROM t_video_info v
+     LEFT JOIN t_video_stat s ON v.id = s.id WHERE v.status=1 ORDER BY play_count DESC LIMIT 100
   5. Redis ZADD video:popular (先 DEL 再批量 ZADD)
```

- [ ] **Step 12: design.md job-service 依赖表（L715）**

```diff
-| JdbcTemplate | 读 t_video_action_log + 写 t_video 计数 |
+| JdbcTemplate | 读 t_video_action_log + upsert t_video_stat 计数 |
```

- [ ] **Step 13: design.md 上传流程图（L794）**

```diff
-   │   {title, videoKey, coverKey}    │  写入 t_video                 │
+   │   {title,cate,keyword,tags,      │  写入 t_video_info            │
+   │    videoKey, coverKey}           │  (status=0 未上架)            │
```

- [ ] **Step 14: design.md 视频管理服务接口清单（L813-832）**

```diff
   POST   /api/admin/video/save             # 直传完成后保存记录
-    → 接收 {title, videoKey, coverKey}
-    → videoMapper.insert(Video) [status=1]
+    → 接收 {title, cate, keyword, tags, videoKey, coverKey}
+    → videoMapper.insert(Video) [status=0 未上架]
     → return { id }
 
   GET    /api/admin/video/list             # 分页列表 + 搜索
-    → videoMapper.selectPageWithSearch()
-    → 拼接 CDN URL: cdnDomain + "/" + coverPath
+    → videoMapper.selectPageWithSearch()（id/title/cate/status 过滤）
+    → 拼接 CDN URL: cdnDomain + "/" + coverPath / videoPath
 
-  PUT    /api/admin/video/{id}             # 修改标题/封面
+  PUT    /api/admin/video/{id}             # 修改标题/分类/关键词/标签/封面（表单全量覆盖）
@@
   POST   /api/admin/video/batch-upload     # 批量上传（CSV，网络地址模式）
-    → 接收 CSV 文件（标题,封面URL,视频URL）
+    → 接收 CSV 文件（标题,分类,关键词,标签,封面URL,视频URL），入库 status=0
```

- [ ] **Step 15: design.md VideoMapper 示例查询（L838-858）**

```diff
-    "SELECT * FROM t_video <where>" +
+    "SELECT * FROM t_video_info <where>" +
@@
-    "  <if test='status != null'> AND status = #{status} </if>" +
+    "  <if test='cate != null and cate != \"\"'> AND cate = #{cate} </if>" +
+    "  <if test='status != null'> AND status = #{status} </if>" +
@@
     @Param("id") Long id,
     @Param("title") String title,
+    @Param("cate") String cate,
     @Param("status") Integer status,
@@
     @Param("id") Long id,
     @Param("title") String title,
+    @Param("cate") String cate,
     @Param("status") Integer status);
```

（注释行 `// 分页搜索 — ID 精确匹配 + 标题模糊搜索 + 状态过滤` 同步改为 `// 分页搜索 — ID 精确匹配 + 标题模糊搜索 + 分类精确匹配 + 状态过滤`）

- [ ] **Step 16: design.md 列表页 mock 图（L997-1004）**

把表格 mock 块整体替换为：

```
│ ┌─────────────────────────────────────────────────────────────────────────┐ │
│ │ ID │ 标题 │ 分类 │ 关键词 │ 标签 │ 封面(▶) │ 状态   │ 上传时间         │ 编辑时间         │ 操作            │
│ ├─────────────────────────────────────────────────────────────────────────┤ │
│ │ 1  │ xxx  │ food │ 养生   │ 食疗 │ [▶封面] │ 已发布 │ 2026-07-24 14:30 │ 2026-07-24 15:10 │ [编辑] [下架]   │
│ │ 2  │ yyy  │      │        │      │ [▶封面] │ 未上架 │ 2026-07-23 09:12 │ 2026-07-23 09:12 │ [编辑] [发布]   │
│ └─────────────────────────────────────────────────────────────────────────┘ │
```

- [ ] **Step 17: design.md 列表页列定义（L1007-1017）**

```diff
-**列定义（8 列）：**
+**列定义（11 列）：**
@@
 | 标题 | `title` | 200px | 文本省略 |
+| 分类 | `cate` | 90px | 分类ID 原文展示，文本省略 |
+| 关键词 | `keyword` | 140px | 文本省略 |
+| 标签 | `tags` | 140px | 文本省略 |
 | 封面 | `coverUrl` | 120px | 缩略图 80x60，叠加 ▶ 图标，点击弹出 Modal 播放视频 |
-| 状态 | `status` | 80px | `<Tag>` 已发布/已下架 |
+| 状态 | `status` | 80px | `<Tag>` 已发布/未上架 |
```

- [ ] **Step 18: design.md 搜索栏描述（L1019-1025）**

```diff
-**搜索栏（3 个过滤条件，均发送到后端）：**
+**搜索栏（4 个过滤条件，均发送到后端）：**
@@
 | Input（标题） | `title` | 文本，后端 LIKE 模糊匹配 |
-| Select（状态） | `status` | 全部/已发布(1)/已下架(0) |
+| Input（分类） | `cate` | 分类ID 文本，后端精确匹配（无字典表，不做下拉） |
+| Select（状态） | `status` | 全部/已发布(1)/未上架(0) |
```

- [ ] **Step 19: design.md 编辑弹窗描述（L1031）**

```diff
-- 点击 `[编辑]` → EditVideoModal 弹窗（修改标题/封面）
+- 点击 `[编辑]` → EditVideoModal 弹窗（修改标题/分类/关键词/标签/封面，表单全量提交）
```

- [ ] **Step 20: design.md 核心数据流 步骤2（L1186）**

```diff
-     → SELECT t_video WHERE id IN (...) AND status=1 补全
+     → SELECT t_video_info v LEFT JOIN t_video_stat s ON v.id=s.id
+       WHERE v.id IN (...) AND v.status=1 补全（计数 COALESCE 兜底 0）
```

- [ ] **Step 21: design.md 核心数据流 步骤5 视频管理（L1202-1208）**

```diff
-   管理后台 → :8082 GET /api/admin/video/list (id/title/status)
+   管理后台 → :8082 GET /api/admin/video/list (id/title/cate/status)
      → 渲染列表 + 分页（封面/视频 URL 指向 CDN）
    管理后台 → :8082 POST /api/admin/video/prepare-upload → 获取预签名 URL
    管理后台 → 直传 PUT 视频/封面到 COS（不经过 CVM）
-   管理后台 → :8082 POST /api/admin/video/save → 保存数据库记录
+   管理后台 → :8082 POST /api/admin/video/save → 保存数据库记录（status=0 未上架）
    管理后台 → :8082 PUT /api/admin/video/{id} → 编辑
    管理后台 → :8082 POST /api/admin/video/{id}/publish|offline → 发布/下架
```

- [ ] **Step 22: design.md 核心数据流 步骤6（L1213）**

```diff
-     → UPDATE t_video 各计数
+     → upsert t_video_stat 各计数
```

- [ ] **Step 23: design.md 边界与约束（L1511）**

```diff
-| 共享数据库 | 5 个服务连同一 MySQL，各管各表，推荐服务只读 t_video |
+| 共享数据库 | 5 个服务连同一 MySQL，各管各表，推荐服务只读 t_video_info + t_video_stat |
```

- [ ] **Step 24: CLAUDE.md 共享表描述（L105）**

```diff
-- 共享表：`t_user`（user-service）、`t_video`（admin-service 写入 / recommend 只读 / job-service 更新计数）、`t_login_log` / `t_refresh_log` / `t_video_action_log`（log-service）。
+- 共享表：`t_user`（user-service）、`t_video_info`（admin-service 写入 / recommend 只读）+ `t_video_stat`（job-service 写入 / recommend 只读）、`t_login_log` / `t_refresh_log` / `t_video_action_log`（log-service）。旧 `t_video` 已废弃（待手动删除）。
```

- [ ] **Step 25: CLAUDE.md job-service 描述（L106）**

```diff
-- job-service 默认每 5 分钟（`job.aggregate.interval-ms` 可配置）对 `t_video_action_log` **全量重算**计数 → 回写 `t_video` → 重建 `video:popular`。
+- job-service 默认每 5 分钟（`job.aggregate.interval-ms` 可配置）对 `t_video_action_log` **全量重算**计数 → upsert `t_video_stat` → JOIN `t_video_info` 重建 `video:popular`。
```

- [ ] **Step 26: CLAUDE.md B 端数据流（L111）**

```diff
-- **B 端**：JWT 登录 → `prepare-upload` 拿 COS 预签名 PUT URL（10 分钟有效）→ 浏览器直传 COS → `save` 写 `t_video`。
+- **B 端**：JWT 登录 → `prepare-upload` 拿 COS 预签名 PUT URL（10 分钟有效）→ 浏览器直传 COS → `save` 写 `t_video_info`（status=0 未上架，人工审核后发布）。
```

- [ ] **Step 27: CLAUDE.md 业务规则 status（L136）**

```diff
-- `t_video.status`：1 上架 / 0 下架（软删除）；动作枚举 `exposure/play/like/share/fav/click`（另有 `login`/`refresh` 用于日志表）。
+- `t_video_info.status`：1 已发布 / 0 未上架（上传默认 0，人工审核后手动发布；下架即置 0）；动作枚举 `exposure/play/like/share/fav/click`（另有 `login`/`refresh` 用于日志表）。
```

- [ ] **Step 28: CLAUDE.md 批量上传规则（L137）**

```diff
-- 管理后台：JWT 24h 过期、单管理员账号（来自 `.env`）；批量上传 CSV 为 UTF-8/逗号分隔/无表头，COS 上传成功后才写库、失败清理已传对象（防孤儿文件）；视频 ≤100MB、封面 ≤5MB（Nginx `client_max_body_size 100m`）。
+- 管理后台：JWT 24h 过期、单管理员账号（来自 `.env`）；批量上传 CSV 为 UTF-8/逗号分隔/无表头/6 列（标题,分类,关键词,标签,封面,视频），COS 上传成功后才写库、失败清理已传对象（防孤儿文件）；cate 为分类 ID（离线映射，后端不做校验）；视频 ≤100MB、封面 ≤5MB（Nginx `client_max_body_size 100m`）。
```

- [ ] **Step 29: 全文档残留检查**

Run: `grep -rn "t_video\b" docs/design.md CLAUDE.md | grep -v "t_video_info\|t_video_stat\|t_video_action_log" || echo "无残留"`
Expected: 只允许输出「无残留」或仅剩指向旧表废弃说明的引用（Step 4 的注记行）。

- [ ] **Step 30: Commit**

```bash
git add docs/design.md CLAUDE.md
git commit -m "docs: design.md/CLAUDE.md 同步 t_video_info + t_video_stat 重构与 status 语义"
```

---

### Task 11: 整体联调验证（手动）

**Files:** 无代码改动，纯验证。

**Interfaces:**
- Consumes: Task 1-10 全部产物

- [ ] **Step 1: 确认本地依赖就绪**

Run: `docker ps -qf name=mysql`（MySQL 8 容器在跑）、`redis-cli ping`（返回 PONG）。
Expected: 两者就绪；schema 已含新表（Task 1 已导入）。

- [ ] **Step 2: 直跑 video-admin-service（dev profile）**

Run:

```bash
cd backend/video-admin-service
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```

Expected: 启动成功，监听 8082。管理账号密码以 `src/main/resources/application-dev.yml` 中 admin 配置为准（记作 $ADMIN_USER/$ADMIN_PASS）。

- [ ] **Step 3: 登录并保存一条视频**

Run:

```bash
TOKEN=$(curl -s -X POST localhost:8082/api/admin/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"'$ADMIN_USER'","password":"'$ADMIN_PASS'"}' | grep -o '"token":"[^"]*"' | cut -d'"' -f4)
curl -s -X POST localhost:8082/api/admin/video/save \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"title":"联调视频","cate":"food","keyword":"测试,联调","tags":"a,b","videoKey":"videos/test.mp4","coverKey":"covers/test.jpg"}'
```

Expected: `{"code":200,"data":{"id":1}}`。查库：

```bash
docker exec -i $(docker ps -qf name=mysql) mysql -uroot -proot mini_spread \
  -e "SELECT id,title,cate,keyword,tags,status,video_path FROM t_video_info;"
```

Expected: `status=0`、`video_path='videos/test.mp4'`、cate/keyword/tags 已写入。

- [ ] **Step 4: 列表接口验证 cate 过滤与新字段**

Run:

```bash
curl -s "localhost:8082/api/admin/video/list?page=1&size=10&cate=food" -H "Authorization: Bearer $TOKEN"
curl -s "localhost:8082/api/admin/video/list?page=1&size=10&cate=other" -H "Authorization: Bearer $TOKEN"
```

Expected: `cate=food` 返回 1 条且 records 含 `cate/keyword/tags/videoPath`（无 likeCount 等计数字段）；`cate=other` 返回 0 条。

- [ ] **Step 5: 编辑接口全量覆盖验证**

Run:

```bash
curl -s -X PUT "localhost:8082/api/admin/video/1" -H "Authorization: Bearer $TOKEN" \
  -F "title=联调视频v2" -F "cate=travel" -F "keyword=k1,k2" -F "tags=t1"
```

Expected: `{"code":200,...}`；查库确认 cate=travel、keyword=k1,k2、tags=t1、title 已更新。

- [ ] **Step 6: 发布接口验证**

Run:

```bash
curl -s -X POST "localhost:8082/api/admin/video/1/publish" -H "Authorization: Bearer $TOKEN"
```

Expected: 查库 `status=1`。

- [ ] **Step 7: 直跑 video-recommend-service 并验证推荐返回**

Run:

```bash
cd ../video-recommend-service
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```

然后：

```bash
curl -s "localhost:8083/api/video/recommend?page=1&size=4&visitorId=testvisitor"
```

Expected: `list` 含 id=1 的视频，且 `likeCount/shareCount/favCount/playCount` 均为 0（无统计行，COALESCE 兜底）。

- [ ] **Step 8: 直跑 job-service 并验证计数聚合**

先造日志数据：

```bash
docker exec -i $(docker ps -qf name=mysql) mysql -uroot -proot mini_spread -e "
INSERT INTO t_video_action_log (user_id, video_id, action, visitor_id, ip) VALUES
(1, 1, 'play', 'testvisitor', '127.0.0.1'),
(1, 1, 'play', 'testvisitor', '127.0.0.1'),
(1, 1, 'like', 'testvisitor', '127.0.0.1');"
```

Run: `cd ../job-service && SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run`
Expected: 首次启动即执行一次聚合（日志显示「定时聚合完成」）。验证：

```bash
docker exec -i $(docker ps -qf name=mysql) mysql -uroot -proot mini_spread \
  -e "SELECT * FROM t_video_stat WHERE id=1;"
redis-cli ZREVRANGE video:popular 0 -1 WITHSCORES
```

Expected: `t_video_stat` 中 id=1 的 play_count=2、like_count=1；`video:popular` 含 member "1"。

- [ ] **Step 9: 管理后台浏览器验证**

Run: `cd frontends/video-admin-web && npm run dev`（admin-service 直跑时需在 shell 导出 `COS_SECRET_ID/COS_SECRET_KEY/COS_BUCKET/COS_CDN_DOMAIN` 后重启 admin-service，否则 prepare-upload 失败）

浏览器验证清单：
- 上传页：填写标题/分类/关键词/标签 + 选文件 → 上传成功 → 提示「默认未上架」→ 跳转列表
- 列表页：新上传视频状态为「未上架」橙色标签；分类/关键词/标签列有值；分类输入框过滤生效；点「发布」后变「已发布」
- 编辑弹窗：四个文本字段回显当前值，修改后保存，列表刷新可见
- 批量上传（模式 A）：用 6 列 CSV + 文件夹验证逐行上传，行表含分类/关键词/标签列；完成后提示含「未上架」说明

Expected: 全部通过。有任一步失败则回到对应 Task 修复（先分析根因，与用户确认后再改）。

---

## Self-Review 记录

- **Spec 覆盖**：spec 的数据库（Task 1）、admin-service（Task 2）、recommend-service（Task 3）、job-service（Task 4）、前端 5 处 UI（Task 5-9）、文档同步（Task 10）、切换顺序（Task 1 先建表 + Task 11 联调）均有对应任务；「小程序零改动」在 Task 3 保证（响应字段不变）。
- **类型一致性**：`saveVideo(title, videoKey, coverKey, cate?, keyword?, tags?)` 参数顺序在 Task 5 定义、Task 8/9 使用一致；`listVideos(..., status?, cate?)` 在 Task 5/6 一致；`updateVideo(id, title?, coverFile?, cate?, keyword?, tags?)` 在 Task 5/7 一致；实体字段 `videoPath` 在 Task 2/3 与 spec 一致。
- **占位符检查**：无 TBD/TODO；Task 11 的 `$ADMIN_USER/$ADMIN_PASS` 明确指向 dev yml 读取（非占位）。
