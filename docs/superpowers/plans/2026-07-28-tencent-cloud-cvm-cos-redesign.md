# 腾讯云 CVM + COS + CDN 迁移 实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 将 mini-spread 从本地 Docker 开发环境迁移到腾讯云 CVM + COS + CDN，统一配置管理

**Architecture:** 代码统一走 COS SDK（无本地/远程分支），通过 Spring Profile（dev/prod）切换不同 COS Bucket 配置。MySQL/Redis 裸装 CVM，配置统一通过 `.env` → Docker Compose `environment` → Spring `${}` 链路注入。

**Tech Stack:** Spring Boot 2.7.18, MyBatis-Plus 3.5.5, Tencent COS SDK 5.6.227, Docker Compose, Nginx

## Global Constraints

- 代码只有一套，永远走 COS SDK，dev/prod 仅配置不同
- 所有敏感信息（密码/SecretKey）不入 git，通过 `.env` 注入
- MySQL/Redis 不在 Docker 中
- 应用端口不暴露到宿主机（仅 Nginx:80/443 对外）
- Java 8 兼容（当前 Spring Boot 2.7.18）

---

### Task 1: video-admin-service — 引入 COS SDK + CosConfig

**Files:**
- Modify: `backend/video-admin-service/pom.xml`
- Create: `backend/video-admin-service/src/main/java/com/minispread/admin/config/CosConfig.java`

**Interfaces:**
- Produces: `CosConfig` — `@ConfigurationProperties(prefix = "mini-spread.cos")`, fields: `secretId`, `secretKey`, `region`, `bucket`, `cdnDomain` + `@Bean COSClient cosClient()`

- [x] **Step 1: 在 pom.xml 添加 COS SDK 依赖**

In `backend/video-admin-service/pom.xml`, add inside `<dependencies>`:

```xml
<!-- 腾讯云 COS SDK -->
<dependency>
    <groupId>com.qcloud</groupId>
    <artifactId>cos_api</artifactId>
    <version>5.6.227</version>
</dependency>
```

- [x] **Step 2: 验证依赖下载**

Run: `cd backend/video-admin-service && mvn dependency:resolve -q`
Expected: BUILD SUCCESS

- [x] **Step 3: 创建 CosConfig 配置类**

Create `backend/video-admin-service/src/main/java/com/minispread/admin/config/CosConfig.java`:

```java
package com.minispread.admin.config;

import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.auth.COSCredentials;
import com.qcloud.cos.region.Region;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 腾讯云 COS 配置
 * 读取 mini-spread.cos.* 配置项，创建 COSClient Bean
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "mini-spread.cos")
public class CosConfig {

    private String secretId;
    private String secretKey;
    private String region;
    private String bucket;
    private String cdnDomain;

    @Bean
    public COSClient cosClient() {
        COSCredentials cred = new BasicCOSCredentials(secretId, secretKey);
        ClientConfig clientConfig = new ClientConfig(new Region(region));
        return new COSClient(cred, clientConfig);
    }
}
```

- [x] **Step 4: 编译验证**

Run: `cd backend/video-admin-service && mvn compile -q`
Expected: BUILD SUCCESS

- [x] **Step 5: Commit**

```bash
git add backend/video-admin-service/pom.xml backend/video-admin-service/src/main/java/com/minispread/admin/config/CosConfig.java
git commit -m "feat(video-admin): 引入 COS SDK + CosConfig 配置类

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 2: video-admin-service — CosStorageService 替换 FileStorageService

**Files:**
- Create: `backend/video-admin-service/src/main/java/com/minispread/admin/storage/CosStorageService.java`
- Delete: `backend/video-admin-service/src/main/java/com/minispread/admin/storage/FileStorageService.java`
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/service/impl/VideoAdminServiceImpl.java`

**Interfaces:**
- Produces: `CosStorageService` — `String saveVideo(MultipartFile)`, `String saveCover(MultipartFile)`, `void delete(String key)`; 全部返回 COS key（如 `videos/uuid.mp4`）
- Consumes: `CosConfig` (Task 1), `COSClient` (Task 1)

- [x] **Step 1: 创建 CosStorageService**

Create `backend/video-admin-service/src/main/java/com/minispread/admin/storage/CosStorageService.java`:

```java
package com.minispread.admin.storage;

import com.minispread.admin.config.CosConfig;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.model.ObjectMetadata;
import com.qcloud.cos.model.PutObjectRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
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
```

- [x] **Step 2: 修改 VideoAdminServiceImpl — 替换 FileStorageService 为 CosStorageService**

In `backend/video-admin-service/src/main/java/com/minispread/admin/service/impl/VideoAdminServiceImpl.java`:

Replace the import:
```java
// 删除
import com.minispread.admin.storage.FileStorageService;
// 新增
import com.minispread.admin.config.CosConfig;
import com.minispread.admin.storage.CosStorageService;
```

Replace the field declaration (line 33):
```java
private final CosStorageService cosStorageService;
```

Add CosConfig field (after line 33):
```java
private final CosConfig cosConfig;
```

Replace `adminBaseUrl` field (line 35-36):
```java
// 删除
@Value("${mini-spread.upload.admin-base-url:http://localhost:8082}")
private String adminBaseUrl;
```

Replace `upload()` method (lines 43-48) — change `fileStorageService` to `cosStorageService`:
```java
String videoPath = cosStorageService.saveVideo(videoFile);
String coverPath = cosStorageService.saveCover(coverFile);
```

Replace `update()` method (line 84) — change `fileStorageService` to `cosStorageService`:
```java
String coverPath = cosStorageService.saveCover(coverFile);
```

Replace `listVideos()` URL assembly (lines 146-147):
```java
String cdn = cosConfig.getCdnDomain();
v.setCoverUrl(cdn + "/" + v.getCoverPath());
v.setVideoUrl(cdn + "/" + v.getFilePath());
```

Replace `batchUpload()` method (lines 194, 197) — change `fileStorageService` to `cosStorageService`:
```java
String savedCoverPath = cosStorageService.saveVideo(coverFile);  // needs MultipartFile, not local path
String savedVideoPath = cosStorageService.saveVideo(videoFile);
```

Remove the entire `batchUpload()` method body and replace with a simpler version that works with COS (batch upload via CSV now requires files already in COS or accessible via URL, not local paths). Replace the entire `batchUpload` method with:

```java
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

                // 包装为 MockMultipartFile 以便复用上传逻辑
                String coverExt = getExtension(coverPath);
                String coverKey = "covers/" + UUID.randomUUID().toString() + coverExt;
                String videoExt = getExtension(videoPath);
                String videoKey = "videos/" + UUID.randomUUID().toString() + videoExt;

                ObjectMetadata coverMeta = new ObjectMetadata();
                coverMeta.setContentType("image/jpeg");
                cosClient.putObject(cosConfig.getBucket(), coverKey, new java.io.FileInputStream(coverFile), coverMeta);

                ObjectMetadata videoMeta = new ObjectMetadata();
                videoMeta.setContentType("video/mp4");
                cosClient.putObject(cosConfig.getBucket(), videoKey, new java.io.FileInputStream(videoFile), videoMeta);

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
```

Add missing imports at the top of VideoAdminServiceImpl:
```java
import com.qcloud.cos.COSClient;
import com.qcloud.cos.model.ObjectMetadata;
import java.util.UUID;
```

- [x] **Step 3: 编译验证**

Run: `cd backend/video-admin-service && mvn compile -q`
Expected: BUILD SUCCESS

- [x] **Step 4: 删除 FileStorageService**

Run: `rm backend/video-admin-service/src/main/java/com/minispread/admin/storage/FileStorageService.java`

- [x] **Step 5: 编译验证（确认删除后无报错）**

Run: `cd backend/video-admin-service && mvn compile -q`
Expected: BUILD SUCCESS

- [x] **Step 6: Commit**

```bash
git add backend/video-admin-service/src/main/java/com/minispread/admin/storage/CosStorageService.java
git add backend/video-admin-service/src/main/java/com/minispread/admin/service/impl/VideoAdminServiceImpl.java
git rm backend/video-admin-service/src/main/java/com/minispread/admin/storage/FileStorageService.java
git commit -m "feat(video-admin): CosStorageService 替换 FileStorageService

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 3: video-admin-service — WebMvcConfig 清理 + Entity 注释更新

**Files:**
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/config/WebMvcConfig.java`
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/entity/Video.java`

- [x] **Step 1: 删除 WebMvcConfig 中 uploadPath 字段和 addResourceHandlers**

In `WebMvcConfig.java`:

Remove the `uploadPath` field (line 21-22):
```java
// 删除这两行
@Value("${mini-spread.upload.path}")
private String uploadPath;
```

Remove the `addResourceHandlers` method (lines 29-33):
```java
// 删除整个方法
@Override
public void addResourceHandlers(ResourceHandlerRegistry registry) {
    registry.addResourceHandler("/uploads/**")
            .addResourceLocations("file:" + uploadPath + "/");
}
```

Remove the `/uploads/**` CORS mapping (lines 46-49):
```java
// 删除这 4 行
registry.addMapping("/uploads/**")
        .allowedOriginPatterns("*")
        .allowedMethods("GET", "OPTIONS")
        .allowedHeaders("*");
```

- [x] **Step 2: 更新 Entity 注释**

In `Video.java`, update `coverPath` and `filePath` comments (lines 31, 36):

```java
/**
 * 封面图 COS key
 */
private String coverPath;

/**
 * 视频文件 COS key
 */
private String filePath;
```

- [x] **Step 3: 编译验证**

Run: `cd backend/video-admin-service && mvn compile -q`
Expected: BUILD SUCCESS

- [x] **Step 4: Commit**

```bash
git add backend/video-admin-service/src/main/java/com/minispread/admin/config/WebMvcConfig.java backend/video-admin-service/src/main/java/com/minispread/admin/entity/Video.java
git commit -m "refactor(video-admin): 移除本地文件服务 WebMvcConfig + 更新注释

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 4: video-admin-service — 拆分 application.yml

**Files:**
- Modify: `backend/video-admin-service/src/main/resources/application.yml`
- Create: `backend/video-admin-service/src/main/resources/application-dev.yml`
- Create: `backend/video-admin-service/src/main/resources/application-prod.yml`

- [x] **Step 1: 重写 application.yml（公共配置，dev 默认值）**

Replace `backend/video-admin-service/src/main/resources/application.yml`:

```yaml
server:
  port: 8082

spring:
  application:
    name: video-admin-service
  datasource:
    url: jdbc:mysql://${MYSQL_HOST:localhost}:${MYSQL_PORT:3306}/${MYSQL_DATABASE:mini_spread}?useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
    username: ${MYSQL_USERNAME:root}
    password: ${MYSQL_PASSWORD:root}
    driver-class-name: com.mysql.cj.jdbc.Driver
  jackson:
    date-format: yyyy-MM-dd HH:mm:ss
    time-zone: Asia/Shanghai
  servlet:
    multipart:
      max-file-size: 100MB
      max-request-size: 100MB
  profiles:
    active: ${SPRING_PROFILES_ACTIVE:dev}

mybatis-plus:
  configuration:
    map-underscore-to-camel-case: true
    log-impl: org.apache.ibatis.logging.stdout.StdOutImpl
  global-config:
    db-config:
      id-type: auto

mini-spread:
  cos:
    secret-id: ${COS_SECRET_ID:}
    secret-key: ${COS_SECRET_KEY:}
    region: ${COS_REGION:ap-guangzhou}
    bucket: ${COS_BUCKET:}
    cdn-domain: ${COS_CDN_DOMAIN:}

admin:
  username: ${ADMIN_USERNAME:admin}
  password: ${ADMIN_PASSWORD:admin123}
  jwt:
    secret: ${JWT_SECRET:mini-spread-admin-secret-key-2026}
    expiration: 86400000

logging:
  level:
    com.minispread: debug
```

- [x] **Step 2: 创建 application-dev.yml**

Create `backend/video-admin-service/src/main/resources/application-dev.yml`:

```yaml
mini-spread:
  cos:
    secret-id: ${COS_SECRET_ID:test-id}
    secret-key: ${COS_SECRET_KEY:test-key}
    region: ap-guangzhou
    bucket: mini-spread-dev-1250000000
    cdn-domain: https://mini-spread-dev-1250000000.cos.ap-guangzhou.myqcloud.com
```

- [x] **Step 3: 创建 application-prod.yml**

Create `backend/video-admin-service/src/main/resources/application-prod.yml`:

```yaml
mini-spread:
  cos:
    secret-id: ${COS_SECRET_ID}
    secret-key: ${COS_SECRET_KEY}
    region: ${COS_REGION}
    bucket: ${COS_BUCKET}
    cdn-domain: ${COS_CDN_DOMAIN}

spring:
  datasource:
    url: jdbc:mysql://${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DATABASE}?useSSL=true&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
```

- [x] **Step 4: 编译验证**

Run: `cd backend/video-admin-service && mvn compile -q`
Expected: BUILD SUCCESS

- [x] **Step 5: Commit**

```bash
git add backend/video-admin-service/src/main/resources/application.yml backend/video-admin-service/src/main/resources/application-dev.yml backend/video-admin-service/src/main/resources/application-prod.yml
git commit -m "refactor(video-admin): 拆分 application.yml 为 dev/prod profile

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 5: video-recommend-service — VideoVO URL 改用 cdnDomain + 拆分配置

**Files:**
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/dto/VideoVO.java`
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/service/impl/RecommendServiceImpl.java`
- Modify: `backend/video-recommend-service/src/main/resources/application.yml`
- Create: `backend/video-recommend-service/src/main/resources/application-dev.yml`
- Create: `backend/video-recommend-service/src/main/resources/application-prod.yml`

- [x] **Step 1: 修改 VideoVO.from — 参数从 adminBaseUrl 改为 cdnDomain**

In `VideoVO.java`, replace the `from` method (lines 28-39):

```java
/**
 * 从 Video 实体转换，拼接 CDN 域名
 */
public static VideoVO from(Video video, String cdnDomain) {
    return new VideoVO(
            video.getId(),
            video.getTitle(),
            cdnDomain + "/" + video.getCoverPath(),
            cdnDomain + "/" + video.getFilePath(),
            video.getDuration(),
            video.getLikeCount(),
            video.getShareCount(),
            video.getFavCount(),
            video.getPlayCount()
    );
}
```

- [x] **Step 2: 修改 RecommendServiceImpl — 配置项改名**

In `RecommendServiceImpl.java`, replace the field (lines 33-34):

```java
@Value("${mini-spread.cdn-domain}")
private String cdnDomain;
```

Replace all `adminBaseUrl` references with `cdnDomain` (lines 59, 91):

```java
// line 59
.map(v -> VideoVO.from(v, cdnDomain))

// line 91
.map(v -> VideoVO.from(v, cdnDomain))
```

- [x] **Step 3: 重写 application.yml（公共配置）**

Replace `backend/video-recommend-service/src/main/resources/application.yml`:

```yaml
server:
  port: 8083

spring:
  application:
    name: video-recommend-service
  datasource:
    url: jdbc:mysql://${MYSQL_HOST:localhost}:${MYSQL_PORT:3306}/${MYSQL_DATABASE:mini_spread}?useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
    username: ${MYSQL_USERNAME:root}
    password: ${MYSQL_PASSWORD:root}
    driver-class-name: com.mysql.cj.jdbc.Driver
  data:
    redis:
      host: ${REDIS_HOST:localhost}
      port: ${REDIS_PORT:6379}
      password: ${REDIS_PASSWORD:}
      timeout: 3000ms
      lettuce:
        pool:
          max-active: 8
          max-idle: 8
          min-idle: 0
  profiles:
    active: ${SPRING_PROFILES_ACTIVE:dev}

mybatis-plus:
  configuration:
    map-underscore-to-camel-case: true
    log-impl: org.apache.ibatis.logging.stdout.StdOutImpl
  global-config:
    db-config:
      id-type: auto

mini-spread:
  cdn-domain: ${COS_CDN_DOMAIN:http://localhost:8082}

recommend:
  aggregate:
    interval-ms: 300000

logging:
  level:
    com.minispread: debug
```

- [x] **Step 4: 创建 application-dev.yml + application-prod.yml**

Create `backend/video-recommend-service/src/main/resources/application-dev.yml`:

```yaml
mini-spread:
  cdn-domain: ${COS_CDN_DOMAIN:https://mini-spread-dev-1250000000.cos.ap-guangzhou.myqcloud.com}
```

Create `backend/video-recommend-service/src/main/resources/application-prod.yml`:

```yaml
mini-spread:
  cdn-domain: ${COS_CDN_DOMAIN}

spring:
  datasource:
    url: jdbc:mysql://${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DATABASE}?useSSL=true&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
```

- [x] **Step 5: 编译验证**

Run: `cd backend/video-recommend-service && mvn compile -q`
Expected: BUILD SUCCESS

- [x] **Step 6: Commit**

```bash
git add backend/video-recommend-service/
git commit -m "refactor(video-recommend): VideoVO URL 改用 cdnDomain + 拆分配置

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 6: user-service + log-service — 拆分 application.yml

**Files:**
- Modify: `backend/user-service/src/main/resources/application.yml`
- Create: `backend/user-service/src/main/resources/application-dev.yml`
- Create: `backend/user-service/src/main/resources/application-prod.yml`
- Modify: `backend/log-service/src/main/resources/application.yml`
- Create: `backend/log-service/src/main/resources/application-dev.yml`
- Create: `backend/log-service/src/main/resources/application-prod.yml`

- [x] **Step 1: 重写 user-service application.yml**

Replace `backend/user-service/src/main/resources/application.yml`:

```yaml
server:
  port: 8081

spring:
  application:
    name: user-service
  datasource:
    url: jdbc:mysql://${MYSQL_HOST:localhost}:${MYSQL_PORT:3306}/${MYSQL_DATABASE:mini_spread}?useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
    username: ${MYSQL_USERNAME:root}
    password: ${MYSQL_PASSWORD:root}
    driver-class-name: com.mysql.cj.jdbc.Driver
  profiles:
    active: ${SPRING_PROFILES_ACTIVE:dev}

mybatis-plus:
  configuration:
    map-underscore-to-camel-case: true
    log-impl: org.apache.ibatis.logging.stdout.StdOutImpl
  global-config:
    db-config:
      id-type: auto

logging:
  level:
    com.minispread: debug
```

- [x] **Step 2: 创建 user-service application-dev.yml**

Create `backend/user-service/src/main/resources/application-dev.yml`:

```yaml
# 开发环境使用 application.yml 中的默认值，无需覆盖
```

- [x] **Step 3: 创建 user-service application-prod.yml**

Create `backend/user-service/src/main/resources/application-prod.yml`:

```yaml
spring:
  datasource:
    url: jdbc:mysql://${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DATABASE}?useSSL=true&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
```

- [x] **Step 4: 重写 log-service application.yml**

Replace `backend/log-service/src/main/resources/application.yml`:

```yaml
server:
  port: 8084

spring:
  application:
    name: log-service
  datasource:
    url: jdbc:mysql://${MYSQL_HOST:localhost}:${MYSQL_PORT:3306}/${MYSQL_DATABASE:mini_spread}?useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
    username: ${MYSQL_USERNAME:root}
    password: ${MYSQL_PASSWORD:root}
    driver-class-name: com.mysql.cj.jdbc.Driver
  profiles:
    active: ${SPRING_PROFILES_ACTIVE:dev}

mybatis-plus:
  configuration:
    map-underscore-to-camel-case: true
    log-impl: org.apache.ibatis.logging.stdout.StdOutImpl
  global-config:
    db-config:
      id-type: auto

logging:
  level:
    com.minispread: debug
```

- [x] **Step 5: 创建 log-service application-dev.yml + application-prod.yml**

Create `backend/log-service/src/main/resources/application-dev.yml`:

```yaml
# 开发环境使用 application.yml 中的默认值，无需覆盖
```

Create `backend/log-service/src/main/resources/application-prod.yml`:

```yaml
spring:
  datasource:
    url: jdbc:mysql://${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DATABASE}?useSSL=true&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
```

- [x] **Step 6: 编译验证两个服务**

```bash
cd backend/user-service && mvn compile -q
cd ../log-service && mvn compile -q
```

Expected: both BUILD SUCCESS

- [x] **Step 7: Commit**

```bash
git add backend/user-service/src/main/resources/ backend/log-service/src/main/resources/
git commit -m "refactor(user,log): 拆分 application.yml 为 dev/prod profile

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 7: docker-compose.yml 重构

**Files:**
- Modify: `docker-compose.yml`

- [x] **Step 1: 重写 docker-compose.yml**

Replace `docker-compose.yml`:

```yaml
services:
  # ============================================================
  # Nginx 反向代理 + HTTPS 终止
  # ============================================================
  nginx:
    image: nginx:alpine
    container_name: mini-spread-nginx
    ports:
      - "80:80"
      - "443:443"
    volumes:
      - ./config/nginx.conf:/etc/nginx/conf.d/default.conf:ro
      - ./config/ssl:/etc/nginx/ssl:ro
      - ./frontends/video-admin-web/dist:/usr/share/nginx/html/admin:ro
    depends_on:
      - user-service
      - video-admin-service
      - video-recommend-service
      - log-service
    networks:
      - mini-spread-net
    restart: always

  # ============================================================
  # 用户服务 :8081
  # ============================================================
  user-service:
    build:
      context: ./backend/user-service
      dockerfile: Dockerfile
    container_name: mini-spread-user
    expose:
      - "8081"
    environment:
      SPRING_PROFILES_ACTIVE: ${SPRING_PROFILES_ACTIVE:-prod}
      MYSQL_HOST: ${MYSQL_HOST}
      MYSQL_PORT: ${MYSQL_PORT}
      MYSQL_DATABASE: ${MYSQL_DATABASE}
      MYSQL_USERNAME: ${MYSQL_USERNAME}
      MYSQL_PASSWORD: ${MYSQL_PASSWORD}
    networks:
      - mini-spread-net
    restart: always

  # ============================================================
  # 视频管理服务 :8082
  # ============================================================
  video-admin-service:
    build:
      context: ./backend/video-admin-service
      dockerfile: Dockerfile
    container_name: mini-spread-admin
    expose:
      - "8082"
    environment:
      SPRING_PROFILES_ACTIVE: ${SPRING_PROFILES_ACTIVE:-prod}
      MYSQL_HOST: ${MYSQL_HOST}
      MYSQL_PORT: ${MYSQL_PORT}
      MYSQL_DATABASE: ${MYSQL_DATABASE}
      MYSQL_USERNAME: ${MYSQL_USERNAME}
      MYSQL_PASSWORD: ${MYSQL_PASSWORD}
      COS_SECRET_ID: ${COS_SECRET_ID}
      COS_SECRET_KEY: ${COS_SECRET_KEY}
      COS_REGION: ${COS_REGION}
      COS_BUCKET: ${COS_BUCKET}
      COS_CDN_DOMAIN: ${COS_CDN_DOMAIN}
      ADMIN_USERNAME: ${ADMIN_USERNAME}
      ADMIN_PASSWORD: ${ADMIN_PASSWORD}
      JWT_SECRET: ${JWT_SECRET}
    networks:
      - mini-spread-net
    restart: always

  # ============================================================
  # 视频推荐服务 :8083
  # ============================================================
  video-recommend-service:
    build:
      context: ./backend/video-recommend-service
      dockerfile: Dockerfile
    container_name: mini-spread-recommend
    expose:
      - "8083"
    environment:
      SPRING_PROFILES_ACTIVE: ${SPRING_PROFILES_ACTIVE:-prod}
      MYSQL_HOST: ${MYSQL_HOST}
      MYSQL_PORT: ${MYSQL_PORT}
      MYSQL_DATABASE: ${MYSQL_DATABASE}
      MYSQL_USERNAME: ${MYSQL_USERNAME}
      MYSQL_PASSWORD: ${MYSQL_PASSWORD}
      REDIS_HOST: ${REDIS_HOST}
      REDIS_PORT: ${REDIS_PORT}
      REDIS_PASSWORD: ${REDIS_PASSWORD}
      COS_CDN_DOMAIN: ${COS_CDN_DOMAIN}
    networks:
      - mini-spread-net
    restart: always

  # ============================================================
  # 日志服务 :8084
  # ============================================================
  log-service:
    build:
      context: ./backend/log-service
      dockerfile: Dockerfile
    container_name: mini-spread-log
    expose:
      - "8084"
    environment:
      SPRING_PROFILES_ACTIVE: ${SPRING_PROFILES_ACTIVE:-prod}
      MYSQL_HOST: ${MYSQL_HOST}
      MYSQL_PORT: ${MYSQL_PORT}
      MYSQL_DATABASE: ${MYSQL_DATABASE}
      MYSQL_USERNAME: ${MYSQL_USERNAME}
      MYSQL_PASSWORD: ${MYSQL_PASSWORD}
    networks:
      - mini-spread-net
    restart: always

# ============================================================
# 网络
# ============================================================
networks:
  mini-spread-net:
    driver: bridge
```

- [x] **Step 2: Commit**

```bash
git add docker-compose.yml
git commit -m "refactor(docker): 重构 compose — Nginx 入口 + expose 端口 + 移除 MySQL/Redis

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 8: 新增 config/nginx.conf + .env.example

**Files:**
- Create: `config/nginx.conf`
- Create: `.env.example`

- [x] **Step 1: 创建 Nginx 配置文件**

Create `config/nginx.conf`:

```nginx
upstream user-service      { server user-service:8081; }
upstream admin-service     { server video-admin-service:8082; }
upstream recommend-service { server video-recommend-service:8083; }
upstream log-service       { server log-service:8084; }

# HTTP → HTTPS 重定向
server {
    listen 80;
    server_name api.example.com;
    return 301 https://$host$request_uri;
}

# HTTPS 主服务
server {
    listen 443 ssl http2;
    server_name api.example.com;

    ssl_certificate     /etc/nginx/ssl/api.example.com.pem;
    ssl_certificate_key /etc/nginx/ssl/api.example.com.key;
    ssl_protocols       TLSv1.2 TLSv1.3;
    ssl_ciphers         HIGH:!aNULL:!MD5;

    client_max_body_size 100m;

    # 通用 proxy header
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;

    # 用户服务 — 登录/注册
    location /api/user/ {
        proxy_pass http://user-service/api/user/;
    }

    # 视频管理服务 — CRUD + 上传 + JWT 认证
    location /api/admin/ {
        proxy_pass http://admin-service/api/admin/;
    }

    # 视频推荐服务 — 推荐列表 + 热门视频
    location /api/video/ {
        proxy_pass http://recommend-service/api/video/;
    }

    # 日志服务 — 行为上报
    location /api/log/ {
        proxy_pass http://log-service/api/log/;
    }

    # 管理后台前端静态文件（生产构建产物）
    location /admin/ {
        alias /usr/share/nginx/html/admin/;
        try_files $uri $uri/ /admin/index.html;
    }
}
```

- [x] **Step 2: 创建 .env.example 模板**

Create `.env.example`:

```bash
# ============ Spring Profile ============
# dev: 本地开发（连本地 COS bucket）
# prod: 生产环境（连生产 COS bucket）
SPRING_PROFILES_ACTIVE=prod

# ============ MySQL（CVM 裸装 / TencentDB）============
MYSQL_HOST=10.0.0.4
MYSQL_PORT=3306
MYSQL_DATABASE=mini_spread
MYSQL_USERNAME=mini_spread
MYSQL_PASSWORD=change_me

# ============ Redis（CVM 裸装 / TencentDB Redis）============
REDIS_HOST=10.0.0.4
REDIS_PORT=6379
REDIS_PASSWORD=change_me

# ============ 腾讯云 COS ============
COS_SECRET_ID=AKIDxxxxxxxxxxxxxxxx
COS_SECRET_KEY=xxxxxxxxxxxxxxxx
COS_REGION=ap-guangzhou
COS_BUCKET=mini-spread-prod-1250000000
COS_CDN_DOMAIN=https://cdn.example.com

# ============ 管理后台认证 ============
ADMIN_USERNAME=admin
ADMIN_PASSWORD=change_me
JWT_SECRET=change_me_mini_spread_jwt_secret
```

- [x] **Step 3: 确保 .env 已在 .gitignore**

Verify that `.gitignore` contains `.env`. Check with:

```bash
grep -q '\.env' .gitignore || echo '.env' >> .gitignore
```

- [x] **Step 4: Commit**

```bash
git add config/nginx.conf .env.example .gitignore
git commit -m "feat: 新增 Nginx 配置 + .env.example 模板

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 9: wechat-app — 统一 baseUrl + 简化 api.js

**Files:**
- Modify: `frontends/wechat-app/config.js`
- Modify: `frontends/wechat-app/utils/api.js`
- Modify: `frontends/wechat-app/utils/reporter.js`
- Modify: `frontends/wechat-app/app.js`
- Modify: `frontends/wechat-app/pages/index/index.js`

- [x] **Step 1: 重写 config.js**

Replace `frontends/wechat-app/config.js`:

```js
/**
 * 后端服务地址配置
 *
 * 开发环境: 本地 Docker — http://localhost:8081-8084
 * 生产环境: CVM Nginx — https://api.example.com
 *
 * 微信小程序需将 baseUrl 添加到后台 request 合法域名列表。
 */
module.exports = {
  // 统一入口（Nginx 反向代理后不再区分端口）
  baseUrl: 'http://192.168.1.8:8082',

  // CDN 地址（视频/封面直连 CDN，URL 由服务端拼接好返回）
  cdnUrl: 'https://cdn.example.com',
}
```

> **注**：`baseUrl` 默认值沿用当前局域网 IP:8082 以保持本地调试兼容性。部署到 CVM 后改为 `https://api.example.com`。

- [x] **Step 2: 重写 api.js — 简化为统一 baseUrl**

Replace `frontends/wechat-app/utils/api.js`:

```js
/**
 * HTTP 请求封装
 * 所有请求统一走 Nginx 反向代理，不再区分服务端口
 *
 * 用法:
 *   api.call('POST', '/api/user/login', {code})
 *   api.call('GET', '/api/video/recommend?userId=1&page=1')
 *   api.call('POST', '/api/log/action', {userId, videoId, action})
 */
const config = require('../config')

/**
 * 通用请求方法
 * @param {string} method  HTTP 方法: GET | POST | PUT
 * @param {string} path    接口路径（含 /api/ 前缀）
 * @param {object} data    请求参数
 * @returns {Promise}
 */
function call(method, path, data) {
  return new Promise((resolve, reject) => {
    wx.request({
      url: config.baseUrl + path,
      method: method,
      data: method === 'GET' ? undefined : data,
      header: {
        'Content-Type': 'application/json'
      },
      success: (res) => {
        if (res.statusCode === 200 && res.data.code === 200) {
          resolve(res.data.data)
        } else {
          console.error('API error:', path, res)
          reject(res.data)
        }
      },
      fail: (err) => {
        console.error('Request failed:', path, err)
        reject(err)
      }
    })
  })
}

module.exports = { call }
```

- [x] **Step 3: 更新 reporter.js — 适配新的 api 接口**

Replace `frontends/wechat-app/utils/reporter.js`:

```js
/**
 * 日志上报模块
 * 所有用户行为统一通过此模块上报到日志服务
 *
 * action 枚举:
 *   login    — 用户登录
 *   refresh  — 下拉刷新
 *   exposure — 视频曝光（swiper 切换到该视频）
 *   play     — 视频开始播放
 *   click    — 点击视频
 *   like     — 点赞
 *   share    — 分享
 *   fav      — 收藏
 */
const api = require('./api')

/**
 * 上报用户行为日志
 * @param {number} userId  用户ID
 * @param {number} videoId 视频ID（login/refresh 时传 null 或 0）
 * @param {string} action  行为类型
 */
function report(userId, videoId, action) {
  if (!userId) {
    console.warn('reporter: userId 为空，跳过上报')
    return
  }

  api.call('POST', '/api/log/action', {
    userId: userId,
    videoId: videoId || 0,
    action: action
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

module.exports = { report }
```

- [x] **Step 4: 更新 app.js — api.callUser → api.call**

In `frontends/wechat-app/app.js`, replace line 47:

```js
// 旧
api.callUser('POST', '/api/user/login', { code })
// 新
api.call('POST', '/api/user/login', { code })
```

- [x] **Step 5: 更新 pages/index/index.js — api.callRecommend → api.call**

In `frontends/wechat-app/pages/index/index.js`, replace line 82-83:

```js
// 旧
api.callRecommend('GET',
  '/api/video/recommend?userId=' + userId + '&page=' + page + '&size=' + size
)
// 新
api.call('GET',
  '/api/video/recommend?userId=' + userId + '&page=' + page + '&size=' + size
)
```

Replace lines 160-161:

```js
// 旧
api.callRecommend('GET',
  '/api/video/recommend?userId=' + this.data.userId + '&page=1&size=' + this.data.size
)
// 新
api.call('GET',
  '/api/video/recommend?userId=' + this.data.userId + '&page=1&size=' + this.data.size
)
```

- [x] **Step 6: Commit**

```bash
git add frontends/wechat-app/config.js frontends/wechat-app/utils/api.js frontends/wechat-app/utils/reporter.js frontends/wechat-app/app.js frontends/wechat-app/pages/index/index.js
git commit -m "refactor(wechat-app): 统一 baseUrl + 简化 api.js 调用

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 10: 全量编译验证 + 清理

**Files:**
- (None — verification only)

- [x] **Step 1: 全量 Maven 编译**

```bash
cd backend/user-service && mvn compile -q
cd ../video-admin-service && mvn compile -q
cd ../video-recommend-service && mvn compile -q
cd ../log-service && mvn compile -q
```

Expected: all 4 BUILD SUCCESS

- [x] **Step 2: 检查是否还有引用旧配置的代码**

```bash
grep -rn "adminBaseUrl\|ADMIN_BASE_URL\|mini-spread.upload\|mini-spread.admin.base-url\|callUser\|callAdmin\|callRecommend\|callLog" backend/ frontends/ --include="*.java" --include="*.js" --include="*.yml" --include="*.yaml" 2>/dev/null || true
```

Expected: no results (or only in git-tracked files from commits, not working tree)

- [x] **Step 3: Commit (if any cleanup needed)**

```bash
git add -A
git commit -m "chore: 全量编译验证通过 + 清理残留引用

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

## 实现顺序依赖图

```
Task 1 (COS SDK + CosConfig)
  └─► Task 2 (CosStorageService)
        └─► Task 3 (WebMvcConfig 清理)
              └─► Task 4 (video-admin 拆分配置)

Task 5 (video-recommend 改造) ── 独立，可与 Task 1-4 并行
Task 6 (user + log 拆分)      ── 独立，可与 Task 1-5 并行
Task 7 (docker-compose)       ── 依赖 Task 4, 5, 6 完成
Task 8 (nginx.conf + .env)    ── 独立
Task 9 (wechat-app)           ── 独立
Task 10 (全量验证)            ── 依赖所有任务完成
```
