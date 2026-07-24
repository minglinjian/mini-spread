# 微信小程序视频流 — 技术方案

## 项目概述

一个类抖音短视频流的微信小程序学习项目。用户进入后以全屏滑动方式浏览视频流，支持播放、点赞、收藏、分享操作，所有用户行为上报日志。前后端分离，后端拆分为 4 个独立微服务，服务间无直接 REST 调用。

---

## 技术选型

| 层级 | 技术 | 说明 |
|------|------|------|
| 前端 | 微信小程序原生 | 性能最优，API 最全 |
| 后端框架 | Spring Boot 3.x | 4 个独立应用 |
| ORM | MyBatis-Plus | 简化单表 CRUD |
| 数据库 | MySQL 8.x（共享） | 用户、视频、日志存储 |
| 缓存 | Redis | 热门视频缓存（推荐服务定时任务写入） |
| 定时任务 | Spring `@Scheduled` | 推荐服务定时聚合日志 → 更新计数 → 写 Redis |
| 服务调用 | 无 | 4 个服务完全独立，不互调 |
| 文件存储 | 本地文件系统 | 视频/封面存放管理服务 `uploads/` |
| 构建 | Maven | 4 个独立 Maven 项目 |

---

## 服务拆分

```
┌──────────────────────────────────────────────────────────────┐
│                       微信小程序前端                           │
└──┬──────────┬──────────────────┬──────────────────┬──────────┘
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
| **视频管理服务** | 8082 | 上传、下架、修改标题、修改封面、静态文件服务 | `t_video` |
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
│   │       ├── controller/VideoAdminController.java
│   │       ├── service/VideoAdminService.java + impl/
│   │       ├── mapper/VideoMapper.java
│   │       ├── entity/Video.java
│   │       ├── config/WebMvcConfig.java        # 静态资源映射
│   │       ├── storage/FileStorageService.java
│   │       └── dto/VideoUploadRequest.java, VideoUpdateRequest.java
│   │
│   ├── video-recommend-service/     # 视频推荐服务 (8083)
│   │   ├── pom.xml
│   │   └── src/main/java/com/minispread/recommend/
│   │       ├── RecommendServiceApplication.java
│   │       ├── controller/RecommendController.java
│   │       ├── service/RecommendService.java + impl/
│   │       ├── mapper/
│   │       │   └── VideoMapper.java          # 只读 t_video
│   │       ├── entity/Video.java
│   │       ├── cache/VideoCache.java         # Redis 读写 + 降级
│   │       ├── config/RedisConfig.java
│   │       ├── schedule/CountAggregateJob.java  # 定时聚合任务
│   │       └── dto/VideoVO.java
│   │
│   ├── log-service/                # 日志服务 (8084)
│   │   ├── pom.xml
│   │   └── src/main/java/com/minispread/log/
│   │       ├── LogServiceApplication.java
│   │       ├── controller/LogController.java
│   │       ├── service/LogService.java + impl/
│   │       ├── mapper/
│   │       │   ├── LoginLogMapper.java
│   │       │   ├── RefreshLogMapper.java
│   │       │   └── VideoActionLogMapper.java
│   │       ├── entity/
│   │       │   ├── LoginLog.java
│   │       │   ├── RefreshLog.java
│   │       │   └── VideoActionLog.java
│   │       └── dto/ActionRequest.java
│   │
│   └── data/
│       └── schema.sql              # 共享建表 SQL
│
├── frontend/                       # 微信小程序
│   ├── app.js / app.json / app.wxss
│   ├── project.config.json
│   ├── config.js                   # 4 个服务地址
│   ├── pages/
│   │   └── index/
│   │       ├── index.wxml / js / wxss / json
│   ├── components/
│   │   ├── video-card/
│   │   │   └── video-card.wxml / js / wxss / json
│   │   └── action-bar/
│   │       └── action-bar.wxml / js / wxss / json
│   └── utils/
│       ├── api.js                  # 多服务请求封装
│       └── reporter.js             # 日志上报封装
│
└── docs/
    └── design.md                   # 本文档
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
| status | TINYINT DEFAULT 1 | 1-正常 0-下架 |
| created_at | DATETIME | 创建时间 |
| updated_at | DATETIME | 最后更新时间 |

### 用户下发历史 — 视频推荐服务管理（Redis）

不再使用 MySQL 存储，改为 Redis Set：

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
逻辑：接收微信 code，模拟解析为 openId，查 `t_user`。新用户自动注册入库，已有用户直接返回。实现"判断是否为新用户，生成用户 ID"。

---

### 二、视频管理服务 (localhost:8082)

#### 2. 上传视频
```
POST /api/admin/video/upload
```
请求：`multipart/form-data`，字段 `title` + `file`（视频）+ `cover`（封面图）
响应：`{ "code": 200, "data": { "id": 1 } }`
逻辑：保存文件到 `uploads/videos/` 和 `uploads/covers/`，写入 `t_video`。

#### 3. 修改视频信息
```
PUT /api/admin/video/{id}
```
请求：`{ "title": "新标题", "cover": "新封面上传" }`
逻辑：更新 `t_video` 的 title 和/或 cover_path。

#### 4. 下架视频
```
POST /api/admin/video/{id}/offline
```
逻辑：`UPDATE t_video SET status = 0 WHERE id = ?`

#### 5. 静态文件服务
`GET /uploads/**` → 映射本地 `./uploads/` 目录，供前端直接访问视频/封面文件。

---

### 三、视频推荐服务 (localhost:8083)

#### 6. 获取推荐视频列表（核心接口）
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
3. `SADD user:history:{userId} {videoIds}` + `EXPIRE` 续期（实现"过滤下发历史"）
4. 路径转为完整 URL（指向管理服务静态资源地址）返回

#### 7. 热门视频
```
GET /api/video/popular?size=10
```
逻辑：读 Redis `ZREVRANGE video:popular` → 降级 MySQL `ORDER BY play_count DESC`

---

### 四、日志服务 (localhost:8084)

#### 8. 上报行为日志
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
- 前端统一调一个接口，后端根据 action 分流：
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
VideoAdminController
  POST   /api/admin/video/upload
    → 接收 multipart: title, video文件, cover文件
    → FileStorageService.save → filePath, coverPath
    → videoMapper.insert(Video)

  PUT    /api/admin/video/{id}
    → 接收 title, coverFile（均可选）
    → videoMapper.updateById(Video)

  POST   /api/admin/video/{id}/offline
    → videoMapper.updateStatus(id, 0)
```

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

```java
// VideoCache — 缓存读写
public List<Video> getPopularVideos(int size) {
    try {
        Set<Long> ids = redisTemplate.opsForZSet()
            .reverseRange("video:popular", 0, size - 1);
        if (ids != null && !ids.isEmpty())
            return videoMapper.selectByIds(ids);
    } catch (Exception e) { log.warn("Redis down, fallback"); }
    return videoMapper.selectByPlayCountDesc(size);
}
```

**定时聚合任务：**

```java
@Component
public class CountAggregateJob {

    @Scheduled(fixedDelay = 300_000)  // 每 5 分钟
    public void aggregate() {
        // 1. 从 t_video_action_log 聚合各 action 计数（增量）
        //    SELECT video_id, action, COUNT(*)
        //    FROM t_video_action_log
        //    WHERE created_at > #{lastRunTime}
        //    GROUP BY video_id, action

        // 2. 批量更新 t_video 的 like/share/fav/play_count

        // 3. 按 play_count 重算 Redis sorted set
        //    redisTemplate.opsForZSet().add("video:popular", videoId, playCount)
    }
}
```

> 计数是最终一致性的，定时任务周期（如 5 分钟）内会有延迟，适合学习项目。

### 4. 日志服务 (8084)

```
LogController
  POST /api/log/action
    → logService.process(userId, videoId, action)
      → 根据 action 类型路由到不同表:
        action = "login"  → loginLogMapper.insert(userId)
        action = "refresh" → refreshLogMapper.insert(userId)
        其他               → videoActionLogMapper.insert(userId, videoId, action)
      → 结束。不调任何其他服务。
```

```java
@Async
public void process(Long userId, Long videoId, String action) {
    switch (action) {
        case "login":
            loginLogMapper.insert(new LoginLog(userId));
            break;
        case "refresh":
            refreshLogMapper.insert(new RefreshLog(userId));
            break;
        default: // exposure / play / like / share / fav / click
            videoActionLogMapper.insert(new VideoActionLog(userId, videoId, action));
            break;
    }
}
```

> 日志服务不包含任何 RestTemplate 或跨服务调用代码。前端仍然只调一个接口，后端根据 action 分流到三张表。

---

## 前端设计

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

```js
const cfg = require('../config')

function call(service, method, path, data) {
  const baseUrl = cfg[service + 'ServiceUrl']
  return new Promise((resolve, reject) => {
    wx.request({
      url: `${baseUrl}${path}`,
      method, data,
      success: r => r.data.code === 200 ? resolve(r.data.data) : reject(r.data),
      fail: reject
    })
  })
}

module.exports = {
  callUser:      (m, p, d) => call('user',      m, p, d),
  callAdmin:     (m, p, d) => call('admin',     m, p, d),
  callRecommend: (m, p, d) => call('recommend', m, p, d),
  callLog:       (m, p, d) => call('log',       m, p, d),
}
```

### utils/reporter.js

```js
const api = require('./api')

function report(userId, videoId, action) {
  if (!userId) return
  // login/refresh 与视频无关，videoId 传 null
  api.callLog('POST', '/api/log/action', { userId, videoId: videoId || 0, action })
    .catch(() => {})
}
module.exports = { report }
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
     → 结束（不调任何其他服务）

4. 管理员操作（工具接口）
   视频管理服务 :8082
     POST /api/admin/video/upload  → 上传
     PUT  /api/admin/video/{id}    → 修改
     POST /api/admin/video/{id}/offline → 下架

5. 定时聚合（推荐服务内部，无外部调用）
   @Scheduled 每 5 分钟
     → SELECT t_video_action_log 增量聚合（play/like/share/fav）
     → UPDATE t_video 各计数
     → Redis ZADD video:popular

6. 热门视频查询
   视频推荐服务 :8083 GET /api/video/popular
     → Redis ZREVRANGE video:popular → 降级 MySQL
```

---

## 实现顺序

| 步骤 | 服务 | 内容 |
|------|------|------|
| 1 | 数据库 | 共享 `schema.sql` 建表 |
| 2 | 用户服务 (8081) | 实体、Mapper、login 接口 |
| 3 | 视频管理服务 (8082) | 实体、Mapper、upload/update/offline 接口、文件服务 |
| 4 | 视频推荐服务 (8083) | 实体、Mapper、recommend/popular 接口、Redis 用户历史+缓存、定时聚合 |
| 5 | 日志服务 (8084) | 三表实体/Mapper、action 接口、路由写库 |
| 6 | 前端 | 项目骨架、config.js 四服务地址 |
| 7 | 前端 | index + video-card + action-bar 组件 |
| 8 | 联调 | 四服务启动，完整流程测试 |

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

## 注意事项

| 项 | 说明 |
|------|------|
| 服务独立 | 4 个服务无互调，各自启动不依赖其他服务 |
| 共享数据库 | 4 个服务连同一 MySQL，各管各表，推荐服务只读 t_video |
| 计数最终一致 | 由推荐服务定时任务聚合 t_video_action_log，有 5 分钟延迟 |
| Redis 降级 | 推荐服务 Redis 异常时自动降级 MySQL |
| 日志异步 | `@EnableAsync` + `@Async`，不阻塞前端响应 |
| 静态文件 | 视频/封面由管理服务 8082 提供，前端 URL 指向该地址 |
| 端口 | 8081/8082/8083/8084 |
| 密码 | 走 `application.yml` + `${ENV_VAR}` |
