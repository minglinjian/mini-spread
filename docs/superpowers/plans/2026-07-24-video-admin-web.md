# 视频管理后台 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Add JWT authentication, paginated video list with search, publish endpoint to video-admin-service backend; build a React+TypeScript management SPA (video-admin-web) with login, list/search, edit, publish/unpublish, and upload.

**Architecture:** Backend additions are isolated to video-admin-service (Spring Boot 2.7 / Java 8 / MyBatis-Plus). Frontend is a standalone Vite+React 18 project using Ant Design 5, React Router 6, and Axios. The existing wechat-app (renamed from frontend/) is untouched.

**Tech Stack:** Spring Boot 2.7.18, Java 8, MyBatis-Plus 3.5.5, jjwt 0.12.5; React 18, TypeScript, Vite 5, Ant Design 5, React Router 6, Axios, dayjs

## Global Constraints

- Java 8 compatibility (no `var`, no records, no text blocks)
- Spring Boot 2.7.18 — use `javax.*` not `jakarta.*`
- MyBatis-Plus BaseMapper pattern for CRUD
- JWT secret and admin credentials in application.yml
- Frontend dev server on :5173, proxied to backend :8082
- All dates formatted as `YYYY-MM-DD HH:mm:ss`
- Page size fixed at 10, pagination shows at most 10 page buttons

---

### Task 1: Rename frontend/ to wechat-app/

**Files:**
- Move: `frontend/` → `wechat-app/`

- [x] **Step 1: Rename directory**

```bash
cd /Users/jch/workspace/project/learning/mini-spread
mv frontend wechat-app
```

- [x] **Step 2: Verify the rename**

```bash
ls -d /Users/jch/workspace/project/learning/mini-spread/wechat-app
# Expected: /Users/jch/workspace/project/learning/mini-spread/wechat-app
```

### Task 2: Add JWT dependencies to pom.xml

**Files:**
- Modify: `backend/video-admin-service/pom.xml`

- [x] **Step 1: Add jjwt dependencies after the lombok dependency**

Read the current pom.xml. Find the `</dependencies>` closing tag. Insert the three jjwt dependencies before it:

```xml
        <!-- JWT -->
        <dependency>
            <groupId>io.jsonwebtoken</groupId>
            <artifactId>jjwt-api</artifactId>
            <version>0.12.5</version>
        </dependency>
        <dependency>
            <groupId>io.jsonwebtoken</groupId>
            <artifactId>jjwt-impl</artifactId>
            <version>0.12.5</version>
            <scope>runtime</scope>
        </dependency>
        <dependency>
            <groupId>io.jsonwebtoken</groupId>
            <artifactId>jjwt-jackson</artifactId>
            <version>0.12.5</version>
            <scope>runtime</scope>
        </dependency>
```

- [x] **Step 2: Verify Maven compiles**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile -q
# Expected: BUILD SUCCESS
```

### Task 3: Add admin config to application.yml

**Files:**
- Modify: `backend/video-admin-service/src/main/resources/application.yml`

- [x] **Step 1: Append admin configuration at the end of application.yml**

Append the following to the file:

```yaml

# 管理员认证配置
admin:
  username: admin
  password: admin123
  jwt:
    secret: mini-spread-admin-secret-key-2026
    expiration: 86400000  # 24小时
```

- [x] **Step 2: Verify the file is valid YAML**

```bash
cat /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service/src/main/resources/application.yml
```

### Task 4: Create JwtUtil.java

**Files:**
- Create: `backend/video-admin-service/src/main/java/com/minispread/admin/config/JwtUtil.java`

**Interfaces:**
- Produces: `JwtUtil.generateToken(String username)` → String, `JwtUtil.validateToken(String token)` → boolean, `JwtUtil.getUsernameFromToken(String token)` → String

- [x] **Step 1: Create JwtUtil class**

Create the file with the following content:

```java
package com.minispread.admin.config;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 工具类 — 生成、校验、解析 Token
 */
@Slf4j
@Component
public class JwtUtil {

    @Value("${admin.jwt.secret}")
    private String secret;

    @Value("${admin.jwt.expiration}")
    private long expiration;

    private SecretKey getSigningKey() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 生成 JWT Token
     */
    public String generateToken(String username) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + expiration);

        return Jwts.builder()
                .subject(username)
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(getSigningKey())
                .compact();
    }

    /**
     * 从 Token 中解析用户名
     */
    public String getUsernameFromToken(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
        return claims.getSubject();
    }

    /**
     * 校验 Token 是否有效
     */
    public boolean validateToken(String token) {
        try {
            Jwts.parser()
                    .verifyWith(getSigningKey())
                    .build()
                    .parseSignedClaims(token);
            return true;
        } catch (ExpiredJwtException e) {
            log.warn("JWT Token 已过期: {}", e.getMessage());
        } catch (UnsupportedJwtException e) {
            log.warn("JWT Token 不支持: {}", e.getMessage());
        } catch (MalformedJwtException e) {
            log.warn("JWT Token 格式错误: {}", e.getMessage());
        } catch (IllegalArgumentException e) {
            log.warn("JWT Token 为空: {}", e.getMessage());
        }
        return false;
    }
}
```

- [x] **Step 2: Compile to verify**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile -q
# Expected: BUILD SUCCESS
```

### Task 5: Create JwtAuthInterceptor.java

**Files:**
- Create: `backend/video-admin-service/src/main/java/com/minispread/admin/config/JwtAuthInterceptor.java`

**Interfaces:**
- Consumes: `JwtUtil.validateToken(String)` → boolean, `JwtUtil.getUsernameFromToken(String)` → String
- Produces: Spring `HandlerInterceptor` — intercepts `/api/admin/**`, validates token, sets `username` request attribute

- [x] **Step 1: Create JwtAuthInterceptor class**

Create the file:

```java
package com.minispread.admin.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * JWT 认证拦截器
 * 对 /api/admin/** 请求校验 Authorization header
 * 放行 /api/admin/login
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthInterceptor implements HandlerInterceptor {

    private final JwtUtil jwtUtil;

    @Override
    public boolean preHandle(HttpServletRequest request,
                             HttpServletResponse response,
                             Object handler) throws Exception {

        // 放行登录接口
        String requestURI = request.getRequestURI();
        if ("/api/admin/login".equals(requestURI)) {
            return true;
        }

        // 获取 Authorization header
        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            log.warn("缺少或无效的 Authorization header: {}", requestURI);
            response.setContentType("application/json;charset=UTF-8");
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.getWriter().write("{\"code\":401,\"message\":\"未登录或Token缺失\"}");
            return false;
        }

        String token = authHeader.substring(7);

        // 校验 Token
        if (!jwtUtil.validateToken(token)) {
            log.warn("Token 校验失败: {}", requestURI);
            response.setContentType("application/json;charset=UTF-8");
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.getWriter().write("{\"code\":401,\"message\":\"Token无效或已过期\"}");
            return false;
        }

        // 将用户名放入 request 便于后续使用
        String username = jwtUtil.getUsernameFromToken(token);
        request.setAttribute("username", username);
        return true;
    }
}
```

- [x] **Step 2: Compile to verify**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile -q
# Expected: BUILD SUCCESS
```

### Task 6: Modify WebMvcConfig.java — register interceptor

**Files:**
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/config/WebMvcConfig.java`

**Interfaces:**
- Consumes: `JwtAuthInterceptor` (autowired)

- [x] **Step 1: Add JwtAuthInterceptor field and register it**

Add `JwtAuthInterceptor` as a final field (using `@RequiredArgsConstructor`), and override `addInterceptors` to register it for `/api/admin/**` paths, excluding `/api/admin/login`.

Replace the entire file with:

```java
package com.minispread.admin.config;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置
 * 1. 静态资源映射: /uploads/** → 本地 ./uploads/ 目录
 * 2. CORS 配置: 允许跨域请求
 * 3. JWT 拦截器: /api/admin/** 需要认证（/api/admin/login 除外）
 */
@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    @Value("${mini-spread.upload.path}")
    private String uploadPath;

    private final JwtAuthInterceptor jwtAuthInterceptor;

    /**
     * 静态资源映射
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations("file:" + uploadPath + "/");
    }

    /**
     * CORS 跨域配置
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true);

        registry.addMapping("/uploads/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "OPTIONS")
                .allowedHeaders("*");
    }

    /**
     * JWT 认证拦截器
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(jwtAuthInterceptor)
                .addPathPatterns("/api/admin/**")
                .excludePathPatterns("/api/admin/login");
    }
}
```

- [x] **Step 2: Compile to verify**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile -q
# Expected: BUILD SUCCESS
```

### Task 7: Create DTOs

**Files:**
- Create: `backend/video-admin-service/src/main/java/com/minispread/admin/dto/AdminLoginRequest.java`
- Create: `backend/video-admin-service/src/main/java/com/minispread/admin/dto/AdminLoginResponse.java`

**Interfaces:**
- Produces: `AdminLoginRequest` (username, password fields), `AdminLoginResponse` (token field)

- [x] **Step 1: Create AdminLoginRequest.java**

```java
package com.minispread.admin.dto;

import lombok.Data;

/**
 * 管理员登录请求
 */
@Data
public class AdminLoginRequest {
    private String username;
    private String password;
}
```

- [x] **Step 2: Create AdminLoginResponse.java**

```java
package com.minispread.admin.dto;

import lombok.Data;
import lombok.AllArgsConstructor;

/**
 * 管理员登录响应 — 返回 JWT Token
 */
@Data
@AllArgsConstructor
public class AdminLoginResponse {
    private String token;
}
```

- [x] **Step 3: Compile to verify**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile -q
# Expected: BUILD SUCCESS
```

### Task 8: Create AuthController.java

**Files:**
- Create: `backend/video-admin-service/src/main/java/com/minispread/admin/controller/AuthController.java`

**Interfaces:**
- Consumes: `JwtUtil.generateToken(String)` → String
- Produces: `POST /api/admin/login` — accepts `AdminLoginRequest`, returns `{ code, data: { token } }`

- [x] **Step 1: Create AuthController**

```java
package com.minispread.admin.controller;

import com.minispread.admin.config.JwtUtil;
import com.minispread.admin.dto.AdminLoginRequest;
import com.minispread.admin.dto.AdminLoginResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * 管理员认证接口
 * POST /api/admin/login — 登录获取 JWT Token
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AuthController {

    private final JwtUtil jwtUtil;

    @Value("${admin.username}")
    private String adminUsername;

    @Value("${admin.password}")
    private String adminPassword;

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody AdminLoginRequest request) {

        Map<String, Object> result = new HashMap<>();

        // 校验用户名密码
        if (!adminUsername.equals(request.getUsername())
                || !adminPassword.equals(request.getPassword())) {
            result.put("code", 401);
            result.put("message", "用户名或密码错误");
            return ResponseEntity.status(401).body(result);
        }

        // 生成 Token
        String token = jwtUtil.generateToken(adminUsername);
        AdminLoginResponse data = new AdminLoginResponse(token);

        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }
}
```

- [x] **Step 2: Compile to verify**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile -q
# Expected: BUILD SUCCESS
```

### Task 9: Modify VideoMapper.java — add paginated search

**Files:**
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/mapper/VideoMapper.java`

**Interfaces:**
- Produces: `selectPageWithSearch(String keyword, long offset, long size)` → `List<Video>`, `countWithSearch(String keyword)` → `long`

- [x] **Step 1: Replace VideoMapper.java**

Replace the file with:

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
     * 关键词可匹配 ID（CAST 为字符串精确匹配）或标题模糊匹配
     * 按 created_at 倒序
     */
    @Select("<script>" +
        "SELECT * FROM t_video " +
        "<where>" +
        "  <if test='keyword != null and keyword != \"\"'>" +
        "    AND (CAST(id AS CHAR) = #{keyword} OR title LIKE CONCAT('%', #{keyword}, '%'))" +
        "  </if>" +
        "</where>" +
        "ORDER BY created_at DESC " +
        "LIMIT #{offset}, #{size}" +
        "</script>")
    List<Video> selectPageWithSearch(
            @Param("keyword") String keyword,
            @Param("offset") long offset,
            @Param("size") long size);

    /**
     * 搜索条件下的总数
     */
    @Select("<script>" +
        "SELECT COUNT(*) FROM t_video " +
        "<where>" +
        "  <if test='keyword != null and keyword != \"\"'>" +
        "    AND (CAST(id AS CHAR) = #{keyword} OR title LIKE CONCAT('%', #{keyword}, '%'))" +
        "  </if>" +
        "</where>" +
        "</script>")
    long countWithSearch(@Param("keyword") String keyword);
}
```

- [x] **Step 2: Compile to verify**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile -q
# Expected: BUILD SUCCESS
```

### Task 10: Modify VideoAdminService.java — add new method signatures

**Files:**
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/service/VideoAdminService.java`

**Interfaces:**
- Consumes: `VideoMapper.selectPageWithSearch`, `VideoMapper.countWithSearch`
- Produces: `listVideos(int page, int size, String keyword)` → `Map<String,Object>`, `publish(Long id)` → void, `update(Long id, String title, MultipartFile coverFile)` → `Video`

- [x] **Step 1: Replace VideoAdminService.java**

Replace the file with:

```java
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
     * 分页查询视频列表（支持搜索）
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @param keyword 搜索关键词（可选）
     * @return { records: [...], total: N, page: N, size: N }
     */
    Map<String, Object> listVideos(int page, int size, String keyword);
}
```

- [x] **Step 2: Compile to verify**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile -q
# Expected: BUILD SUCCESS
```

### Task 11: Modify VideoAdminServiceImpl.java — implement new methods

**Files:**
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/service/impl/VideoAdminServiceImpl.java`

**Interfaces:**
- Consumes: `VideoMapper.selectPageWithSearch`, `VideoMapper.countWithSearch`, `FileStorageService.saveCover`
- Produces: implements `VideoAdminService`

- [x] **Step 1: Replace VideoAdminServiceImpl.java**

Replace the file with:

```java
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
    public Map<String, Object> listVideos(int page, int size, String keyword) {
        String kw = (keyword != null && !keyword.trim().isEmpty()) ? keyword.trim() : null;

        long offset = (long) (page - 1) * size;
        List<Video> records = videoMapper.selectPageWithSearch(kw, offset, size);
        long total = videoMapper.countWithSearch(kw);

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
```

- [x] **Step 2: Compile to verify**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile -q
# Expected: BUILD SUCCESS
```

### Task 12: Modify Video entity — add URL transient fields and setter for adminBaseUrl

**Files:**
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/entity/Video.java`

- [x] **Step 1: Add coverUrl and videoUrl transient fields to Video entity**

The service layer sets these fields after query. They are not persisted. We also need to add a setter-friendly way for the service to write the admin base URL. But actually since the service sets `v.setCoverUrl(...)` and `v.setVideoUrl(...)` directly, we just need to add the fields with `@TableField(exist = false)`.

Replace the Video.java file with:

```java
package com.minispread.admin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 视频实体 — 映射 t_video 表
 */
@Data
@TableName("t_video")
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
     * 封面图本地路径
     */
    private String coverPath;

    /**
     * 视频文件本地路径
     */
    private String filePath;

    /**
     * 视频时长（秒）
     */
    private Integer duration;

    /**
     * 点赞数（定时任务聚合）
     */
    private Integer likeCount;

    /**
     * 分享数（定时任务聚合）
     */
    private Integer shareCount;

    /**
     * 收藏数（定时任务聚合）
     */
    private Integer favCount;

    /**
     * 播放数（定时任务聚合）
     */
    private Integer playCount;

    /**
     * 状态: 1-正常 0-下架
     */
    private Integer status;

    /**
     * 上传时间
     */
    private LocalDateTime createdAt;

    /**
     * 最后更新时间
     */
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

- [x] **Step 2: Compile to verify**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile -q
# Expected: BUILD SUCCESS
```

### Task 13: Modify VideoAdminController.java — add list, publish, merge update

**Files:**
- Modify: `backend/video-admin-service/src/main/java/com/minispread/admin/controller/VideoAdminController.java`

- [x] **Step 1: Replace VideoAdminController.java**

Replace the file with:

```java
package com.minispread.admin.controller;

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
 * POST   /api/admin/video/upload     — 上传视频
 * GET    /api/admin/video/list       — 分页列表 + 搜索
 * PUT    /api/admin/video/{id}       — 修改视频（标题/封面）
 * POST   /api/admin/video/{id}/publish  — 发布视频
 * POST   /api/admin/video/{id}/offline  — 下架视频
 */
@RestController
@RequestMapping("/api/admin/video")
@RequiredArgsConstructor
public class VideoAdminController {

    private final VideoAdminService videoAdminService;

    /**
     * 上传视频
     */
    @PostMapping("/upload")
    public ResponseEntity<Map<String, Object>> upload(
            @RequestParam("title") String title,
            @RequestParam("videoFile") MultipartFile videoFile,
            @RequestParam("coverFile") MultipartFile coverFile) {

        Video video = videoAdminService.upload(title, videoFile, coverFile);

        Map<String, Object> data = new HashMap<>();
        data.put("id", video.getId());

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 分页查询视频列表（支持搜索）
     */
    @GetMapping("/list")
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String keyword) {

        Map<String, Object> data = videoAdminService.listVideos(page, size, keyword);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 修改视频（合并标题和封面修改）
     * title 和 coverFile 至少传一个
     */
    @PutMapping("/{id}")
    public ResponseEntity<Map<String, Object>> update(
            @PathVariable Long id,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "coverFile", required = false) MultipartFile coverFile) {

        Video video = videoAdminService.update(id, title, coverFile);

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

- [x] **Step 2: Compile to verify**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile -q
# Expected: BUILD SUCCESS
```

### Task 14: Build backend and verify compilation

- [x] **Step 1: Full Maven compile**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/backend/video-admin-service
mvn compile
# Expected: BUILD SUCCESS
```

- [x] **Step 2: Quick smoke — start the service and test login**

```bash
cd /Users/jch/workspace/project/learning/mini-spread
docker-compose up -d mysql  # ensure MySQL is running
# Wait for MySQL healthy, then:
cd backend/video-admin-service
mvn spring-boot:run &
sleep 15
# Test login API
curl -s -X POST http://localhost:8082/api/admin/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"admin123"}' | python3 -m json.tool
# Expected: {"code":200,"data":{"token":"eyJ..."}}
```

---

### Task 15: Scaffold video-admin-web Vite + React + TypeScript project

**Files:**
- Create: `video-admin-web/` (entire Vite project scaffold)

- [x] **Step 1: Create the Vite project**

```bash
cd /Users/jch/workspace/project/learning/mini-spread
npm create vite@latest video-admin-web -- --template react-ts
```

- [x] **Step 2: Verify scaffold**

```bash
ls /Users/jch/workspace/project/learning/mini-spread/video-admin-web/
# Expected: index.html, package.json, src/, tsconfig.json, vite.config.ts
```

### Task 16: Install frontend dependencies

**Files:**
- Modify: `video-admin-web/package.json` (via npm install)

- [x] **Step 1: Install dependencies**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/video-admin-web
npm install antd axios react-router-dom dayjs @ant-design/icons
```

- [x] **Step 2: Verify installation**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/video-admin-web
ls node_modules/antd/package.json
# Expected: file exists
```

### Task 17: Create types/video.ts

**Files:**
- Create: `video-admin-web/src/types/video.ts`

**Interfaces:**
- Produces: `Video` interface, `VideoPageResponse` interface

- [x] **Step 1: Create the file**

```bash
mkdir -p /Users/jch/workspace/project/learning/mini-spread/video-admin-web/src/types
```

- [x] **Step 2: Write types/video.ts**

```ts
export interface Video {
  id: number;
  title: string;
  coverPath: string;
  coverUrl: string;
  filePath: string;
  videoUrl: string;
  duration: number;
  likeCount: number;
  shareCount: number;
  favCount: number;
  playCount: number;
  status: number; // 1-正常 0-下架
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

### Task 18: Create api/client.ts — Axios instance with JWT interceptor

**Files:**
- Create: `video-admin-web/src/api/client.ts`

**Interfaces:**
- Produces: Axios instance with baseURL, request interceptor (adds Bearer token), response interceptor (handles 401)

- [x] **Step 1: Create the api directory**

```bash
mkdir -p /Users/jch/workspace/project/learning/mini-spread/video-admin-web/src/api
```

- [x] **Step 2: Write api/client.ts**

```ts
import axios from 'axios';
import { message } from 'antd';

const client = axios.create({
  baseURL: '/api',
  timeout: 30000,
});

// 请求拦截器 — 注入 JWT Token
client.interceptors.request.use(
  (config) => {
    const token = localStorage.getItem('token');
    if (token) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    return config;
  },
  (error) => Promise.reject(error)
);

// 响应拦截器 — 统一错误处理
client.interceptors.response.use(
  (response) => {
    return response;
  },
  (error) => {
    if (error.response) {
      const { status, data } = error.response;
      if (status === 401) {
        localStorage.removeItem('token');
        // 不在登录页才跳转
        if (window.location.pathname !== '/login') {
          window.location.href = '/login';
        }
      } else {
        const msg = data?.message || '请求失败';
        message.error(msg);
      }
    } else {
      message.error('网络错误，请检查服务是否启动');
    }
    return Promise.reject(error);
  }
);

export default client;
```

### Task 19: Create api/video.ts — video API functions

**Files:**
- Create: `video-admin-web/src/api/video.ts`

**Interfaces:**
- Consumes: `client` from `./client`, `Video`, `VideoPageResponse` from `../types/video`
- Produces: `login`, `listVideos`, `uploadVideo`, `updateVideo`, `offlineVideo`, `publishVideo`

- [x] **Step 1: Write api/video.ts**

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

// 分页列表 + 搜索
export async function listVideos(
  page: number,
  size: number,
  keyword?: string
): Promise<VideoPageResponse> {
  const res = await client.get('/admin/video/list', {
    params: { page, size, keyword: keyword || undefined },
  });
  return res.data.data;
}

// 上传视频
export async function uploadVideo(
  title: string,
  videoFile: File,
  coverFile: File
): Promise<{ id: number }> {
  const formData = new FormData();
  formData.append('title', title);
  formData.append('videoFile', videoFile);
  formData.append('coverFile', coverFile);

  const res = await client.post('/admin/video/upload', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
  return res.data.data;
}

// 修改视频（标题和/或封面）
export async function updateVideo(
  id: number,
  title?: string,
  coverFile?: File
): Promise<Video> {
  const formData = new FormData();
  if (title) {
    formData.append('title', title);
  }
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
```

### Task 20: Create context/AuthContext.tsx

**Files:**
- Create: `video-admin-web/src/context/AuthContext.tsx`

**Interfaces:**
- Produces: `AuthProvider` component, `useAuth()` hook returning `{ token, isAuthenticated, login, logout }`

- [x] **Step 1: Create the context directory**

```bash
mkdir -p /Users/jch/workspace/project/learning/mini-spread/video-admin-web/src/context
```

- [x] **Step 2: Write AuthContext.tsx**

```tsx
import { createContext, useContext, useState, useCallback, type ReactNode } from 'react';
import { login as loginApi } from '../api/video';

interface AuthState {
  token: string | null;
  isAuthenticated: boolean;
  login: (username: string, password: string) => Promise<void>;
  logout: () => void;
}

const AuthContext = createContext<AuthState | null>(null);

function getStoredToken(): string | null {
  return localStorage.getItem('token');
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(getStoredToken);

  const isAuthenticated = token !== null;

  const login = useCallback(async (username: string, password: string) => {
    const data = await loginApi(username, password);
    localStorage.setItem('token', data.token);
    setToken(data.token);
  }, []);

  const logout = useCallback(() => {
    localStorage.removeItem('token');
    setToken(null);
  }, []);

  return (
    <AuthContext.Provider value={{ token, isAuthenticated, login, logout }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used within AuthProvider');
  }
  return ctx;
}
```

### Task 21: Create components/AuthGuard.tsx

**Files:**
- Create: `video-admin-web/src/components/AuthGuard.tsx`

**Interfaces:**
- Consumes: `useAuth()` from `../context/AuthContext`
- Produces: Route guard — renders `<Outlet />` if authenticated, `<Navigate to="/login" />` otherwise

- [x] **Step 1: Create the components directory**

```bash
mkdir -p /Users/jch/workspace/project/learning/mini-spread/video-admin-web/src/components
```

- [x] **Step 2: Write AuthGuard.tsx**

```tsx
import { Navigate, Outlet } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';

export default function AuthGuard() {
  const { isAuthenticated } = useAuth();

  if (!isAuthenticated) {
    return <Navigate to="/login" replace />;
  }

  return <Outlet />;
}
```

### Task 22: Create components/AppLayout.tsx

**Files:**
- Create: `video-admin-web/src/components/AppLayout.tsx`

**Interfaces:**
- Consumes: `useAuth()` from `../context/AuthContext`, `useNavigate`, `useLocation` from react-router-dom
- Produces: Ant Design Layout with sidebar navigation + header + `<Outlet />`

- [x] **Step 1: Write AppLayout.tsx**

```tsx
import { useState } from 'react';
import { Outlet, useNavigate, useLocation } from 'react-router-dom';
import { Layout, Menu, Button, theme } from 'antd';
import {
  VideoCameraOutlined,
  UploadOutlined,
  LogoutOutlined,
} from '@ant-design/icons';
import { useAuth } from '../context/AuthContext';

const { Header, Sider, Content } = Layout;

export default function AppLayout() {
  const navigate = useNavigate();
  const location = useLocation();
  const { logout } = useAuth();
  const [collapsed, setCollapsed] = useState(false);
  const {
    token: { colorBgContainer, borderRadiusLG },
  } = theme.useToken();

  const menuItems = [
    {
      key: '/videos',
      icon: <VideoCameraOutlined />,
      label: '全部视频',
    },
    {
      key: '/videos/upload',
      icon: <UploadOutlined />,
      label: '上传视频',
    },
  ];

  const selectedKey = location.pathname === '/videos/upload' ? '/videos/upload' : '/videos';

  const handleLogout = () => {
    logout();
    navigate('/login');
  };

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider
        collapsible
        collapsed={collapsed}
        onCollapse={setCollapsed}
        theme="dark"
      >
        <div
          style={{
            height: 48,
            margin: 16,
            color: '#fff',
            fontWeight: 'bold',
            fontSize: collapsed ? 14 : 18,
            textAlign: 'center',
            lineHeight: '48px',
            whiteSpace: 'nowrap',
            overflow: 'hidden',
          }}
        >
          {collapsed ? 'VM' : '视频管理系统'}
        </div>
        <Menu
          theme="dark"
          mode="inline"
          selectedKeys={[selectedKey]}
          items={menuItems}
          onClick={({ key }) => navigate(key)}
        />
      </Sider>
      <Layout>
        <Header
          style={{
            padding: '0 24px',
            background: colorBgContainer,
            display: 'flex',
            justifyContent: 'flex-end',
            alignItems: 'center',
            borderBottom: '1px solid #f0f0f0',
          }}
        >
          <Button
            type="text"
            icon={<LogoutOutlined />}
            onClick={handleLogout}
          >
            退出登录
          </Button>
        </Header>
        <Content
          style={{
            margin: 24,
            padding: 24,
            background: colorBgContainer,
            borderRadius: borderRadiusLG,
          }}
        >
          <Outlet />
        </Content>
      </Layout>
    </Layout>
  );
}
```

### Task 23: Create pages/login/LoginPage.tsx

**Files:**
- Create: `video-admin-web/src/pages/login/LoginPage.tsx`

- [x] **Step 1: Create the directories**

```bash
mkdir -p /Users/jch/workspace/project/learning/mini-spread/video-admin-web/src/pages/login
```

- [x] **Step 2: Write LoginPage.tsx**

```tsx
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Form, Input, Button, Card, Typography, message } from 'antd';
import { UserOutlined, LockOutlined } from '@ant-design/icons';
import { useAuth } from '../../context/AuthContext';

const { Title } = Typography;

export default function LoginPage() {
  const navigate = useNavigate();
  const { login, isAuthenticated } = useAuth();
  const [loading, setLoading] = useState(false);

  // 已登录则直接跳转
  if (isAuthenticated) {
    navigate('/videos', { replace: true });
    return null;
  }

  const onFinish = async (values: { username: string; password: string }) => {
    setLoading(true);
    try {
      await login(values.username, values.password);
      message.success('登录成功');
      navigate('/videos', { replace: true });
    } catch {
      // 错误已在 client.ts 拦截器中处理
    } finally {
      setLoading(false);
    }
  };

  return (
    <div
      style={{
        display: 'flex',
        justifyContent: 'center',
        alignItems: 'center',
        minHeight: '100vh',
        background: '#f0f2f5',
      }}
    >
      <Card style={{ width: 400, boxShadow: '0 2px 8px rgba(0,0,0,0.1)' }}>
        <div style={{ textAlign: 'center', marginBottom: 32 }}>
          <Title level={3} style={{ margin: 0 }}>
            视频管理系统
          </Title>
        </div>
        <Form
          name="login"
          onFinish={onFinish}
          size="large"
          autoComplete="off"
        >
          <Form.Item
            name="username"
            rules={[{ required: true, message: '请输入用户名' }]}
          >
            <Input
              prefix={<UserOutlined />}
              placeholder="用户名"
            />
          </Form.Item>
          <Form.Item
            name="password"
            rules={[{ required: true, message: '请输入密码' }]}
          >
            <Input.Password
              prefix={<LockOutlined />}
              placeholder="密码"
            />
          </Form.Item>
          <Form.Item>
            <Button
              type="primary"
              htmlType="submit"
              loading={loading}
              block
            >
              登录
            </Button>
          </Form.Item>
        </Form>
      </Card>
    </div>
  );
}
```

### Task 24: Create pages/videos/EditVideoModal.tsx

**Files:**
- Create: `video-admin-web/src/pages/videos/EditVideoModal.tsx`

**Interfaces:**
- Consumes: `updateVideo` from `../../api/video`, `Video` from `../../types/video`
- Produces: Modal component with `open`, `video`, `onClose`, `onSuccess` props

- [x] **Step 1: Create the directories**

```bash
mkdir -p /Users/jch/workspace/project/learning/mini-spread/video-admin-web/src/pages/videos
```

- [x] **Step 2: Write EditVideoModal.tsx**

```tsx
import { useState, useEffect } from 'react';
import { Modal, Form, Input, Upload, message } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import type { UploadFile } from 'antd';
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
      form.setFieldsValue({ title: video.title });
      setPreviewUrl(video.coverUrl);
      setCoverFile(null);
    }
  }, [open, video, form]);

  const handleSubmit = async () => {
    if (!video) return;

    // 验证至少有一个改动
    const title = form.getFieldValue('title');
    if (!title?.trim() && !coverFile) {
      message.warning('请至少修改标题或封面');
      return;
    }

    setLoading(true);
    try {
      const changedTitle = title !== video.title ? title : undefined;
      await updateVideo(video.id, changedTitle, coverFile || undefined);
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
        <Form.Item name="title" label="标题">
          <Input placeholder="输入新标题" />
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

### Task 25: Create pages/videos/VideoListPage.tsx

**Files:**
- Create: `video-admin-web/src/pages/videos/VideoListPage.tsx`

**Interfaces:**
- Consumes: `listVideos`, `offlineVideo`, `publishVideo` from `../../api/video`, `EditVideoModal`, `Video` type
- Produces: Full video management page with table, search, pagination, edit modal

- [x] **Step 1: Write VideoListPage.tsx**

```tsx
import { useState, useEffect, useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import { Table, Button, Input, Space, Tag, Image, Modal, message } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { SearchOutlined, PlusOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { listVideos, offlineVideo, publishVideo } from '../../api/video';
import type { Video } from '../../types/video';
import EditVideoModal from './EditVideoModal';

export default function VideoListPage() {
  const navigate = useNavigate();
  const [data, setData] = useState<Video[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [keyword, setKeyword] = useState('');
  const [searchValue, setSearchValue] = useState('');
  const [loading, setLoading] = useState(false);
  const [editModalOpen, setEditModalOpen] = useState(false);
  const [editingVideo, setEditingVideo] = useState<Video | null>(null);

  const fetchData = useCallback(async (p: number, kw: string) => {
    setLoading(true);
    try {
      const res = await listVideos(p, 10, kw || undefined);
      setData(res.records);
      setTotal(res.total);
      setPage(res.page);
    } catch {
      // error handled in interceptor
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    fetchData(1, '');
  }, [fetchData]);

  const handleSearch = () => {
    setKeyword(searchValue);
    fetchData(1, searchValue);
  };

  const handleReset = () => {
    setSearchValue('');
    setKeyword('');
    fetchData(1, '');
  };

  const handlePageChange = (p: number) => {
    fetchData(p, keyword);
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
        fetchData(page, keyword);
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
        fetchData(page, keyword);
      },
    });
  };

  const handleEdit = (video: Video) => {
    setEditingVideo(video);
    setEditModalOpen(true);
  };

  const columns: ColumnsType<Video> = [
    {
      title: 'ID',
      dataIndex: 'id',
      width: 80,
    },
    {
      title: '封面',
      dataIndex: 'coverUrl',
      width: 100,
      render: (url: string) => (
        <Image
          src={url}
          width={80}
          height={60}
          style={{ objectFit: 'cover', borderRadius: 4 }}
          fallback="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII="
        />
      ),
    },
    {
      title: '标题',
      dataIndex: 'title',
      ellipsis: true,
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 80,
      render: (status: number) =>
        status === 1 ? (
          <Tag color="green">已发布</Tag>
        ) : (
          <Tag color="red">已下架</Tag>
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
            placeholder="视频ID/标题..."
            value={searchValue}
            onChange={(e) => setSearchValue(e.target.value)}
            onPressEnter={handleSearch}
            style={{ width: 240 }}
            prefix={<SearchOutlined />}
            allowClear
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
        onSuccess={() => fetchData(page, keyword)}
      />
    </div>
  );
}
```

### Task 26: Create pages/upload/UploadPage.tsx

**Files:**
- Create: `video-admin-web/src/pages/upload/UploadPage.tsx`

- [x] **Step 1: Create the directories**

```bash
mkdir -p /Users/jch/workspace/project/learning/mini-spread/video-admin-web/src/pages/upload
```

- [x] **Step 2: Write UploadPage.tsx**

```tsx
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Form, Input, Upload, Button, message, Card } from 'antd';
import { UploadOutlined } from '@ant-design/icons';
import type { UploadFile } from 'antd';
import { uploadVideo } from '../../api/video';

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
    return false; // 阻止自动上传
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

    setLoading(true);
    try {
      await uploadVideo(title.trim(), videoFile, coverFile);
      message.success('上传成功');
      navigate('/videos');
    } catch {
      // error handled in interceptor
    } finally {
      setLoading(false);
    }
  };

  return (
    <Card title="上传视频" style={{ maxWidth: 600 }}>
      <Form form={form} layout="vertical" onFinish={handleSubmit}>
        <Form.Item
          name="title"
          label="标题"
          rules={[{ required: true, message: '请输入视频标题' }]}
        >
          <Input placeholder="输入视频标题" />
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
            上传
          </Button>
        </Form.Item>
      </Form>
    </Card>
  );
}
```

### Task 27: Create App.tsx and main.tsx

**Files:**
- Modify: `video-admin-web/src/App.tsx`
- Modify: `video-admin-web/src/main.tsx`

- [x] **Step 1: Write App.tsx**

Replace the file with:

```tsx
import { BrowserRouter, Routes, Route, Navigate } from 'react-router-dom';
import { ConfigProvider } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { AuthProvider } from './context/AuthContext';
import AuthGuard from './components/AuthGuard';
import AppLayout from './components/AppLayout';
import LoginPage from './pages/login/LoginPage';
import VideoListPage from './pages/videos/VideoListPage';
import UploadPage from './pages/upload/UploadPage';

export default function App() {
  return (
    <ConfigProvider locale={zhCN}>
      <AuthProvider>
        <BrowserRouter>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route element={<AuthGuard />}>
              <Route element={<AppLayout />}>
                <Route path="/" element={<Navigate to="/videos" replace />} />
                <Route path="/videos" element={<VideoListPage />} />
                <Route path="/videos/upload" element={<UploadPage />} />
              </Route>
            </Route>
          </Routes>
        </BrowserRouter>
      </AuthProvider>
    </ConfigProvider>
  );
}
```

- [x] **Step 2: Write main.tsx**

Replace the file with:

```tsx
import React from 'react';
import ReactDOM from 'react-dom/client';
import App from './App';

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>
);
```

### Task 28: Configure vite.config.ts — proxy to backend

**Files:**
- Modify: `video-admin-web/vite.config.ts`

- [x] **Step 1: Replace vite.config.ts**

```ts
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8082',
        changeOrigin: true,
      },
      '/uploads': {
        target: 'http://localhost:8082',
        changeOrigin: true,
      },
    },
  },
});
```

### Task 29: Clean up Vite scaffold files

- [x] **Step 1: Remove default scaffold files that are no longer needed**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/video-admin-web
rm -f src/App.css src/index.css
```

- [x] **Step 2: Update index.html title**

Read `video-admin-web/index.html` and change the `<title>` to:

```html
<title>视频管理系统</title>
```

### Task 30: TypeScript compile check

- [x] **Step 1: Run TypeScript type check**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/video-admin-web
npx tsc --noEmit
# Expected: No errors
```

### Task 31: Vite build check

- [x] **Step 1: Run Vite build**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/video-admin-web
npm run build
# Expected: Build succeeds, dist/ created
```

### Task 32: End-to-end verification

- [x] **Step 1: Start backend services**

```bash
cd /Users/jch/workspace/project/learning/mini-spread
docker-compose up -d mysql
# Wait for MySQL healthy (~30s)
cd backend/video-admin-service
mvn spring-boot:run -q &
# Wait for startup (~15s)
```

- [x] **Step 2: Test login API**

```bash
curl -s -X POST http://localhost:8082/api/admin/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"admin123"}'
# Expected: {"code":200,"data":{"token":"eyJ..."}}
```

- [x] **Step 3: Test list API with auth**

```bash
TOKEN=$(curl -s -X POST http://localhost:8082/api/admin/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"admin123"}' | python3 -c "import sys,json;print(json.load(sys.stdin)['data']['token'])")

curl -s http://localhost:8082/api/admin/video/list?page=1\&size=10 \
  -H "Authorization: Bearer $TOKEN"
# Expected: {"code":200,"data":{"records":[...],"total":...,"page":1,"size":10}}
```

- [x] **Step 4: Test unauthorized access**

```bash
curl -s http://localhost:8082/api/admin/video/list?page=1\&size=10
# Expected: {"code":401,"message":"未登录或Token缺失"}
```

- [x] **Step 5: Start frontend dev server**

```bash
cd /Users/jch/workspace/project/learning/mini-spread/video-admin-web
npm run dev &
sleep 3
```

- [x] **Step 6: Verify frontend serves**

```bash
curl -s http://localhost:5173 | head -20
# Expected: HTML of the index page
```

- [x] **Step 7: Manual browser verification**

Open `http://localhost:5173` in a browser:
1. Should redirect to `/login`
2. Login with admin/admin123 → should go to `/videos`
3. Click "上传视频" → upload page
4. Upload a video → should appear in list
5. Search by ID or title
6. Edit a video's title
7. Publish/offline toggle
8. Logout → should redirect to `/login`
