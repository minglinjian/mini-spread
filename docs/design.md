# mini-spread — 技术方案

## 项目概述

一个类抖音短视频流的微信小程序 + PC Web 视频管理后台学习项目。

- **微信小程序端（wechat-app）**：用户以全屏滑动方式浏览视频流，支持播放、点赞、收藏、分享，所有行为上报日志。
- **管理后台（video-admin-web）**：管理员在 PC Web 端管理视频，支持上传、编辑、发布/下架、分页列表、ID/标题搜索、状态过滤，JWT 认证登录。

前后端分离，后端拆分为 4 个独立微服务，服务间无直接 REST 调用。

---

## 技术选型

| 层级 | 技术 | 说明 |
|------|------|------|
| 前端（小程序） | 微信小程序原生 | 性能最优，API 最全 |
| 前端（管理后台） | React 19 + TypeScript + Vite | Ant Design 6 组件库 |
| 后端框架 | Spring Boot 3.x | 4 个独立应用 |
| ORM | MyBatis-Plus | 简化单表 CRUD |
| 数据库 | MySQL 8.x（共享） | 用户、视频、日志存储 |
| 缓存 | Redis | 热门视频缓存（推荐服务定时任务写入） |
| 定时任务 | Spring `@Scheduled` | 推荐服务定时聚合日志 → 更新计数 → 写 Redis |
| 服务调用 | 无 | 4 个服务完全独立，不互调 |
| 文件存储 | 本地文件系统 | 视频/封面存放管理服务 `uploads/` |
| 认证（管理端）| JWT (jjwt 0.12) | 后台登录鉴权，拦截器校验 Bearer Token |
| HTTP 客户端（管理端）| Axios | 拦截器统一注入 JWT |
| 构建 | Maven / Vite | 后端 Maven，前端 Vite |

---

## 服务拆分

```
┌─────────────────────────────────────────────────────────────────┐
│                   微信小程序前端 (wechat-app)                      │
│                   PC 管理后台 (video-admin-web)                   │
└──┬──────────┬──────────────────┬──────────────────┬─────────────┘
   │ :8081    │ :8082            │ :8083            │ :8084
   ▼          ▼                  ▼                  ▼
┌───────┐ ┌──────────┐ ┌──────────────┐ ┌──────────┐
│ 用户   │ │ 视频管理  │ │  视频推荐     │ │ 日志服务  │
│ 服务   │ │ 服务      │ │  服务        │ │          │
│:8081  │ │:8082      │ │  :8083       │ │:8084     │
└───┬───┘ └─────┬─────┘ └──────┬───────┘ └────┬─────┘
    │            │              │               │
    └────────────┼──────────────┼───────────────┘
                 ▼              ▼
            ┌────────────────────────┐
            │        MySQL           │  (共享数据库)
            └────────────────────────┘

推荐服务内部:
  @Scheduled 定时任务 ──► 聚合 t_video_action_log
                       ──► 更新 t_video 计数
                       ──► 写入 Redis video:popular
```

> **关键设计：4 个服务之间无任何 REST 调用。** 日志服务只负责写日志，计数和热门排行由推荐服务的定时任务通过 SQL 聚合实现。

### 各服务职责

| 服务 | 端口 | 职责 | 拥有数据表 |
|------|------|------|-----------|
| **用户服务** | 8081 | 用户登录、注册、新用户判断 | `t_user` |
| **视频管理服务** | 8082 | 上传、下架、发布、修改、分页列表搜索、JWT 登录认证、静态文件服务 | `t_video` |
| **视频推荐服务** | 8083 | 推荐列表、热门视频、历史过滤（Redis）、Redis 缓存、定时聚合计数 | — |
| **日志服务** | 8084 | 行为日志接收、异步写入（纯上报，不计数不统计） | `t_login_log`, `t_refresh_log`, `t_video_action_log` |

---

## 项目结构

```
mini-spread/
├── backend/
│   ├── user-service/               # 用户服务 (8081)
│   │   ├── pom.xml
│   │   └── src/main/java/com/minispread/user/
│   │       ├── UserServiceApplication.java
│   │       ├── controller/UserController.java
│   │       ├── service/UserService.java + impl/
│   │       ├── mapper/UserMapper.java
│   │       ├── entity/User.java
│   │       └── dto/LoginRequest.java, LoginResponse.java
│   │
│   ├── video-admin-service/        # 视频管理服务 (8082)
│   │   ├── pom.xml
│   │   └── src/main/java/com/minispread/admin/
│   │       ├── AdminServiceApplication.java
│   │       ├── controller/
│   │       │   ├── VideoAdminController.java  # 视频 CRUD + 列表 + 发布/下架
│   │       │   └── AuthController.java        # 管理员登录
│   │       ├── service/VideoAdminService.java + impl/
│   │       ├── mapper/VideoMapper.java        # 分页搜索 + ID/标题/状态过滤
│   │       ├── entity/Video.java
│   │       ├── config/
│   │       │   ├── WebMvcConfig.java          # 静态资源映射 + 拦截器注册
│   │       │   ├── JwtUtil.java               # JWT 工具类
│   │       │   └── JwtAuthInterceptor.java    # JWT 拦截器
│   │       ├── storage/FileStorageService.java
│   │       └── dto/
│   │
│   ├── video-recommend-service/     # 视频推荐服务 (8083)
│   │   ├── pom.xml
│   │   └── src/main/java/com/minispread/recommend/
│   │       ├── RecommendServiceApplication.java
│   │       ├── controller/RecommendController.java
│   │       ├── service/RecommendService.java + impl/
│   │       ├── mapper/VideoMapper.java
│   │       ├── entity/Video.java
│   │       ├── cache/VideoCache.java
│   │       ├── config/RedisConfig.java
│   │       ├── schedule/CountAggregateJob.java
│   │       └── dto/VideoVO.java
│   │
│   ├── log-service/                # 日志服务 (8084)
│   │   └── ...
│   │
│   └── data/
│       └── schema.sql              # 共享建表 SQL
│
├── frontends/
│   ├── wechat-app/                 # 微信小程序
│   │   ├── app.js / app.json / app.wxss
│   │   ├── config.js               # 4 个服务地址
│   │   ├── pages/index/            # 视频流首页
│   │   ├── components/
│   │   │   ├── video-card/
│   │   │   └── action-bar/
│   │   └── utils/
│   │       ├── api.js              # 多服务请求封装
│   │       └── reporter.js         # 日志上报封装
│   │
│   └── video-admin-web/           # PC 管理后台
│       ├── package.json
│       ├── vite.config.ts          # 代理 /api → :8082
│       ├── src/
│       │   ├── main.tsx
│       │   ├── App.tsx             # 路由配置
│       │   ├── api/
│       │   │   ├── client.ts       # Axios + JWT 拦截器
│       │   │   └── video.ts        # 视频管理 API
│       │   ├── context/
│       │   │   └── AuthContext.tsx  # 登录态管理
│       │   ├── components/
│       │   │   ├── AppLayout.tsx    # 侧边栏 + 顶栏
│       │   │   └── AuthGuard.tsx    # 路由守卫
│       │   ├── pages/
│       │   │   ├── login/LoginPage.tsx
│       │   │   ├── videos/
│       │   │   │   ├── VideoListPage.tsx   # 列表 + 搜索 + 过滤
│       │   │   │   └── EditVideoModal.tsx  # 编辑弹窗
│       │   │   └── upload/UploadPage.tsx
│       │   └── types/video.ts
│
├── docs/
│   ├── design.md                   # 本文档（项目总设计）
│   └── superpowers/specs/
│       ├── 2026-07-03-v1-design.md         # 原始设计（v1 快照）
│       └── 2026-07-24-video-admin-web-design.md  # 管理后台详细设计
│
└── docker-compose.yml
```

---

## 数据库设计（共享 MySQL）

### 用户表 `t_user` — 用户服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| open_id | VARCHAR(64) UNIQUE | 微信 openId（学习项目模拟生成） |
| nick_name | VARCHAR(64) | 昵称 |
| avatar_url | VARCHAR(512) | 头像 |
| created_at | DATETIME | 创建时间 |

### 视频表 `t_video` — 视频管理服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| title | VARCHAR(128) | 标题 |
| cover_path | VARCHAR(512) | 封面图本地路径 |
| file_path | VARCHAR(512) | 视频文件本地路径 |
| duration | INT DEFAULT 0 | 时长（秒） |
| like_count | INT DEFAULT 0 | 点赞数（定时任务聚合） |
| share_count | INT DEFAULT 0 | 分享数（定时任务聚合） |
| fav_count | INT DEFAULT 0 | 收藏数（定时任务聚合） |
| play_count | INT DEFAULT 0 | 播放数（定时任务聚合） |
| status | TINYINT DEFAULT 1 | 1-已发布 0-已下架 |
| created_at | DATETIME | 创建时间 |
| updated_at | DATETIME | 最后更新时间 |

### 用户下发历史 — 视频推荐服务管理（Redis）

| Key | 类型 | TTL | 说明 |
|------|------|------|------|
| `user:history:{userId}` | Set | 86400s (24h) | 存储已下发视频 ID |

- `SADD user:history:{userId} {videoId}` — 下发时写入
- `SMEMBERS user:history:{userId}` — 获取已下发集合（用于过滤）
- `EXPIRE user:history:{userId} 86400` — 每次写入续期 TTL
- 24 小时后自动过期，同一用户不会永远看不到同一视频

### 用户登录日志表 `t_login_log` — 日志服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| user_id | BIGINT | 用户 |
| created_at | DATETIME | 登录时间 |

索引：`idx_user_time (user_id, created_at)`

### 用户下拉日志表 `t_refresh_log` — 日志服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| user_id | BIGINT | 用户 |
| created_at | DATETIME | 下拉时间 |

索引：`idx_user_time (user_id, created_at)`

### 视频行为日志表 `t_video_action_log` — 日志服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| user_id | BIGINT | 用户 |
| video_id | BIGINT | 视频 |
| action | VARCHAR(32) | exposure / play / like / share / fav / click |
| created_at | DATETIME | 上报时间 |

索引：`idx_video_action_time (video_id, action, created_at)` — 供定时聚合任务使用

---

## API 接口设计

### 一、用户服务 (localhost:8081)

#### 1. 用户登录/注册
```
POST /api/user/login
```
请求：`{ "code": "wx_login_code" }`
响应：
```json
{
  "code": 200,
  "data": {
    "userId": 1,
    "openId": "mock_abc123",
    "isNew": true
  }
}
```
逻辑：接收微信 code，模拟解析为 openId，查 `t_user`。新用户自动注册入库，已有用户直接返回。

---

### 二、视频管理服务 (localhost:8082)

#### 2. 管理员登录
```
POST /api/admin/login
Content-Type: application/json

请求: { "username": "admin", "password": "admin123" }

成功响应:
{ "code": 200, "data": { "token": "eyJhbGciOiJIUzI1NiJ9..." } }

失败响应:
{ "code": 401, "message": "用户名或密码错误" }
```
- 用户名/密码从 `application.yml` 读取，单账号配置
- 登录成功生成 JWT token，有效期 24h
- 后续所有 `/api/admin/**` 请求（除 `/api/admin/login`）需携带 `Authorization: Bearer <token>`

#### 3. 上传视频
```
POST /api/admin/video/upload
```
请求：`multipart/form-data`，字段 `title` + `videoFile` + `coverFile`
响应：`{ "code": 200, "data": { "id": 1 } }`
逻辑：保存文件到 `uploads/videos/` 和 `uploads/covers/`，写入 `t_video`，status 默认 1（已发布）。

#### 4. 视频分页列表 + 搜索 + 状态过滤
```
GET /api/admin/video/list?page=1&size=10&id=1&title=关键词&status=1

参数:
  page   - 页码，从 1 开始（默认 1）
  size   - 每页条数（默认 10）
  id     - 视频 ID 精确匹配（可选）
  title  - 标题模糊搜索（可选）
  status - 状态过滤：不传=全部, 0=已下架, 1=已发布（可选）

id 和 title 可单独或组合使用。
按 created_at DESC 排序。
```

响应：
```json
{
  "code": 200,
  "data": {
    "records": [
      {
        "id": 1, "title": "视频标题",
        "coverPath": "covers/uuid.jpg",
        "coverUrl": "http://localhost:8082/uploads/covers/uuid.jpg",
        "filePath": "videos/uuid.mp4",
        "videoUrl": "http://localhost:8082/uploads/videos/uuid.mp4",
        "duration": 30,
        "likeCount": 100, "shareCount": 50,
        "favCount": 30, "playCount": 1000,
        "status": 1,
        "createdAt": "2026-07-24T14:30:05",
        "updatedAt": "2026-07-24T15:10:22"
      }
    ],
    "total": 100, "page": 1, "size": 10
  }
}
```
- `coverUrl` 和 `videoUrl` 由服务端拼接完整 URL
- 返回 `records` 包含 Video 全部字段

#### 5. 修改视频信息
```
PUT /api/admin/video/{id}
Content-Type: multipart/form-data

请求:
  title     - 新标题（可选）
  coverFile - 新封面文件（可选）

要求: title 和 coverFile 至少传一个

响应: { "code": 200, "data": { "id": 1, "title": "新标题" } }
```

#### 6. 发布视频
```
POST /api/admin/video/{id}/publish
```
逻辑：`UPDATE t_video SET status = 1 WHERE id = ?`，同时更新 `updated_at`。

#### 7. 下架视频
```
POST /api/admin/video/{id}/offline
```
逻辑：`UPDATE t_video SET status = 0 WHERE id = ?`，同时更新 `updated_at`。

#### 8. 静态文件服务
`GET /uploads/**` → 映射本地 `./uploads/` 目录，无需认证。

### JWT 认证流程

```
请求 → JwtAuthInterceptor.preHandle()
  ├─ 路径匹配 /api/admin/login → 放行
  ├─ 路径匹配 /uploads/**      → 放行（静态资源，不走拦截器）
  ├─ Header 无 Authorization   → 401
  ├─ Token 过期或无效           → 401
  └─ Token 有效                → 放行
```

### 认证范围

| 接口 | 需认证 | 说明 |
|------|--------|------|
| `POST /api/admin/login` | 否 | 登录接口 |
| `GET /uploads/**` | 否 | 静态文件 |
| 其他 `/api/admin/**` | 是 | 需 Authorization Header |
| `/api/user/**`、`/api/video/**`、`/api/log/**` | 否 | 小程序接口不受影响 |

---

### 三、视频推荐服务 (localhost:8083)

#### 9. 获取推荐视频列表（核心接口）
```
GET /api/video/recommend?userId=1&page=1&size=10
```
响应：
```json
{
  "code": 200,
  "data": {
    "list": [{
      "id": 1, "title": "视频标题",
      "coverUrl": "http://localhost:8082/uploads/covers/1.jpg",
      "videoUrl": "http://localhost:8082/uploads/videos/1.mp4",
      "duration": 30,
      "likeCount": 100, "shareCount": 50,
      "favCount": 30, "playCount": 1000
    }],
    "page": 1, "size": 10, "hasMore": true
  }
}
```
逻辑：
1. `SMEMBERS user:history:{userId}` 从 Redis 获取已下发视频 ID 集合
2. `SELECT * FROM t_video WHERE id NOT IN (...) AND status = 1 ORDER BY play_count DESC LIMIT ?,?`
3. `SADD user:history:{userId} {videoIds}` + `EXPIRE` 续期
4. 路径转为完整 URL 返回

#### 10. 热门视频
```
GET /api/video/popular?size=10
```
逻辑：读 Redis `ZREVRANGE video:popular` → 降级 MySQL `ORDER BY play_count DESC`

---

### 四、日志服务 (localhost:8084)

#### 11. 上报行为日志
```
POST /api/log/action
```
请求：
```json
{
  "userId": 1,
  "videoId": 1,
  "action": "play"
}
```
响应：`{ "code": 200 }`

逻辑：
- 根据 action 分流：
  - `login` → 写入 `t_login_log`
  - `refresh` → 写入 `t_refresh_log`
  - 其余 → 写入 `t_video_action_log`（含 videoId）
- `@Async` 异步写入。**仅写日志，不做任何计数或统计。**

---

## 各服务详细设计

### 1. 用户服务 (8081)

```
UserController
  POST /api/user/login
    → UserService.login(code)
      → openId = "mock_" + code 的哈希
      → userMapper.selectOne(openId)
      → null? → new User(openId) → insert → isNew=true
      → return LoginResponse(userId, openId, isNew)
```

### 2. 视频管理服务 (8082)

```
AuthController
  POST /api/admin/login
    → 校验 username/password（从 yml 读取）
    → JwtUtil.generateToken(username)
    → return { token }

VideoAdminController
  POST   /api/admin/video/upload
    → 接收 multipart: title, videoFile, coverFile
    → FileStorageService.save → filePath, coverPath
    → videoMapper.insert(Video) [status=1]

  GET    /api/admin/video/list
    → 接收 page, size, id, title, status
    → videoMapper.selectPageWithSearch(id, title, status, offset, size)
    → videoMapper.countWithSearch(id, title, status)
    → 组装 coverUrl/videoUrl → 返回分页结果

  PUT    /api/admin/video/{id}
    → 接收 title, coverFile（均可选，至少一个）
    → videoMapper.updateById(Video)

  POST   /api/admin/video/{id}/publish
    → video.setStatus(1), video.setUpdatedAt(now)
    → videoMapper.updateById(video)

  POST   /api/admin/video/{id}/offline
    → video.setStatus(0), video.setUpdatedAt(now)
    → videoMapper.updateById(video)
```

**VideoMapper 核心查询：**

```java
// 分页搜索 — ID 精确匹配 + 标题模糊搜索 + 状态过滤
@Select("<script>" +
    "SELECT * FROM t_video <where>" +
    "  <if test='id != null'> AND id = #{id} </if>" +
    "  <if test='title != null and title != \"\"'>" +
    "    AND title LIKE CONCAT('%', #{title}, '%') </if>" +
    "  <if test='status != null'> AND status = #{status} </if>" +
    "</where> ORDER BY created_at DESC " +
    "LIMIT #{offset}, #{size} </script>")
List<Video> selectPageWithSearch(
    @Param("id") Long id,
    @Param("title") String title,
    @Param("status") Integer status,
    @Param("offset") long offset,
    @Param("size") long size);

// 同样条件的 COUNT 查询
long countWithSearch(
    @Param("id") Long id,
    @Param("title") String title,
    @Param("status") Integer status);
```

**管理端新增文件：**

| 文件 | 说明 |
|------|------|
| `config/JwtUtil.java` | JWT 生成、校验、解析工具类 |
| `config/JwtAuthInterceptor.java` | 拦截器：校验 `Authorization: Bearer <token>` |
| `config/WebMvcConfig.java` | 修改：注册拦截器，放行 `/api/admin/login` |
| `controller/AuthController.java` | `POST /api/admin/login` |
| `dto/AdminLoginRequest.java` | 登录请求体 |
| `dto/AdminLoginResponse.java` | 登录响应体 |

```java
// WebMvcConfig — 静态资源映射
registry.addResourceHandler("/uploads/**")
        .addResourceLocations("file:./uploads/");
```

### 3. 视频推荐服务 (8083)

```
RecommendController
  GET /api/video/recommend
    → recommendService.getRecommend(userId, page, size)
      → seenIds = redisTemplate.opsForSet().members("user:history:" + userId)
      → videos = videoMapper.selectExcluding(seenIds, page, size)
      → redisTemplate.opsForSet().add("user:history:" + userId, videoIds)
      → redisTemplate.expire("user:history:" + userId, 24, TimeUnit.HOURS)
      → return videos → VideoVO 列表

  GET /api/video/popular
    → videoCache.getPopularVideos(size)
      → try Redis ZREVRANGE video:popular
      → catch → MySQL ORDER BY play_count DESC
```

**定时聚合任务：**

```java
@Component
public class CountAggregateJob {

    @Scheduled(fixedDelay = 300_000)  // 每 5 分钟
    public void aggregate() {
        // 1. 从 t_video_action_log 聚合各 action 计数（增量）
        // 2. 批量更新 t_video 的 like/share/fav/play_count
        // 3. 按 play_count 重算 Redis sorted set
    }
}
```

> 计数是最终一致性的，定时任务周期内会有延迟，适合学习项目。

### 4. 日志服务 (8084)

```
LogController
  POST /api/log/action
    → logService.process(userId, videoId, action)
      → 根据 action 类型路由到不同表:
        action = "login"  → loginLogMapper.insert(userId)
        action = "refresh" → refreshLogMapper.insert(userId)
        其他               → videoActionLogMapper.insert(userId, videoId, action)
```

```java
@Async
public void process(Long userId, Long videoId, String action) {
    switch (action) {
        case "login"   → loginLogMapper.insert(new LoginLog(userId));
        case "refresh" → refreshLogMapper.insert(new RefreshLog(userId));
        default        → videoActionLogMapper.insert(new VideoActionLog(userId, videoId, action));
    }
}
```

> 日志服务不包含任何 RestTemplate 或跨服务调用代码。

---

## 管理后台前端设计 (video-admin-web)

### 技术栈

| 项 | 选择 |
|------|------|
| 框架 | React 19 + TypeScript |
| 构建 | Vite 8 |
| UI | Ant Design 6 |
| 路由 | React Router 7 |
| HTTP | Axios（拦截器注入 JWT） |
| 状态 | React Context（登录态） |
| 时间 | dayjs |

### 路由设计

| 路径 | 组件 | 认证 | 说明 |
|------|------|------|------|
| `/login` | LoginPage | 否 | 登录页 |
| `/` | — | 是 | 重定向到 `/videos` |
| `/videos` | VideoListPage | 是 | 视频列表（默认首页） |
| `/videos/upload` | UploadPage | 是 | 上传视频 |

### 视频列表页 (VideoListPage)

```
┌─────────────────────────────────────────────────────────────────────────┐
│ 视频管理                                                                │
│                                                                         │
│ [视频ID] [标题...] [全部状态▾] [搜索] [重置]           [+ 上传视频]     │
│                                                                         │
│ ┌─────────────────────────────────────────────────────────────────────┐ │
│ │ ID │ 标题 │ 封面(▶) │ 状态   │ 上传时间           │ 编辑时间           │ 操作   │
│ ├─────────────────────────────────────────────────────────────────────┤ │
│ │ 1  │ xxx  │ [▶封面] │ 已发布 │ 2026-07-24 14:30   │ 2026-07-24 15:10  │ [编辑] [下架] │
│ │ 2  │ yyy  │ [▶封面] │ 已下架 │ 2026-07-23 09:12   │ 2026-07-23 09:12  │ [编辑] [发布] │
│ └─────────────────────────────────────────────────────────────────────┘ │
│                          < 1  2  3  ...  10 >                           │
└─────────────────────────────────────────────────────────────────────────┘
```

**列定义（8 列）：**

| 列名 | 字段 | 宽度 | 说明 |
|------|------|------|------|
| ID | `id` | 80px | 纯数字 |
| 标题 | `title` | 200px | 文本省略 |
| 封面 | `coverUrl` | 120px | 缩略图 80x60，叠加 ▶ 图标，点击弹出 Modal 播放视频 |
| 状态 | `status` | 80px | `<Tag>` 已发布/已下架 |
| 上传时间 | `createdAt` | 180px | `YYYY-MM-DD HH:mm:ss` |
| 最后编辑时间 | `updatedAt` | 180px | `YYYY-MM-DD HH:mm:ss` |
| 操作 | — | 180px | 编辑 + 发布/下架按钮 |

**搜索栏（3 个过滤条件，均发送到后端）：**

| 控件 | 参数 | 说明 |
|------|------|------|
| Input（视频ID） | `id` | 纯数字，后端精确匹配 |
| Input（标题） | `title` | 文本，后端 LIKE 模糊匹配 |
| Select（状态） | `status` | 全部/已发布(1)/已下架(0) |

**交互逻辑：**
- 初始加载 `GET /api/admin/video/list?page=1&size=10`，按 `createdAt` 倒排
- 搜索/过滤：重置页码为 1，带参数请求后端
- 重置：清空所有搜索条件，重新加载
- 点击 `[编辑]` → EditVideoModal 弹窗（修改标题/封面）
- 点击 `[下架/发布]` → Modal.confirm → API 调用 → 刷新
- 点击封面 → Modal 弹出 `<video>` 播放器
- 点击 `[+ 上传视频]` → 跳转上传页
- Token 过期 → Axios 响应拦截器 401 → 清除 token → 跳转 `/login`

### Vite 代理配置

```ts
export default defineConfig({
  server: {
    port: 5173,
    proxy: {
      '/api':     { target: 'http://localhost:8082', changeOrigin: true },
      '/uploads': { target: 'http://localhost:8082', changeOrigin: true },
    },
  },
})
```

---

## 微信小程序前端设计 (wechat-app)

### config.js

```js
module.exports = {
  userServiceUrl:      'http://localhost:8081',
  adminServiceUrl:     'http://localhost:8082',
  recommendServiceUrl: 'http://localhost:8083',
  logServiceUrl:       'http://localhost:8084'
}
```

### utils/api.js

多服务请求封装，通过 `call(service, method, path, data)` 统一调用。

### utils/reporter.js

```js
function report(userId, videoId, action) {
  // login/refresh 与视频无关，videoId 传 null
  api.callLog('POST', '/api/log/action', { userId, videoId: videoId || 0, action })
}
```

### 页面 & 组件

| 文件 | 职责 |
|------|------|
| `pages/index` | swiper 纵向视频流，下拉刷新，触底加载，切换时上报曝光 |
| `components/video-card` | `<video>` 播放、封面切换、进度条 |
| `components/action-bar` | 点赞/收藏/分享 按钮 + 上报 |

### 核心交互的 API 调用映射

| 操作 | 调用 |
|------|------|
| 登录 | `callUser('POST', '/api/user/login', {code})` + `reporter.report(userId, null, 'login')` |
| 加载推荐视频流 | `callRecommend('GET', '/api/video/recommend?userId=...')` |
| 滑动曝光 | `reporter.report(userId, videoId, 'exposure')` |
| 下拉刷新 | `reporter.report(userId, null, 'refresh')` |
| 点赞/收藏/分享/播放 | `reporter.report(userId, videoId, action)` |

---

## 核心数据流

```
1. 小程序启动
   wx.login → 用户服务 :8081 POST /api/user/login
     → 新用户 INSERT t_user → 返回 userId + isNew

2. 进入首页
   视频推荐服务 :8083 GET /api/video/recommend
     → Redis SMEMBERS user:history:{userId} → 已下发视频ID
     → SELECT t_video WHERE id NOT IN (...) AND status=1
     → Redis SADD user:history:{userId} + EXPIRE 24h
     → 返回列表（视频URL指向管理服务 :8082）

3. 用户行为上报
   日志服务 :8084 POST /api/log/action
     → action="login"  → INSERT t_login_log
     → action="refresh" → INSERT t_refresh_log
     → 其他(action+videoId) → INSERT t_video_action_log

4. 管理员登录
   管理后台 → :8082 POST /api/admin/login → 返回 JWT token
     → 前端存储 token → 后续请求携带 Bearer token

5. 视频管理
   管理后台 → :8082 GET /api/admin/video/list (id/title/status)
     → 渲染列表 + 分页
   管理后台 → :8082 POST /api/admin/video/upload → 上传
   管理后台 → :8082 PUT /api/admin/video/{id} → 编辑
   管理后台 → :8082 POST /api/admin/video/{id}/publish|offline → 发布/下架

6. 定时聚合（推荐服务内部）
   @Scheduled 每 5 分钟
     → SELECT t_video_action_log 增量聚合
     → UPDATE t_video 各计数
     → Redis ZADD video:popular

7. 热门视频查询
   视频推荐服务 :8083 GET /api/video/popular
     → Redis ZREVRANGE video:popular → 降级 MySQL
```

---

## 服务间关系总结

```
┌──────────┐     ┌──────────┐     ┌──────────┐     ┌──────────┐
│ 用户服务  │     │ 管理服务  │     │ 推荐服务  │     │ 日志服务  │
│  :8081   │     │  :8082   │     │  :8083   │     │  :8084   │
└──────────┘     └──────────┘     └──────────┘     └──────────┘
     │                │                │                │
     └────────────────┴────────────────┴────────────────┘
                              │
                       共享 MySQL
                       (各管各表)

无跨服务 REST 调用。
唯一定时任务：推荐服务 @Scheduled 聚合日志 → 更新计数 → 写 Redis。
```

---

## 实现顺序

| 步骤 | 范围 | 内容 |
|------|------|------|
| 1 | 数据库 | 共享 `schema.sql` 建表 |
| 2 | 用户服务 | 实体、Mapper、login 接口 |
| 3 | 视频管理服务 | 实体、Mapper、upload/update/offline、文件服务、JWT 认证 |
| 4 | 视频管理服务 | 分页列表搜索（id/title/status）、publish、合并 update |
| 5 | 视频推荐服务 | 实体、Mapper、recommend/popular、Redis 用户历史+缓存、定时聚合 |
| 6 | 日志服务 | 三表实体/Mapper、action 接口、路由写库 |
| 7 | 微信小程序 | 项目骨架、config.js、index + video-card + action-bar |
| 8 | 管理后台 | Vite + React 项目骨架、路由、AuthContext、Axios 拦截器 |
| 9 | 管理后台 | LoginPage、VideoListPage + EditVideoModal、UploadPage |
| 10 | 联调 | 四服务启动 + 两前端，完整流程测试 |

---

## 边界与约束

| 项 | 说明 |
|------|------|
| 服务独立 | 4 个服务无互调，各自启动不依赖其他服务 |
| 共享数据库 | 4 个服务连同一 MySQL，各管各表，推荐服务只读 t_video |
| 计数最终一致 | 由推荐服务定时任务聚合 t_video_action_log，有 5 分钟延迟 |
| Redis 降级 | 推荐服务 Redis 异常时自动降级 MySQL |
| 日志异步 | `@EnableAsync` + `@Async`，不阻塞前端响应 |
| 静态文件 | 视频/封面由管理服务 8082 提供 |
| 端口 | 8081/8082/8083/8084 |
| 管理端认证 | 单账号（yml 配置），JWT 24h 过期，localStorage 存储 |
| 认证范围 | 仅 `/api/admin/**` 需 JWT；`/uploads/**`、小程序接口不受影响 |
| 文件大小 | 视频 ≤ 100MB，封面 ≤ 5MB |
| 分页限制 | 默认每页 10 条 |
| 已有接口兼容 | 微信小程序调用的接口不变，仅新增/增强管理端接口 |
