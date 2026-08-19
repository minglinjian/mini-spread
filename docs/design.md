# mini-spread — 技术方案

## 项目概述

一个类抖音短视频流的微信小程序 + PC Web 视频管理后台学习项目。

- **微信小程序端（wechat-app）**：用户以全屏滑动方式浏览视频流，支持播放、分享，所有行为上报日志。
- **管理后台（video-admin-web）**：管理员在 PC Web 端管理视频，支持上传、编辑、发布/下架、分页列表、ID/标题搜索、状态过滤，JWT 认证登录。

前后端分离，后端拆分为 5 个独立微服务，服务间无直接 REST 调用。

---

## 技术选型

| 层级 | 技术 | 说明 |
|------|------|------|
| 前端（小程序） | 微信小程序原生 | 性能最优，API 最全 |
| 前端（管理后台） | React 19 + TypeScript + Vite | Ant Design 6 组件库 |
| 后端框架 | Spring Boot 2.7.18 | 5 个独立应用 |
| Redis 配置前缀 | `spring.redis.*`（Boot 2.7） | Boot 3.x 改为 `spring.data.redis.*`，用错前缀会被静默忽略、回退默认 localhost |
| ORM | MyBatis-Plus | 简化单表 CRUD |
| 数据库 | MySQL 8.x（共享） | 用户、视频、日志存储 |
| 缓存 | Redis | 热门视频缓存（job-service 定时任务写入） |
| 定时任务 | Spring `@Scheduled` | job-service 定时聚合日志 → 更新计数 → 写 Redis |
| 服务调用 | 无 | 5 个服务完全独立，不互调 |
| 文件存储 | 腾讯云 COS + CDN | COS 私有读写，CDN 回源鉴权 + 下发 URL TypeD 鉴权签名防盗链 |
| 文件上传 | 预签名 URL 前端直传 | 视频数据不经过 CVM，零带宽消耗 |
| 反向代理 | Nginx | 统一 443 入口，HTTPS 终止，路由分发 |
| 认证（管理端）| JWT (jjwt 0.12) | 后台登录鉴权，拦截器校验 Bearer Token |
| 认证（小程序端）| JWT (jjwt 0.12) | user-service 签发（user/visitor 双 token）/ recommend-service 校验，上报（`/api/log/**`）不鉴权仅解析身份 |
| HTTP 客户端（管理端）| Axios | 拦截器统一注入 JWT |
| 构建 | Maven / Vite | 后端 Maven（阿里云镜像加速），前端 Vite |
| 容器化 | Docker Compose | 5 服务 + Nginx 统一编排 |

---

## 服务拆分

```
┌──────────────────────────────────────────────────────────────────┐
│                   微信小程序前端 (wechat-app)                       │
│                   PC 管理后台 (video-admin-web)                    │
└──────────────────────────┬───────────────────────────────────────┘
                           │ HTTPS (备案域名)
                   ┌───────┴──────────┐
                   │  CDN             │── 封面/视频 ──▶ 腾讯 COS
                   │  cdn.example.com │    (私有读写，CDN 回源鉴权)
                   └──────────────────┘
                           │
                   ┌───────┴──────────────────────────────────┐
                   │  CVM — Nginx :80/:443                     │
                   │  api.example.com                          │
                   │                                           │
                   │  /api/user/*   → user-service:8081        │
                   │  /api/admin/*  → video-admin-service:8082 │
                   │  /api/video/*  → recommend-service:8083   │
                   │  /api/log/*    → log-service:8084         │
                   │                                           │
                   │  job-service:8085 (内部，无 HTTP API)      │
                   │  @Scheduled 定时聚合 + 写 Redis            │
                   └───────┬──────────────────────────────────┘
                           │
           ┌───────────────┼───────────────┐
           ▼               ▼               ▼
    ┌──────────┐   ┌──────────────┐   ┌──────────┐
    │ 用户服务  │   │ 视频管理服务   │   │ 日志服务  │
    │  :8081   │   │  :8082        │   │  :8084   │
    └────┬─────┘   └──────┬───────┘   └────┬─────┘
         │                │                │
         └────────────────┼────────────────┘
                          │
              ┌───────────┴───────────┐
              ▼                       ▼
         ┌────────┐            ┌──────────┐
         │ MySQL  │            │  Redis   │
         │(CVM裸装)│            │(CVM裸装)  │
         └────────┘            └──────────┘

job-service 内部:
  @Scheduled 定时任务 ──► 聚合 t_video_action_log
                       ──► 更新 t_video_stat 计数
                       ──► 写入 Redis video:popular
                       ──► 写入 Redis video:feature:{id}（每 10 分钟，只写 status=1）
```

> **部署方式**：5 个服务 + Nginx 通过 Docker Compose 运行在腾讯云 CVM，MySQL/Redis 裸装在 CVM（后续可平滑迁移 TencentDB）。COS Bucket 私有读写，上传通过预签名 URL 前端直传，下载/播放通过 CDN 回源鉴权访问。视频数据不经过 CVM，零带宽消耗。批量上传与 CVM 文件系统解耦：本地文件模式前端直传 COS，网络地址模式后端从 HTTP(S) URL 下载。job-service 纯后台运行，无 HTTP 端点。

### 各服务职责

| 服务 | 端口 | 职责 | 拥有数据表 |
|------|------|------|-----------|
| **用户服务** | 8081 | 用户登录、注册、新用户判断 | `t_user` |
| **视频管理服务** | 8082 | 上传、下架、发布、修改、分页列表搜索、JWT 登录认证 | `t_video_info` |
| **视频推荐服务** | 8083 | 个性化推荐（召回只读 Redis + 特征过滤读 Redis + ID 补全读 MySQL）、曝光/下发 ZSet 双通道去重过滤 | — |
| **日志服务** | 8084 | 行为日志接收、异步写入；曝光额外实时写 Redis ZSet（不计数不统计）；分享归因 + 卡片点击归因 | `t_login_log`, `t_video_action_log`, `t_share_log`, `t_share_click_log` |
| **定时任务服务** | 8085 | 定时聚合 t_video_action_log → upsert t_video_stat 计数 → 写 Redis 热门 ZSet；定时写视频特征缓存 video:feature:{id} | `t_video_stat` |

---

## 项目结构

```
mini-spread/
├── config/
│   ├── nginx.conf                   # Nginx 配置（envsubst 变量替换，Compose 挂载为模板）
│   └── ssl/                         # SSL 证书（gitignore，不入库）
│
├── backend/
│   ├── user-service/                # 用户服务 (8081)
│   │   ├── Dockerfile
│   │   ├── settings.xml             # Maven 阿里云镜像
│   │   ├── pom.xml
│   │   └── src/main/
│   │       ├── java/com/minispread/user/
│   │       │   ├── UserServiceApplication.java
│   │       │   ├── controller/UserController.java
│   │       │   ├── service/UserService.java + impl/
│   │       │   ├── mapper/UserMapper.java
│   │       │   ├── entity/User.java
│   │       │   └── dto/LoginRequest.java, LoginResponse.java
│   │       └── resources/
│   │           ├── application-dev.yml       # 本地开发（含默认值，开箱即用）
│   │           └── application-prod.yml      # 生产环境（完整配置，强制 env var）
│   │
│   ├── video-admin-service/         # 视频管理服务 (8082)
│   │   ├── Dockerfile
│   │   ├── settings.xml
│   │   ├── pom.xml
│   │   └── src/main/
│   │       ├── java/com/minispread/admin/
│   │       │   ├── AdminServiceApplication.java
│   │       │   ├── controller/
│   │       │   │   ├── VideoAdminController.java    # CRUD + 列表 + 直传
│   │       │   │   └── AuthController.java          # 管理员登录
│   │       │   ├── service/VideoAdminService.java + impl/
│   │       │   ├── mapper/VideoMapper.java
│   │       │   ├── entity/Video.java
│   │       │   ├── config/
│   │       │   │   ├── CosConfig.java               # COS 配置 + 预签名
│   │       │   │   ├── WebMvcConfig.java
│   │       │   │   ├── JwtUtil.java
│   │       │   │   └── JwtAuthInterceptor.java
│   │       │   ├── storage/
│   │       │   │   └── CosStorageService.java       # COS 存储 + 直传
│   │       │   └── dto/
│   │       │       ├── PrepareUploadRequest.java     # 直传：请求
│   │       │       ├── PrepareUploadResponse.java    # 直传：响应
│   │       │       └── SaveVideoRequest.java         # 直传：保存
│   │       └── resources/
│   │           ├── application-dev.yml  # 本地开发（含默认值）
│   │           └── application-prod.yml  # 生产环境（强制 env var）
│   │
│   ├── video-recommend-service/     # 视频推荐服务 (8083)
│   │   ├── Dockerfile
│   │   ├── settings.xml
│   │   ├── pom.xml
│   │   └── src/main/
│   │       ├── java/com/minispread/recommend/
│   │       │   ├── RecommendServiceApplication.java
│   │       │   ├── controller/RecommendController.java
│   │       │   ├── service/RecommendService.java + impl/
│   │       │   ├── mapper/VideoMapper.java
│   │       │   ├── entity/Video.java
│   │       │   ├── cache/VideoCache.java
│   │       │   ├── config/RedisConfig.java
│   │       │   └── dto/VideoVO.java
│   │       └── resources/
│   │           ├── application-dev.yml  # 本地开发（含默认值）
│   │           └── application-prod.yml  # 生产环境（强制 env var）
│   │
│   ├── log-service/                 # 日志服务 (8084)
│   │   ├── Dockerfile
│   │   ├── settings.xml
│   │   ├── pom.xml
│   │   └── src/main/
│   │       ├── java/com/minispread/log/
│   │       │   ├── LogServiceApplication.java
│   │       │   ├── controller/LogController.java
│   │       │   ├── service/LogService.java + impl/
│   │       │   ├── mapper/                  # LoginLog / VideoActionLog / ShareLog / ShareClickLog
│   │       │   ├── entity/                  # 4 张表实体
│   │       │   ├── config/ExposureProperties.java
│   │       │   ├── redis/ExposureRedis.java
│   │       │   └── dto/
│   │       └── resources/
│   │           ├── application-dev.yml
│   │           └── application-prod.yml
│   │
│   ├── job-service/                 # 定时任务服务 (8085)
│   │   ├── Dockerfile
│   │   ├── settings.xml             # Maven 阿里云镜像
│   │   ├── pom.xml
│   │   └── src/main/
│   │       ├── java/com/minispread/job/
│   │       │   ├── JobServiceApplication.java
│   │       │   ├── config/RedisConfig.java
│   │       │   ├── config/JacksonConfig.java
│   │       │   ├── dto/VideoFeature.java
│   │       │   └── schedule/
│   │       │       ├── CountAggregateJob.java
│   │       │       └── VideoFeatureJob.java
│   │       └── resources/
│   │           ├── application-dev.yml  # 本地开发（含默认值）
│   │           └── application-prod.yml  # 生产环境（强制 env var）
│   │
│   └── data/
│       └── schema.sql               # 共享建表 SQL
│
├── frontends/
│   ├── wechat-app/                  # 微信小程序
│   │   ├── app.js / app.json / app.wxss
│   │   ├── config.js                # baseUrl（统一 Nginx 入口）
│   │   ├── pages/index/             # 视频流首页
│   │   ├── components/
│   │   │   ├── video-card/
│   │   │   └── action-bar/
│   │   └── utils/
│   │       ├── api.js               # 统一 call(method, path, data)，自动附 Bearer token + 401 重登重试
│   │       ├── reporter.js          # 日志上报封装（身份由服务端从 token 解析）
│   │       ├── token.js             # token 存取/解码（Storage 唯一身份 key；visitorId 由后端生成）
│   │       ├── shareId.js           # share_id 生成/解析（生成侧身份从 token 解码）
│   │       ├── entry.js             # 入口场景识别（分享卡片/主动打开）
│   │       └── shareImage.js        # 分享图合成（canvas 预生成「N人看过」角标 + 缓存）
│   │
│   └── video-admin-web/             # PC 管理后台
│       ├── package.json
│       ├── vite.config.ts           # 代理 /api → :8082
│       ├── src/
│       │   ├── main.tsx
│       │   ├── App.tsx
│       │   ├── api/
│       │   │   ├── client.ts        # Axios + JWT 拦截器
│       │   │   └── video.ts         # 视频管理 API（含直传）
│       │   ├── context/AuthContext.tsx
│       │   ├── components/
│       │   │   ├── AppLayout.tsx
│       │   │   └── AuthGuard.tsx
│       │   ├── pages/
│       │   │   ├── login/LoginPage.tsx
│       │   │   ├── videos/
│       │   │   │   ├── VideoListPage.tsx
│       │   │   │   └── EditVideoModal.tsx
│       │   │   └── upload/
│       │   │       ├── UploadPage.tsx         # 直传 COS
│       │   │       └── BatchUploadPage.tsx
│       │   └── types/video.ts
│       └── dist/                    # 构建产物（gitignore）
│
├── docs/
│   ├── design.md                    # 本文档（项目总设计）
│   └── superpowers/specs/           # 需求规格（开发过程记录）
│
├── .env                             # 环境变量（gitignore，不入库）
├── .env.example                     # 环境变量模板（入库）
├── .gitignore
└── docker-compose.yml               # 生产编排（Nginx + 5 服务）
```

---

## Nginx 配置管理

### 模板化方案

Nginx 配置使用 `nginx.conf` + nginx:alpine 内置的 `envsubst`，域名和 SSL 证书路径通过 `.env` → Docker Compose → 容器环境变量注入。

**`config/nginx.conf` 中的变量占位符：**

```nginx
server_name ${NGINX_SERVER_NAME};
ssl_certificate     ${NGINX_SSL_CERT};
ssl_certificate_key ${NGINX_SSL_CERT_KEY};
```

**启动时自动替换流程：**
1. `docker-compose.yml` 将 `config/nginx.conf` 挂载到 `/etc/nginx/templates/default.conf.template`
2. nginx:alpine 入口脚本的 `20-envsubst-on-templates.sh` 自动扫描 `*.template` 文件
3. 执行 `envsubst` 将 `${VAR}` 替换为容器环境变量的实际值
4. 输出到 `/etc/nginx/conf.d/default.conf`，nginx 据此启动

### .env 中的 Nginx 配置

```bash
NGINX_SERVER_NAME=api.example.com
NGINX_SSL_CERT=/etc/nginx/ssl/api.example.com.pem
NGINX_SSL_CERT_KEY=/etc/nginx/ssl/api.example.com.key
```

### SSL 证书管理

**本地开发：** 生成自签名证书（切勿入库，`config/ssl/` 已加入 `.gitignore`）：
```bash
mkdir -p config/ssl
openssl req -x509 -newkey rsa:2048 \
  -keyout config/ssl/api.example.com.key \
  -out config/ssl/api.example.com.pem \
  -days 3650 -nodes -subj "/CN=api.example.com"
```

**生产部署：** 推荐在 CDN 层面做 HTTPS 终止（腾讯云 CDN 免费证书），源站 Nginx 仅监听 80 端口。如仍需 Nginx 直接处理 HTTPS，替换真实证书到 `config/ssl/` 目录。

### 上游动态解析（防容器重建 502）

后端容器名经 Docker 内置 DNS 动态解析（`resolver 127.0.0.11 valid=30s ipv6=off` + 变量式 `proxy_pass`），而非 `upstream` 块（该写法在 nginx 启动时缓存容器 IP，后端容器重建换 IP 后旧 IP 失效 → 502）。变量式解析按 30 秒 TTL 重新查询，`docker compose up -d --build` 重建后端容器后**无需重启 nginx**。

> 代价：变量式 proxy_pass 不支持 upstream keepalive 长连接（本项目未启用 keepalive，无影响）；DNS 查询为 Docker 守护进程内置（127.0.0.11）本机回环，每容器名每 30 秒至多一次，开销可忽略。

### 批量上传（双模式，与 CVM 解耦）

批量上传页提供两个 Tab，均使用 CSV 格式输入，文件与 CVM 服务器无耦合：

#### 模式 A：本地文件（前端直传）

- CSV 使用**相对路径**（相对用户选择的文件夹），前端读取本地文件后通过预签名 URL 直传 COS，**不经过 CVM，零带宽消耗**
- 仅 Chrome/Edge 支持文件夹选择（`<input webkitdirectory>`），文件通过 `webkitRelativePath` 与 CSV 相对路径匹配
- 每行独立执行：`prepare-upload` → PUT 封面/视频到 COS → `save` 写 MySQL（**COS 成功后才写库**）
- 行级失败不阻塞其它行，页面显示每行状态，失败原因打印 `console.error`
- 注意：行失败时不清理该行已上传的 COS 对象（可能残留孤儿文件），与模式 B 的失败清理行为不同

```
CSV: 标题,分类,关键词,标签,covers/001.jpg,videos/001.mp4
```

#### 模式 B：网络地址（后端下载）

- CSV 使用 HTTP(S) URL，后端 `batchUpload` 下载 → `putObject` COS → `insert` MySQL（**COS 成功后才写库**）
- 文件可位于任意可访问的 https 地址，与 CVM 无耦合
- 失败时删除该行已上传的 COS 对象（防孤儿文件），逐行 `log.error`
- `uploadToCos` 校验响应码非 200 直接报错（Java 8 的 `HttpURLConnection` 不跟随 http→https 跨协议重定向，跳转会把 301 页当文件内容上传）

```
CSV: 标题,分类,关键词,标签,https://xx.com/covers/001.jpg,https://xx.com/videos/001.mp4
```

---

## 数据库设计（共享 MySQL）

### 用户表 `t_user` — 用户服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| open_id | VARCHAR(64) UNIQUE | 微信 openId（jscode2session 换取的真实 openId） |
| nick_name | VARCHAR(64) | 昵称 |
| avatar_url | VARCHAR(512) | 头像 |
| created_at | DATETIME | 创建时间 |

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
| play_count | INT DEFAULT 0 | 播放数（job-service 定时聚合） |
| updated_at | DATETIME | 最后聚合时间 |

### 推荐去重数据（Redis ZSet，时间倒排）

**下发记录 — 推荐服务写入**（身份来自 `Authorization` token，由 AuthInterceptor 解析；有 userId 写 user key，否则写 visitor key，只写一个）：

| Key | 类型 | 容量 | TTL | 说明 |
|------|------|------|------|------|
| `user:history:{userId}` | ZSet | 200 | 1800s (30min) | 已下发视频 ID，member=videoId，score=秒级时间戳 |
| `visitor:history:{visitorId}` | ZSet | 200 | 1800s (30min) | 同上（visitor token，sub 即后端生成的 visitorId） |

- `ZADD key score视频Id 当前秒` — 下发时写入
- `ZREMRANGEBYRANK` — 容量超限保留最新 200 个（`mini-spread.recommend.history-max-size` 可配）
- `EXPIRE` — 每次写入续期 TTL（`mini-spread.recommend.history-ttl-seconds` 可配，默认 1800）
- 30 分钟后自动过期，同一用户/访客不会永远看不到同一视频

**曝光记录 — 日志服务上报时实时写入**（推荐服务只读；身份来自上报 token payload 解析，日志侧不验签）：

| Key | 类型 | 容量 | TTL | 说明 |
|------|------|------|------|------|
| `user:exposure:{userId}` | ZSet | 500 | 604800s (7d) | 已曝光视频 ID，score=秒级时间戳（曝光时刻） |
| `visitor:exposure:{visitorId}` | ZSet | 500 | 604800s (7d) | 同上（visitor token，sub 即后端生成的 visitorId） |

- key 选择同上: 有 userId 写 user key，否则写 visitor key，只写一个
- 容量 `mini-spread.log.exposure.max-size`（默认 500）、TTL `mini-spread.log.exposure.ttl-seconds`（默认 604800）可配
- 写入失败仅告警降级，不影响日志落库

**推荐过滤**: 推荐时并发读取 4 份（user/visitor × exposure/history，CompletableFuture），合并去重后作为 history 过滤召回结果；每份读取失败独立降级为空集。

### 视频特征缓存（Redis String）— job-service 写入，推荐服务只读

| Key | 类型 | TTL | 说明 |
|------|------|------|------|
| `video:feature:{videoId}` | String (JSON) | 604800s (7d) | 视频特征 `{"cate":"..","keyword":".."}`（只写 status=1，JSON 不含 status） |

- job-service `VideoFeatureJob` 每 10 分钟 keyset 分页全量重写（间隔 `job.feature.interval-ms`、每批 `job.feature.batch-size`、TTL `job.feature.ttl-seconds` 均可配）
- 下架视频的陈旧 key 不主动清理：TTL 自然过期 + 推荐侧 MySQL status 复核兜底
- 推荐服务按 `mini-spread.recommend.feature-batch-size` 分批 MGET 做分类白名单过滤；key 缺失/解析失败/读失败一律淘汰（fail-closed）

### 用户登录日志表 `t_login_log` — 日志服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| user_id | BIGINT | 用户 |
| visitor_id | VARCHAR(64) | 访客ID（visitor 模式为 token payload 的 sub，即后端生成的 BASE62 随机串；user 模式为空串） |
| ip | VARCHAR(64) | 客户端IP（服务端从请求头解析） |
| created_at | DATETIME | 登录时间 |

索引：`idx_user_time (user_id, created_at)`

### 视频行为日志表 `t_video_action_log` — 日志服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| user_id | BIGINT | 用户 |
| video_id | BIGINT | 视频 |
| action | VARCHAR(32) | exposure / play / click（share 已废弃: 分享归因走 t_share_log，保留仅兼容历史数据） |
| visitor_id | VARCHAR(64) | 访客ID |
| ip | VARCHAR(64) | 客户端IP |
| created_at | DATETIME | 上报时间 |

索引：`idx_video_action_time (video_id, action, created_at)` — 供 job-service 定时聚合使用

### 用户分享表 `t_share_log` — 日志服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| user_id | BIGINT | 分享者用户ID（visitorId 模式为 0） |
| visitor_id | VARCHAR(64) | 分享者访客ID |
| video_id | BIGINT | 被分享的视频ID |
| share_id | VARCHAR(64) | 分享ID（share_id 协议串） |
| entry_source | VARCHAR(32) | 业务入口归类（预留）: share_card/manual_open/ad_traffic |
| scene | INT | 微信原始场景值（预留，如 1007 单聊/1008 群聊/1044 朋友圈） |
| ip | VARCHAR(64) | 客户端IP（服务端解析） |
| created_at | DATETIME | 上报时间 |

索引：`idx_share_video_time (video_id, created_at)`、`idx_share_share_id (share_id)`

### 用户点击卡片表 `t_share_click_log` — 日志服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| user_id | BIGINT | 点击者用户ID（visitorId 模式为 0） |
| visitor_id | VARCHAR(64) | 点击者访客ID |
| share_user | BIGINT | 分享者用户ID（share_id 解析出；flag=0 有值，flag=1 或解析失败为 0） |
| share_visitor | VARCHAR(64) | 分享者访客ID（share_id 解析出；flag=1 有值，flag=0 或解析失败为空串） |
| video_id | BIGINT | 卡片视频ID（解析失败为 0） |
| share_id | VARCHAR(64) | 卡片携带的 share_id 原始串（解析失败也原样保留） |
| entry_source | VARCHAR(32) | 业务入口归类（预留）: share_card/manual_open/ad_traffic |
| scene | INT | 微信原始场景值（1007 单聊/1008 群聊/1044 朋友圈等） |
| ip | VARCHAR(64) | 客户端IP（服务端解析） |
| created_at | DATETIME | 上报时间 |

索引：`idx_click_share_id (share_id)`、`idx_click_video_time (video_id, created_at)`

---

## API 接口设计

### 一、用户服务 (:8081)

#### 1. 用户登录/注册（免鉴权，一次请求内部决策）
```
POST /api/user/login
```
请求：`{ "code": "wx_login_code" }`（wx.login 的临时凭证，一次性、5 分钟有效；code 可空/缺失）

**一次请求，服务端内部按优先级决策签发哪种 token：**

| 步骤 | 逻辑 |
|---|---|
| ① 优先 user | 请求带非空 `code` → 调微信 `jscode2session` 换真实 openId → 查 `t_user`（新用户自动注册入库）→ 签发 user token（exp = 7 天）→ 响应 `{ "token": "...", "isNew": true }` |
| ② 失败回落 visitor | `code` 为空，或 ① 中微信接口失败（40029 等 `WechatApiException`，仅此类失败回落，不回传错误）→ 后端生成新 visitorId（SecureRandom + 拒绝采样，BASE62，长度 `auth.visitor-id-length` 默认 12）→ 签发 visitor token（exp = 24 小时）→ 响应 `{ "token": "..." }` |
| ③ 双失败 401 | ② 中 visitorId 生成失败（SecureRandom 异常等）→ HTTP 401 `{ "code": 401, "message": "..." }`（唯一 401 来源） |

- 身份与类型（`sub`/`type`）都在 token claims 中，响应不冗余返回 `type`/`userId`/`visitorId`/`openId`；客户端只持久化 `token`，身份按需从 token payload 解码
- `isNew`（是否新注册）是唯一不在 token 中的信息，仅用于日志，visitor 模式为 null
- 微信失败不再回传「微信登录失败: invalid code(40029)」类业务错误——客户端直接拿到 visitor token
- 回落仅针对微信接口失败：DB 异常等其他服务端错误仍按现有 `{code:500, message}` 业务错误返回，不回落 visitor
- openId 只能由服务端用 appid+secret 换取（微信官方时序），客户端无任何 API 可直接获取
- 超时可配：`wechat.connect-timeout`（默认 3s）/ `wechat.read-timeout`（默认 5s），环境变量 `WECHAT_CONNECT_TIMEOUT` / `WECHAT_READ_TIMEOUT` 覆盖
- `WECHAT_APPID` / `WECHAT_SECRET` 通过环境变量注入，**secret 严禁入库**
- `session_key` 不落日志、不落库、不回传
- 常见错误码：40029（code 无效）、45011（频率限制）、40125（secret 错误）、41004（secret 缺失）

---

### 二、视频管理服务 (Nginx → :8082)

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
- 用户名/密码从 `.env` 读取，单账号配置
- 登录成功生成 JWT token，有效期 24h
- 后续所有 `/api/admin/**` 请求（除 `/api/admin/login`）需携带 `Authorization: Bearer <token>`

#### 3. 上传视频（推荐：直传方案）
```
POST /api/admin/video/prepare-upload
Content-Type: application/json

请求: { "title": "...", "videoExt": ".mp4", "coverExt": ".jpg" }

响应:
{
  "code": 200,
  "data": {
    "videoKey": "videos/uuid.mp4",
    "coverKey": "covers/uuid.jpg",
    "videoUploadUrl": "https://bucket.cos.ap-guangzhou.myqcloud.com/videos/uuid.mp4?sign=...",
    "coverUploadUrl": "https://bucket.cos.ap-guangzhou.myqcloud.com/covers/uuid.jpg?sign=..."
  }
}
```
逻辑：CVM 生成 COS key + 10 分钟预签名 PUT URL，SecretKey 不出 CVM。前端拿到 URL 后直接 PUT 文件到 COS。

#### 3b. 保存视频记录（直传完成后）
```
POST /api/admin/video/save
Content-Type: application/json

请求: { "title": "...", "cate": "food", "keyword": "养生,食疗", "tags": "美食,健康", "videoKey": "videos/uuid.mp4", "coverKey": "covers/uuid.jpg" }
响应: { "code": 200, "data": { "id": 1 } }
```
逻辑：前端直传 COS 成功后调用，写入 `t_video_info`，status 默认 0（未上架，人工审核后手动发布）。cate/keyword/tags 可选，不传入库空串。

#### 4. 视频分页列表 + 搜索 + 状态过滤
```
GET /api/admin/video/list?page=1&size=10&id=1&title=关键词&status=1

参数:
  page   - 页码，从 1 开始（默认 1）
  size   - 每页条数（默认 10）
  id     - 视频 ID 精确匹配（可选）
  title  - 标题模糊搜索（可选）
  cate   - 分类ID精确匹配（可选）
  status - 状态过滤：不传=全部, 0=未上架, 1=已发布（可选）

id、title、cate 可单独或组合使用。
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
        "coverUrl": "https://cdn.example.com/covers/uuid.jpg?sign=3f8a2c...&t=1755650123",
        "videoPath": "videos/uuid.mp4",
        "videoUrl": "https://cdn.example.com/videos/uuid.mp4?sign=3f8a2c...&t=1755650123",
        "cate": "food", "keyword": "养生,食疗", "tags": "美食,健康",
        "duration": 30,
        "status": 1,
        "createdAt": "2026-07-24T14:30:05",
        "updatedAt": "2026-07-24T15:10:22"
      }
    ],
    "total": 100, "page": 1, "size": 10
  }
}
```
- `coverUrl` 和 `videoUrl` 由服务端拼接 CDN URL 并加 TypeD 鉴权签名（`sign`/`t` 参数）
- 返回 `records` 包含 Video 全部字段

#### 5. 修改视频信息
```
PUT /api/admin/video/{id}
Content-Type: multipart/form-data

请求（表单全量覆盖）:
  title     - 新标题（必填非空）
  cate      - 分类ID（允许清空）
  keyword   - 关键词，逗号分隔（允许清空）
  tags      - 标签，逗号分隔（允许清空）
  coverFile - 新封面文件（可选，不传不换封面；封面经 CVM 中转上传 COS —— 预签名直传架构下唯一例外，封面 ≤5MB）

响应: { "code": 200, "data": { "id": 1, "title": "新标题" } }
```

#### 6. 发布视频
```
POST /api/admin/video/{id}/publish
```
逻辑：`UPDATE t_video_info SET status = 1 WHERE id = ?`，同时更新 `updated_at`。（人工审核通过后手动发布）

#### 7. 下架视频
```
POST /api/admin/video/{id}/offline
```
逻辑：`UPDATE t_video_info SET status = 0 WHERE id = ?`，同时更新 `updated_at`。

### JWT 认证流程

```
请求 → JwtAuthInterceptor.preHandle()
  ├─ 路径匹配 /api/admin/login → 放行
  ├─ Header 无 Authorization   → 401
  ├─ Token 过期或无效           → 401
  └─ Token 有效                → 放行
```

### 认证范围

| 接口 | 需认证 | 说明 |
|------|--------|------|
| `POST /api/admin/login` | 否 | 管理端登录接口 |
| 其他 `/api/admin/**` | 是 | 管理端 JWT（jjwt 0.12，24h），含直传端点 prepare-upload / save |
| `/api/video/**` | 是 | 小程序 JWT（`Authorization: Bearer <token>`，缺/格式非 Bearer/验签失败/过期/type 非法 → HTTP 401 `{code:401, message}`） |
| `/api/log/**` | 否（仅解析） | 上报不鉴权：不验签不验过期，仅解析 token payload 取身份；token 缺失/解析失败 → 不入库 + warn（HTTP 仍 200） |
| `POST /api/user/login` | 否 | 小程序登录接口（免鉴权；微信失败回落 visitor，双失败 HTTP 401） |

---

### 三、视频推荐服务 (:8083)

#### 9. 获取推荐视频列表（核心接口）
```
GET /api/video/recommend?page=1&size=4
Authorization: Bearer <token>
```
**鉴权**：`/api/video/**` 全部由 `AuthInterceptor` 校验 token（缺/非 Bearer 格式/验签失败/过期/type 非法 → HTTP 401 `{code:401, message}`；`MINI_SPREAD_AUTH_SECRET` 与 admin 端 `JWT_SECRET` 相互独立）。身份（authUserId / authVisitorId / authType）由拦截器从 token 解析注入 request attribute，**Controller 不再接收 `userId`/`visitorId` 参数**——请求中的明文身份一律不被信任。

参数：
- `page` — 本次会话第几次请求（小程序端每次加载 +1）；当前不参与切片，预留用于后续内容打散/多样性策略
- `size` — 每次下发条数（feed 语义）
- `shareId` — 分享ID（可选，备用）: 仅记录与回显（非空时 data 回显），不参与召回/过滤/切片，为后续内容打散/多样性策略预留

身份取值：user 模式读写 `user:exposure/history:{userId}`，visitor 模式读写 `visitor:*:{visitorId}`（sub 即身份主体，均为 token 解析所得）。

响应：
```json
{
  "code": 200,
  "data": {
    "list": [{
      "id": 1, "title": "视频标题",
      "coverUrl": "https://cdn.example.com/covers/1.jpg?sign=3f8a2c...&t=1755650123",
      "videoUrl": "https://cdn.example.com/videos/1.mp4?sign=3f8a2c...&t=1755650123",
      "duration": 30,
      "playCount": 1000
    }],
    "page": 1, "size": 4, "hasMore": true
  }
}
```
（带 shareId 请求时 data 额外回显 "shareId": "..."）

**三步流水线：**

```
步骤① 召回（只读 Redis，禁止读 MySQL）
  a. 召回策略依次召回 → 合并去重            → 候选 video_id
  b. 并发读取 4 份去重数据（CompletableFuture）:
       user:exposure / visitor:exposure（ZSet）
       user:history / visitor:history（ZSet）
     → 合并去重为 history 集合
  c. 用 history 过滤候选（曝光过/下发过的不再出）

步骤①.5 特征过滤（只读 Redis）
  d. 剩余 video_id 按 feature-batch-size 分批 MGET video:feature:{id}
  e. 保留 cate ∈ valid-cates 的候选；key 缺失/JSON 解析失败/读失败 → 淘汰
     valid-cates 为空 = 拦截全部（fail-closed，配置必填）
  f. 取前 2*size 个（余量: 特征缓存最迟 10 分钟陈旧，下架视频靠步骤② MySQL status=1 拦截）

步骤② 补全（读 MySQL）
  g. SELECT v.*, COALESCE(s.play_count,0) AS play_count
     FROM t_video_info v LEFT JOIN t_video_stat s ON v.id = s.id
     WHERE v.status=1 AND v.id IN (2*size 个候选)
  h. Java 侧按召回顺序重排（SQL IN 不保序），取前 size 个
  i. 拼 CDN URL（TypeD 鉴权签名）→ VideoVO 返回
  j. 同步 ZADD user:history:{userId}（无 userId 用 visitor:history:{visitorId}，只写一个 key）
     —— 身份来自 token（拦截器解析）；只写最终下发的 id；容量裁剪 200 + EXPIRE（TTL 1800s，均可配置）

hasMore = 本页填满 size 且特征过滤后剩余数 > size
  （按 eligible 数而非 history 过滤后数计算；未填满时返回 false 防客户端死循环翻页）
```

**召回策略模块化**（可扩展）：

```
RecallStrategy 接口: name() + recall(size) — 只读 Redis
  ├── PopularRecallStrategy — ZREVRANGE video:popular（job-service 每 5 分钟重建）
  └── 未来策略: 实现接口 + 配置启用即可

RecallManager — Spring 收集所有策略 Bean，按配置顺序执行合并去重
```

**配置（application.yml）：**

```yaml
mini-spread:
  recommend:
    history-max-size: 200      # 下发记录 ZSet 最大容量（可配置）
    history-ttl-seconds: 1800  # 下发记录 ZSet TTL 秒（30 分钟，可配置）
    valid-cates: ${MINI_SPREAD_RECOMMEND_VALID_CATES:}  # 分类白名单: dev/prod 写法一致（均无默认值）；空 = 拦截全部（fail-closed），取值由环境变量注入
    feature-batch-size: 100    # 特征缓存 MGET 分批大小（可配置）
    recall:
      strategies:
        - name: popular        # 策略名 = RecallStrategy.name()
          size: 100            # 该策略召回数量
```

> 已删除 `GET /api/video/popular` 接口。候选池由 `video:popular` ZSet 决定（job-service 写 top 100）。

#### 10. 按 video_id 获取单个视频信息（卡片进入用）
```
GET /api/video/info?videoId=1
Authorization: Bearer <token>
```

参数：
- `videoId` — 视频ID（必填，正整数；缺失或非正整数 → code 400「参数错误」）

鉴权：同样要求有效 token（visitor 可访问），业务逻辑不变。

成功响应（与推荐列表数据一致）：
```json
{
  "code": 200,
  "data": {
    "id": 1, "title": "视频标题",
    "coverUrl": "https://cdn.example.com/covers/1.jpg?sign=3f8a2c...&t=1755650123",
    "videoUrl": "https://cdn.example.com/videos/1.mp4?sign=3f8a2c...&t=1755650123",
    "duration": 30, "playCount": 1000
  }
}
```

- 仅返回 status=1 的上架视频；不存在或已下架 → code 404「视频不存在或已下架」（业务错误 HTTP 200 + 非 200 code）
- 复用步骤②补全查询（`selectByIdsIn` 单元素列表），供分享卡片进入时获取卡片视频

---

### 四、日志服务 (:8084)

#### 11. 上报行为日志
```
POST /api/log/action
Authorization: Bearer <token>（可选，缺失仍 200）
```
请求：
```json
{
  "videoId": 1,
  "action": "play"
}
```
响应：`{ "code": 200 }`

**身份来源（三个 log 端点通用契约）**：上报路径**不鉴权**——不验签、不验过期，仅从 `Authorization: Bearer <token>` 的 payload 解析身份（`sub`/`type`，`java.util.Base64` + Jackson 实现，log-service 不引入 jjwt、不需要密钥）；token 缺失或 payload 解析失败（非合法 base64url / 非 JSON / 缺 sub·type / type 非法 / sub 非法）→ **不入库** + `log.warn` 告警（含客户端 IP），HTTP 响应仍为 200。user 模式写 `user_id=sub`、`visitor_id=''`；visitor 模式写 `user_id=0`、`visitor_id=sub`（`visitor_id` 列 `NOT NULL DEFAULT ''`，user 模式写空串无需迁移）。

逻辑：
- 根据 action 分流：
  - `login` → 写入 `t_login_log`
  - 其余 → 写入 `t_video_action_log`（含 videoId）
- 服务端解析客户端真实 IP：`X-Forwarded-For` 首个地址 → `X-Real-IP` → `remoteAddr`（nginx 已配置透传）
- `visitor_id`、`ip` 随日志写入两张表
- **`exposure` 额外实时写入 Redis ZSet**（`user:exposure:{userId}` 或 `visitor:exposure:{visitorId}`，score=秒级时间戳），供推荐侧去重；身份来自 token 解析，解析失败则曝光 ZSet 也不写；先落库后写 Redis，Redis 失败不影响日志
- `@Async` 异步写入。**仅写日志，不做任何计数或统计。**

#### 12. 上报分享（分享表）
```
POST /api/log/share
Authorization: Bearer <token>（可选，缺失仍 200）
```
请求：
```json
{
  "videoId": 1,
  "shareId": "0022a17",
  "entrySource": "业务入口归类（预留，现在传空串）",
  "scene": "微信原始场景值（预留，现在不传）"
}
```
响应：`{ "code": 200 }`

- 分享者 `user_id`/`visitor_id` 从 token payload 解析（契约同 action 端点：不验签，解析失败不入库 + warn）
- 只写 `t_share_log`（分享归因）；分享次数不再统计（t_video_stat 仅保留播放数）
- `shareId` 为空 → 忽略不入库；`@Async` 异步写入；IP 解析同 action 端点

#### 13. 上报点击分享卡片（点击卡片表）
```
POST /api/log/share-click
Authorization: Bearer <token>（可选，缺失仍 200）
```
请求：
```json
{
  "videoId": 2,
  "shareId": "0022a17",
  "shareUser": 1,
  "shareVisitor": "",
  "entrySource": "share_card",
  "scene": 1007
}
```
响应：`{ "code": 200 }`

- 点击者 `user_id`/`visitor_id` 从 token payload 解析（契约同 action 端点：不验签，解析失败不入库 + warn）
- 只写 `t_share_click_log`（卡片进入归因，不写 t_video_action_log；卡片视频实际播放走正常 exposure/play 上报）
- `videoId`/`shareUser`/`shareVisitor` 为卡片（分享者）侧数据：share_id 解析成功按 flag 填充，解析失败分别为 0/0/空串；`shareId` 原样保留（归因字段，非身份字段，保留在请求体）
- `shareId` 为空 → 忽略不入库；`@Async` 异步写入；IP 解析同 action 端点

---

### 五、定时任务服务 (8085)

独立后台服务，无 HTTP 端点，纯定时任务。从推荐服务拆分出来，职责单一。

```
job-service/
└── src/main/java/com/minispread/job/
    ├── JobServiceApplication.java  # @EnableScheduling，无 @RestController
    ├── config/RedisConfig.java     # Redis 连接配置
    ├── config/JacksonConfig.java   # ObjectMapper Bean（无 web 依赖，需手动声明）
    ├── dto/VideoFeature.java       # 特征缓存 JSON 结构
    └── schedule/
        ├── CountAggregateJob.java  # 每 5 分钟聚合 + 写热门 ZSet
        └── VideoFeatureJob.java    # 每 10 分钟写视频特征缓存
```

#### 定时任务逻辑

```
@Scheduled(fixedDelay=5min)
CountAggregateJob.aggregate()
  1. SELECT video_id, COUNT(*) FROM t_video_action_log WHERE action='play' GROUP BY video_id
  2. 按 video_id 汇总播放次数（share 已归因到 t_share_log，不再参与计数）
  3. INSERT INTO t_video_stat (id, play_count)
     VALUES (?,?) ON DUPLICATE KEY UPDATE play_count=VALUES(play_count)（新视频无统计行，纯 UPDATE 会漏写）
  4. SELECT v.id, COALESCE(s.play_count,0) AS play_count FROM t_video_info v
     LEFT JOIN t_video_stat s ON v.id = s.id WHERE v.status=1 ORDER BY play_count DESC LIMIT 100
  5. Redis ZADD video:popular (先 DEL 再批量 ZADD)
```

```
@Scheduled(fixedDelay=10min)
VideoFeatureJob.refreshFeatures()
  1. SELECT id, cate, keyword FROM t_video_info WHERE status = 1 AND id > ? ORDER BY id LIMIT ?
     （keyset 分页替代 OFFSET，避免遍历期间数据变动翻页错位）
  2. 每批 pipeline: SET video:feature:{id} {"cate":..,"keyword":..} EX 604800
     （只写 status=1，JSON 不含 status；下架视频陈旧 key 靠 TTL 过期 + 推荐侧 MySQL 复核兜底）
```

#### 依赖

| 依赖 | 用途 |
|------|------|
| JdbcTemplate | 读 t_video_action_log + upsert t_video_stat 计数 + 分页读 t_video_info |
| StringRedisTemplate | 写 Redis video:popular ZSet + video:feature:{id} 特征缓存 |
| Jackson (`jackson-databind`) | 视频特征 JSON 序列化 |
| MySQL 连接 | 同其他服务，共享 mini_spread 库 |
| Redis 连接 | 同推荐服务，共享 Redis |

#### 配置

```yaml
server:
  port: 8085

spring:
  application:
    name: job-service
  # 无 spring-boot-starter-web — 不启动 Tomcat
  main:
    web-application-type: none

job:
  aggregate:
    interval-ms: 300000  # 5 分钟
  feature:
    interval-ms: 600000  # 10 分钟
    batch-size: 500      # keyset 分页每批条数
    ttl-seconds: 604800  # 7 天
```

---

## 各服务详细设计

### 1. 用户服务 (8081)

登录时序（微信官方：openId 只能由服务端换取；一次请求内部决策）：
```
小程序 wx.login() → code → POST /api/user/login
  → code 非空 → 服务端 jscode2session → 真实 openId → 查/建 t_user → 签发 user token
  → 微信失败或 code 为空 → 后端生成 visitorId → 签发 visitor token
  → 双失败（visitorId 生成失败）→ HTTP 401
```

组件：
```
config/WechatProperties       # wechat.* 配置: appid/secret/超时（环境变量注入，带默认值）
config/AuthProperties         # mini-spread.auth.*: secret / user-token-ttl-seconds(7天) / visitor-token-ttl-seconds(24h) / visitor-id-length(12)
config/JwtUtil                # JWT 签发（jjwt 0.12，HS256，claims: sub/type/exp；type=user|visitor）
service/WechatService         # 调微信 jscode2session，RestTemplate 超时可配
exception/WechatApiException  # 微信调用失败业务异常（code 无效/secret 错误/超时等）→ 仅此类回落 visitor
exception/TokenIssueException # 凭证签发失败（visitorId 生成失败等）→ Controller 返回 HTTP 401
controller/UserController     # 一次请求内部决策签发 token；双失败返回 401 {code:401, message}
service/UserServiceImpl
  → code 非空 → WechatService.getOpenId(code)   ← 真实 openId
  → userMapper.selectOne(openId)
  → null? → new User(openId) → insert → isNew=true
  → 签发 user token → LoginResponse(token, isNew)
  → 微信失败 / code 为空 → SecureRandom 生成 visitorId → 签发 visitor token → LoginResponse(token, null)
```

### 2. 视频管理服务 (8082)

#### 文件存储：腾讯云 COS + CDN（私有 Bucket + 回源鉴权 + 下发 URL TypeD 鉴权）

视频和封面存储到腾讯云 COS（对象存储），Bucket 设为私有读写，通过 CDN 回源鉴权加速访问。代码统一走 COS SDK，dev/prod 通过 Spring Profile 切换不同 COS Bucket 配置。

下发 URL 防盗链：服务端返回前给 CDN URL 附加腾讯云 CDN「URL 鉴权 - 类型D」签名参数（admin-service 与 recommend-service 各自内置 `CdnUrlSigner`）：

```
URL:  https://<cdn域名>/<文件路径>?sign=<md5>&t=<十进制Unix秒>
md5 = MD5(鉴权密钥 + 文件路径 + 时间戳)   # 参数间无分隔符，文件路径以 / 开头
CDN 校验: t + 有效时长(控制台配置) >= 当前时间 且 md5 一致，否则 403
```

- 鉴权密钥 = 环境变量 `MINI_SPREAD_CDN_AUTH_KEY`（与 CDN 控制台主密钥一致，6~40 位字母数字），映射 `mini-spread.cdn.auth-key`；**为空则两服务启动失败**（fail-fast，防止 CDN 已开鉴权而后端忘配密钥导致所有下发 URL 静默 403）。
- 有效时长在 CDN 控制台配置（建议 ≥ 600 秒：feed 从下发到播放有间隔，管理后台列表预览也可能停留），代码侧只生成 `t=当前时间`。
- CDN 控制台 TypeD 时间戳格式必须选**十进制**；开启 TypeD 后 CDN 缓存自动忽略 sign/t 参数，不影响缓存命中率。

```
CosConfig (@ConfigurationProperties "mini-spread.cos")
  ├── secretId / secretKey  → 通过 .env 注入，不入 git
  ├── region / bucket       → 按环境配置不同 Bucket
  ├── cdnDomain             → CDN 域名，拼接返回给前端的 URL
  └── @Bean COSClient       → 全局单例，提供 COS API 调用

CdnUrlSigner (@Component, "mini-spread.cdn.auth-key")
  └── sign(cosKey)          → 返回带 sign/t 参数的完整 CDN URL
```

#### 上传流程：预签名 URL 前端直传

视频数据不经过 CVM，零带宽消耗。SecretKey 永远只在 CVM 内存中使用。

```
管理后台浏览器                    CVM (api.example.com)             腾讯 COS
   │                                  │                               │
   │─① POST /api/admin/video/prepare-upload ─→                        │
   │   {title, videoExt, coverExt}    │  用 SecretKey 生成            │
   │                                  │  10 分钟预签名 PUT URL         │
   │←② {videoKey, coverKey,          │                               │
   │     videoUploadUrl, coverUploadUrl}                              │
   │                                  │                               │
   │─③ PUT videoUploadUrl ──────────────────────────────────────────→│
   │─③ PUT coverUploadUrl ──────────────────────────────────────────→│
   │   (视频数据直传，不经过 CVM)                                      │
   │                                  │                               │
   │─④ POST /api/admin/video/save ──→│                               │
   │   {title,cate,keyword,tags,      │  写入 t_video_info            │
   │    videoKey, coverKey}           │  (status=0 未上架)            │
   │←⑤ {id: 1} ─────────────────────│                               │
```

#### 接口

```
AuthController
  POST /api/admin/login
    → 校验 username/password（从 yml 读取）
    → JwtUtil.generateToken(username)
    → return { token }

VideoAdminController
  POST   /api/admin/video/prepare-upload   # 获取预签名 URL
    → 接收 {title, videoExt, coverExt}
    → CosStorageService.generateKey() + generatePresignedUrl()
    → 返回 {videoKey, coverKey, videoUploadUrl, coverUploadUrl}

  POST   /api/admin/video/save             # 直传完成后保存记录
    → 接收 {title, cate, keyword, tags, videoKey, coverKey}
    → videoMapper.insert(Video) [status=0 未上架]
    → return { id }

  GET    /api/admin/video/list             # 分页列表 + 搜索
    → videoMapper.selectPageWithSearch()（id/title/cate/status 过滤）
    → CdnUrlSigner.sign(): CDN URL + TypeD 鉴权签名（sign/t）

  PUT    /api/admin/video/{id}             # 修改标题/分类/关键词/标签/封面（表单全量覆盖）

  POST   /api/admin/video/{id}/publish     # 发布

  POST   /api/admin/video/{id}/offline     # 下架

  POST   /api/admin/video/batch-upload     # 批量上传（CSV，网络地址模式）
    → 接收 CSV 文件（标题,分类,关键词,标签,封面URL,视频URL），入库 status=0
    → 仅支持 HTTP(S) URL，非 200 响应码直接报错
    → 逐行：下载 → putObject COS → insert MySQL（失败清理已传 COS 对象）
    → 返回 BatchUploadResult（success/failure 列表）
```

**VideoMapper 核心查询：**

```java
// 分页搜索 — ID 精确匹配 + 标题模糊搜索 + 分类精确匹配 + 状态过滤
@Select("<script>" +
    "SELECT * FROM t_video_info <where>" +
    "  <if test='id != null'> AND id = #{id} </if>" +
    "  <if test='title != null and title != \"\"'>" +
    "    AND title LIKE CONCAT('%', #{title}, '%') </if>" +
    "  <if test='cate != null and cate != \"\"'> AND cate = #{cate} </if>" +
    "  <if test='status != null'> AND status = #{status} </if>" +
    "</where> ORDER BY created_at DESC " +
    "LIMIT #{offset}, #{size} </script>")
List<Video> selectPageWithSearch(
    @Param("id") Long id,
    @Param("title") String title,
    @Param("cate") String cate,
    @Param("status") Integer status,
    @Param("offset") long offset,
    @Param("size") long size);

// 同样条件的 COUNT 查询
long countWithSearch(
    @Param("id") Long id,
    @Param("title") String title,
    @Param("cate") String cate,
    @Param("status") Integer status);
```

**管理端文件清单：**

| 文件 | 说明 |
|------|------|
| `config/CosConfig.java` | COS 配置类，读取密钥 + 创建 COSClient Bean |
| `config/JwtUtil.java` | JWT 生成、校验、解析工具类 |
| `config/JwtAuthInterceptor.java` | 拦截器：校验 `Authorization: Bearer <token>` |
| `config/WebMvcConfig.java` | 拦截器注册 + CORS 配置 |
| `storage/CosStorageService.java` | COS 上传（封面）+ 预签名 URL 生成 |
| `util/CdnUrlSigner.java` | CDN 下发 URL TypeD 鉴权签名（密钥空则启动失败） |
| `controller/AuthController.java` | `POST /api/admin/login` |
| `controller/VideoAdminController.java` | CRUD + 直传端点 |
| `dto/PrepareUploadRequest.java` | 直传：预签名请求 |
| `dto/PrepareUploadResponse.java` | 直传：预签名响应 |
| `dto/SaveVideoRequest.java` | 直传：保存记录请求 |

### 配置管理：.env + Spring Profile

所有敏感信息（数据库密码、COS 密钥等）通过 `.env` → Docker Compose `environment` → Spring `${}` 三级链路注入，不入 git。

**`.env` 文件（不入 git，模板见 `.env.example`）：**

```bash
# 运行模式（dev=本地, prod=生产）
SPRING_PROFILES_ACTIVE=prod

# MySQL（CVM 裸装，后续可切 TencentDB）
MYSQL_HOST=10.0.0.4
MYSQL_PORT=3306
MYSQL_DATABASE=mini_spread
MYSQL_USERNAME=mini_spread
MYSQL_PASSWORD=<密码>

# Redis（CVM 裸装，后续可切 TencentDB Redis）
REDIS_HOST=10.0.0.4
REDIS_PORT=6379
REDIS_PASSWORD=<密码>

# 腾讯云 COS
COS_SECRET_ID=AKIDxxxx
COS_SECRET_KEY=xxxx
COS_REGION=ap-guangzhou
COS_BUCKET=mini-spread-prod-1250000000
COS_CDN_DOMAIN=https://cdn.example.com
MINI_SPREAD_CDN_AUTH_KEY=<CDN TypeD 鉴权密钥，与 CDN 控制台一致>

# Nginx
NGINX_SERVER_NAME=api.example.com
NGINX_SSL_CERT=/etc/nginx/ssl/api.example.com.pem
NGINX_SSL_CERT_KEY=/etc/nginx/ssl/api.example.com.key

# 管理后台认证
ADMIN_USERNAME=admin
ADMIN_PASSWORD=<密码>
JWT_SECRET=<JWT密钥>

# 小程序端 JWT 鉴权（与上面的 JWT_SECRET 管理端使用不同的随机值）
MINI_SPREAD_AUTH_SECRET=<随机密钥>
```

**服务配置分层（每个服务 2 个配置文件，以 video-admin-service 为例）：**

- `application-dev.yml` — 本地开发（含所有默认值，可直接本地启动）
- `application-prod.yml` — 生产环境（无默认值，强制从环境变量读取）

### 3. 视频推荐服务 (8083)

```
config/AuthInterceptor        # 拦截 /api/video/**（WebMvcConfig 注册）: 校验 Bearer token
                              #   → 解析 sub/type 注入 request attribute（authUserId/authVisitorId/authType）
config/JwtUtil                # 验签解析（jjwt 0.12；过期由 jjwt 判定 ExpiredJwtException → 401）
config/AuthProperties         # mini-spread.auth.secret（与 user-service 共用同一密钥）
RecommendController
  GET /api/video/recommend
    → 身份从 request attribute 取（拦截器解析，非请求参数）
    → recommendService.getRecommend(userId, page, size, visitorId, shareId)
      步骤① 召回（只读 Redis）:
        → recallManager.recall() → 召回策略合并去重（视频 ID）
        → 并发读取 4 份去重 ZSet（user/visitor × exposure/history）→ 合并去重
        → 过滤已曝光/已下发（feed 语义）
      步骤①.5 特征过滤（只读 Redis）:
        → videoCache.getVideoFeatures(freshIds) 分批 MGET video:feature:{id}
        → cate ∈ valid-cates 白名单过滤（fail-closed）→ 取前 2*size 个
      步骤② 补全（读 MySQL）:
        → videoMapper.selectByIdsIn(2*size 个候选) → 按召回顺序重排 → 取前 size
        → CdnUrlSigner 拼 CDN 域名 + TypeD 鉴权签名 → VideoVO
        → 同步 ZADD 下发记录（只写最终下发的 id；user 优先，无 user 用 visitor，只写一个 key）
```

> 去重数据结构、召回策略与配置详见上文「三、视频推荐服务」API 设计。

### 4. 日志服务 (8084)

```
util/TokenPayloadParser        # 解析 Authorization Bearer token payload 取 sub/type（Base64+Jackson，不验签不验过期；
                               #   失败返回 null → 调用方不入库 + log.warn，HTTP 仍 200；log-service 无 auth 配置）
LogController
  POST /api/log/action
    → TokenPayloadParser.parse(Authorization) → 身份（user → userId=sub, visitor_id=''；visitor → userId=0, visitor_id=sub）
    → logService.process(userId, videoId, action, visitorId, ip)
      → 根据 action 类型路由到不同表:
        action = "login"  → loginLogMapper.insert(new LoginLog(userId, visitorId, ip))
        其他               → videoActionLogMapper.insert(new VideoActionLog(userId, videoId, action, visitorId, ip))
```

```java
@Async
public void process(Long userId, Long videoId, String action, String visitorId, String ip) {
    switch (action) {
        case "login"   → loginLogMapper.insert(new LoginLog(userId, visitorId, ip));
        default        → videoActionLogMapper.insert(new VideoActionLog(userId, videoId, action, visitorId, ip));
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
| `/videos/upload/batch` | BatchUploadPage | 是 | 批量上传（CSV 双模式） |

### 视频列表页 (VideoListPage)

```
┌─────────────────────────────────────────────────────────────────────────┐
│ 视频管理                                                                │
│                                                                         │
│ [视频ID] [标题...] [全部状态▾] [搜索] [重置]           [+ 上传视频]     │
│                                                                         │
│ ┌─────────────────────────────────────────────────────────────────────────┐ │
│ │ ID │ 标题 │ 分类 │ 关键词 │ 标签 │ 封面(▶) │ 状态   │ 上传时间         │ 编辑时间         │ 操作            │
│ ├─────────────────────────────────────────────────────────────────────────┤ │
│ │ 1  │ xxx  │ food │ 养生   │ 食疗 │ [▶封面] │ 已发布 │ 2026-07-24 14:30 │ 2026-07-24 15:10 │ [编辑] [下架]   │
│ │ 2  │ yyy  │      │        │      │ [▶封面] │ 未上架 │ 2026-07-23 09:12 │ 2026-07-23 09:12 │ [编辑] [发布]   │
│ └─────────────────────────────────────────────────────────────────────────┘ │
│                          < 1  2  3  ...  10 >                           │
└─────────────────────────────────────────────────────────────────────────┘
```

**列定义（10 列）：**

| 列名 | 字段 | 宽度 | 说明 |
|------|------|------|------|
| ID | `id` | 80px | 纯数字 |
| 标题 | `title` | 200px | 文本省略 |
| 分类 | `cate` | 90px | 分类ID 原文展示，文本省略 |
| 关键词 | `keyword` | 140px | 文本省略 |
| 标签 | `tags` | 140px | 文本省略 |
| 封面 | `coverUrl` | 120px | 缩略图 80x60，叠加 ▶ 图标，点击弹出 Modal 播放视频 |
| 状态 | `status` | 80px | `<Tag>` 已发布/未上架 |
| 上传时间 | `createdAt` | 180px | `YYYY-MM-DD HH:mm:ss` |
| 最后编辑时间 | `updatedAt` | 180px | `YYYY-MM-DD HH:mm:ss` |
| 操作 | — | 180px | 编辑 + 发布/下架按钮 |

**搜索栏（4 个过滤条件，均发送到后端）：**

| 控件 | 参数 | 说明 |
|------|------|------|
| Input（视频ID） | `id` | 纯数字，后端精确匹配 |
| Input（标题） | `title` | 文本，后端 LIKE 模糊匹配 |
| Input（分类） | `cate` | 分类ID 文本，后端精确匹配（无字典表，不做下拉） |
| Select（状态） | `status` | 全部/已发布(1)/未上架(0) |

**交互逻辑：**
- 初始加载 `GET /api/admin/video/list?page=1&size=10`，按 `createdAt` 倒排
- 搜索/过滤：重置页码为 1，带参数请求后端
- 重置：清空所有搜索条件，重新加载
- 点击 `[编辑]` → EditVideoModal 弹窗（修改标题/分类/关键词/标签/封面，表单全量提交）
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
      '/api': { target: 'http://localhost:8082', changeOrigin: true },
    },
  },
})
```

---

## 微信小程序前端设计 (wechat-app)

### config.js

```js
module.exports = {
  // 统一入口 — Nginx 反向代理后不再区分端口
  baseUrl: 'https://api.example.com',
  // wx.request 超时（毫秒）
  requestTimeout: 10000,

  // 启动自动流程获取凭证的轮数上限（每轮失败重试前重新 wx.login 取新 code）
  loginAttempts: 2,

  // 每次打开小程序的登录请求总硬上限（启动 + 401 重登 + 手动重试共用计数器；
  // 达到后本次打开永久拦截不再发登录请求，下次打开重置）
  maxLoginAttemptsPerSession: 5,

  // 推荐接口每页请求条数（feed 流分页 size）
  feedSize: 4,

  // share_id 版本号（0-f 单字符 hex；仅生成时使用，格式演进时递增；
  // 解析按 share_id 内 version 字段分发，旧版本持续支持，未知版本报错）
  shareIdVersion: 0
}
```

### utils/token.js（登录凭证）

```js
// Storage 只存一个 key: 'token'（JWT）；userId/visitorId 一律不持久化，按需从 token payload 解码
// saveToken(token) / clearToken()   — Storage 读写 + 内存缓存（身份缓存随 token 变化失效）
// getToken()                        — 读 token（Storage + 内存缓存）
// decodeToken(token)                — 解 base64url payload → {sub, type}（纯函数、不验签，
//                                      只读自己的 token；解析失败返回 null）
// getIdentity()                     — 解码 + 内存缓存，供 share_id 生成复用
```

### utils/shareId.js（分享ID）

```js
// share_id = version(1) + user_flag(1) + user_len(1) + user(变长) + video_len(1) + video(变长) + ts_len(1) + ts(变长)
// - version: 生成值来自 config.shareIdVersion；解析按该字段分发（当前仅实现 0，未知版本报错）
// - user_flag: 0 = user_id，1 = visitor_id（仅 0/1 已定义）
// - user 段: flag=0 为 user_id 的 hex；flag=1 为 visitor_id 原样（BASE62，含 g-z，不能按 hex 校验）
// - video 段: video_id 的 hex；ts 段: 10 位十进制秒级时间戳的 hex（实际 8-9 位）
// - 长度位均为 1 位 hex（段长 1-15）
// generateShareId({ videoId, ts? }): 身份从当前 token 解码（type=user → flag=0 + userId；type=visitor → flag=1 + visitorId），
//   不再接收外部传入的 userId/visitorId 参数；无 token/解码失败 → 返回 '' 并 console.error（不抛异常）；
//   ts 默认当前秒级时间戳
// parseShareId(shareId): 严格按位解析，任何不符合要求 → 失败返回 null 并 console.error（不抛异常）；
//   成功返回 { version, userFlag, userId, visitorId, videoId, ts }（flag=0 时 visitorId 为 null，反之亦然）
// 校验规则: 段长 1-15、id 为正整数且 ≤ 2^53-1（生成侧）、hex 段无前导 0、ts 还原后为 10 位十进制、
//   必须恰好消费完整串；hex 段大小写不敏感，BASE62 段大小写敏感
```

### utils/entry.js（入口场景）

```js
// 识别小程序入口来源: 分享卡片进入 / 主动打开（预留外部广告引流扩展）
// getEntryInfo(): 冷启动 wx.getLaunchOptionsSync() 为主，热启动被卡片拉起时
//   wx.getEnterOptionsSync() 兜底（enterOptions 的 query 含 share_id 时优先采用）
//   → { scene, query }
// classifyEntry(entry): 纯函数归类 —— query.share_id 存在 → 'share_card'；否则 'manual_open'
//   （预留: ad_traffic 外部广告/引流，后续按 scene/query 特征扩展）
// 主动打开（manual_open）暂不上报，字段已在新表预留
```

### utils/api.js

```js
// 统一 call(method, path, data)
// - 自动附 Authorization: Bearer <token>（实时读 utils/token.js）；不再附带任何明文身份参数
// - 401 处理（/api/user/login 自身除外）: 清 token → 调 app.runLoginFlow 静默重登（防抖:
//   并发 401 共享同一个重登 Promise）→ 重登成功（拿到新 token）后原请求自动重试一次；
//   重登失败原样 reject；重登是否发起由状态机会话限额决定（限额耗尽 → 直接 BLOCKED_PERMANENT）
// - /api/user/login 自身的 401 不触发自动重登（重试由状态机 loginAttempts 控制，避免重入）
// - 非 401 错误逻辑不变（statusCode===200 && code===200 判定）
function call(method, path, data) {
  return new Promise((resolve, reject) => {
    const currentToken = token.getToken()
    const header = { 'Content-Type': 'application/json' }
    if (currentToken) header.Authorization = 'Bearer ' + currentToken
    wx.request({ url: config.baseUrl + path, method,
      data: method === 'GET' ? undefined : data,
      timeout: config.requestTimeout, header, ... })
  })
}
```

### app.js（启动 + 登录流程，冷启动与 401 重登共用状态机）

```js
onLaunch:
  runLoginFlow(false)   // 每次打开走一遍（不再有独立的 user 登录 / visitor 注册两次请求）

runLoginFlow(isManualRetry)（启动自动流程 / 拦截态手动重试 / api.js 401 重登共用，防重入）:
  1. 查缓存 token → 命中直接恢复（跳过网络获取，不校验 exp，401 时再重登）→ 终态
  2. 未命中 → 串行 attemptLogin()，最多 loginAttempts(2) 轮（每轮重新 wx.login 取新 code）
       wx.login → code → 单次请求 POST /api/user/login {code}
       （服务端内部决策: user 优先，失败回落 visitor，见「一、用户服务」）
       成功: saveToken + 上报 login 日志（仅 type=user，reporter.report(0, 'login')）+ 解锁拦截态
       失败: 继续下一轮（code 一次性，每次重试重新 wx.login）
  3. 全部失败且无 token → 拦截（判定条件由「userId 与 visitorId 皆无」改为「无 token」）
       限额未耗尽 → BLOCKED（"请求异常，请稍后重试"+"再试一次"）
       限额耗尽   → BLOCKED_PERMANENT（按钮置灰，本次打开不再发起登录请求，下次打开重置）

凭证状态机（3 态）:
  有 token      — 终态: 缓存恢复或获取成功（身份类型由 decodeToken().type 区分，不参与流程分支）
  BLOCKED            — 拦截态: 无 token，可手动重试（额度 = 会话剩余限额）
  BLOCKED_PERMANENT  — 永久拦截态: 登录请求达到本次打开总硬限额，不再尝试（下次打开重置）

登录次数限额（每次打开硬上限）:
  _loginAttemptCount 随冷启动清零；每次发出登录请求（启动自动 / 401 触发 / 手动"再试一次"）计数 +1，
  **成功后不清零**（防「成功 → 马上 401 → 再重登」循环绕过限额）；达到 maxLoginAttemptsPerSession(5)
  → 本次打开不再发起任何登录请求，直接 BLOCKED_PERMANENT（按钮置灰），下次打开重置。
  启动自动流程每轮失败后最多 loginAttempts 轮即进入 BLOCKED（不等耗尽总预算），但已发出的请求照常计数；
  手动重试额度 = 会话剩余额度（剩余 > 0 按钮可用）

拦截态"再试一次"（retryLogin）: 重走 runLoginFlow 完整链路（含缓存复查）
  拦截态由 app 通知首页（onLoginBlocked / onLoginBlockedPermanently / onLoginReady 回调）

（无 onShow 补偿、无轮询；onHide/onShow 钩子已删除）
```

### utils/reporter.js

```js
function report(videoId, action) {
  // login 与视频无关，videoId 传 0；身份（userId/visitorId）由服务端从 Authorization token payload 解析，
  // 客户端零改动传递身份
  api.call('POST', '/api/log/action', { videoId: videoId || 0, action })
}
// reportShare({ videoId, shareId, entrySource })
//   → POST /api/log/share 写 t_share_log（分享次数不再统计）
// reportShareClick({ videoId, shareId, shareUser, shareVisitor, entrySource, scene })
//   → POST /api/log/share-click 写 t_share_click_log
//   （videoId/shareUser/shareVisitor 为卡片（分享者）侧数据，解析失败分别为 0/0/''）
// 均静默失败（catch 忽略），上报不阻塞 UI
```

### 页面 & 组件

| 文件 | 职责 |
|------|------|
| `pages/index` | swiper 纵向视频流，触底加载，切换时上报曝光；请求身份由 api.js 自动附的 token 承载（页面不拼身份参数）；无 token 时展示"请求异常，请稍后重试"拦截视图（"再试一次"按钮，会话限额耗尽后按钮置灰；app 通知进入/解锁） |
| `components/video-card` | 播放/暂停切换（抖音式：暂停居中 ▶、点画面暂停）、封面、拖拽进度条 + 时间显示（seek）、标题单行截断 + 底部渐变遮罩（标题底边与分享图标底边对齐） |
| `components/action-bar` | 分享按钮（`button open-type="share"` 调起微信分享面板，触发页面 onShareAppMessage；微信转发图标 + 「分享」标签，无计数展示；button 为原生组件，框架默认宽度需 `.action-bar .action-item` 双类选择器提权重置） |

### 核心交互的 API 调用映射

| 操作 | 调用 |
|------|------|
| 登录 | `api.call('POST', '/api/user/login', {code})`（一次请求，服务端决策签发 user/visitor token）+ type=user 时 `reporter.report(0, 'login')`（获取链路见 app.js 状态机） |
| 加载推荐视频流 | `api.call('GET', '/api/video/recommend?page=...&size=...')`（身份由 api.js 自动附的 `Authorization: Bearer <token>` 承载，服务端从 token 取 userId/visitorId 参与曝光/下发去重） |
| 滑动曝光 | `reporter.report(videoId, 'exposure')`（log-service 从 token 解析身份写日志 + 实时写 Redis 曝光 ZSet） |
| 播放 | `reporter.report(videoId, 'play')`（身份由服务端从 token 解析） |
| 分享 | 按钮 tap → 微信分享面板；页面 `onShareAppMessage` 生成 share_id → `reporter.reportShare(...)` 写分享表 → 卡片 `{title: '<标题>', path: '/pages/index/index?share_id=...', imageUrl: 合成分享图}`（分享次数不再统计）。合成图 = 封面右下角「N人看过」半透明胶囊角标（微信 API 不支持文字叠加，`utils/shareImage.js` 用隐藏 canvas 2d 预生成 5:4 图，当前视频出现时异步合成并按 videoId 缓存；playCount=0 或合成失败回退原封面；需将 CDN 域名加入 downloadFile 合法域名） |
| 点击分享卡片进入 | 首页 onLoad 识别入口（query 含 share_id）→ 登录状态机就绪后：parseShareId 严格校验 → `reporter.reportShareClick(...)` → `GET /api/video/info?videoId=` 卡片视频置首（失败忽略）→ `GET /api/video/recommend?shareId=` 列表追加其后（热启动经 onShow 接管，同一入口不重复执行） |

---

## 核心数据流

```
1. 小程序启动
   runLoginFlow（详见「微信小程序前端设计」章节，每次打开走一遍，冷启动与 401 重登共用）:
     查缓存 token → 命中直接恢复（无登录日志，不校验 exp，401 时再重登）→ 终态
     未命中 → 串行尝试获取，最多 loginAttempts(2) 轮 wx.login 取 code
       → 单次请求用户服务 :8081 POST /api/user/login {code}，服务端内部决策:
         code 有效 → jscode2session → 真实 openId → 新用户 INSERT t_user → 签发 user token（7 天）→ {token, isNew}
         code 为空/微信失败 → 后端生成 visitorId → 签发 visitor token（24 小时）→ {token}
         双失败 → HTTP 401
       → 成功 saveToken（仅存 token，身份按需从 payload 解码）；type=user 时上报 login 日志（t_login_log）
     全部失败且无 token → 拦截态提示"请求异常，请稍后重试"，"再试一次"手动重试（额度 = 会话剩余限额）
       登录请求达到本次打开总限额 maxLoginAttemptsPerSession(5) → 本次打开永久拦截（按钮置灰），下次打开重新走流程

2. 进入首页
   视频推荐服务 :8083 GET /api/video/recommend（api.js 自动附 Authorization: Bearer <token>，身份由服务端从 token 解析）
     → 并发读取 4 份去重数据（user/visitor × exposure/history ZSet）→ 合并去重
     → 召回候选 → 过滤 history → 取前 size 个
     → SELECT t_video_info v LEFT JOIN t_video_stat s ON v.id=s.id
       WHERE v.id IN (...) AND v.status=1 补全（计数 COALESCE 兜底 0）
     → 异步 ZADD user:history:{userId}（无 userId 用 visitor:history:{visitorId}，身份来自 token）+ 容量裁剪 + TTL 续期
     → 返回列表（视频/封面 URL 指向 CDN）

3. 用户行为上报
   日志服务 :8084 POST /api/log/action（身份从 Authorization token payload 解析，不验签不验过期；服务端解析客户端真实 IP）
     → 身份解析失败 → 不入库 + warn（HTTP 仍 200）
     → action="login"  → INSERT t_login_log（user_id/visitor_id 取自 token 解析）
     → 其他(action+videoId) → INSERT t_video_action_log（user_id/visitor_id 取自 token 解析）
     → action="exposure" → 额外实时写 Redis ZSet user/visitor:exposure:{id}（身份来自 token 解析；score=秒级时间戳，容量 500，TTL 7 天）

4. 管理员登录
   管理后台 → :8082 POST /api/admin/login → 返回 JWT token
     → 前端存储 token → 后续请求携带 Bearer token

5. 视频管理
   管理后台 → :8082 GET /api/admin/video/list (id/title/cate/status)
     → 渲染列表 + 分页（封面/视频 URL 指向 CDN）
   管理后台 → :8082 POST /api/admin/video/prepare-upload → 获取预签名 URL
   管理后台 → 直传 PUT 视频/封面到 COS（不经过 CVM）
   管理后台 → :8082 POST /api/admin/video/save → 保存数据库记录（status=0 未上架）
   管理后台 → :8082 PUT /api/admin/video/{id} → 编辑
   管理后台 → :8082 POST /api/admin/video/{id}/publish|offline → 发布/下架

6. 定时聚合（job-service 内部）
   @Scheduled 每 5 分钟
     → SELECT t_video_action_log 聚合
     → upsert t_video_stat 各计数
     → Redis ZADD video:popular（供推荐服务召回读取）

7. 热门候选池（job-service 维护，推荐服务召回读取）
   video:popular ZSet（top 100）→ 推荐服务召回策略直接读 ZSet，无独立热门接口

8. 分享与点击卡片进入
   分享: 用户点击分享按钮 → 微信分享面板（button open-type="share"）
     → 页面 onShareAppMessage 生成 share_id（当前用户身份 + 视频ID + 时间戳）
     → 上报: POST /api/log/share → t_share_log（分享次数不再统计）
     → 卡片下发: path=/pages/index/index?share_id=...，标题拼接播放次数，封面为视频封面

   点击卡片进入: 好友点击分享卡片 → 小程序启动（scene=1007/1008/1044，query 含 share_id）
     热启动（已在运行中被卡片拉起）onLoad 不重跑，由 onShow 接管：识别新 share_id 后重置 feed 重新走卡片流程，同一入口不重复执行
     → 首页识别卡片进入，暂不加载推荐 → app.js 登录状态机（缓存恢复 token / 单次凭证请求 user 优先 visitor 回落 / 拦截）
     → 身份就绪（onLoginReady）→ parseShareId 严格校验（仅前端格式校验，防坏数据不防伪造；
        解析出的是分享者数据，与当前用户身份严格区分）
     → POST /api/log/share-click → t_share_click_log（卡片 video_id，解析失败为 0）
     → GET /api/video/info?videoId= 卡片视频置首（失败/下架忽略）→ 补报曝光
     → GET /api/video/recommend?shareId=...（备用参数）列表追加其后 → 正常刷流
     → 卡片视频再次分享与正常分享逻辑一致（当前点击者身份 + 卡片视频ID 生成新 share_id）
```

---

## 服务间关系总结

```
┌──────────┐     ┌──────────┐     ┌──────────┐     ┌──────────┐     ┌──────────┐
│ 用户服务  │     │ 管理服务  │     │ 推荐服务  │     │ 日志服务  │     │ 任务服务  │
│  :8081   │     │  :8082   │     │  :8083   │     │  :8084   │     │  :8085   │
└──────────┘     └──────────┘     └──────────┘     └──────────┘     └──────────┘
     │                │                │                │                │
     └────────────────┴────────────────┴────────────────┴────────────────┘
                                      │
                               共享 MySQL
                               (各管各表)

无跨服务 REST 调用。
唯一定时任务：job-service @Scheduled 聚合日志 → 更新计数 → 写 Redis。
```

---

## 部署指南

### 环境要求

| 组件 | 本地开发 | 腾讯云 CVM 生产 |
|------|----------|-----------------|
| 操作系统 | macOS（Docker Desktop） | Ubuntu 22.04 |
| Docker | 20+ | 20+（`apt install docker.io`） |
| Docker Compose | v2 | v2 |
| Node.js | 20+ | 20+（管理后台 `npm run build` 用，Vite 8 要求 ≥20.19） |
| MySQL | 8.x（Docker 或裸装） | 8.x（CVM 裸装 / TencentDB） |
| Redis | 7.x（Docker 或裸装） | 7.x（CVM 裸装 / TencentDB Redis） |
| 域名 | — | 已备案域名，DNS 指向 CVM 公网 IP |
| SSL 证书 | 自签名（本地） | 腾讯云 CDN 免费证书 或 Let's Encrypt |

### 本地开发部署

#### 1. 准备 MySQL 和 Redis

```bash
# 使用 Docker（推荐）
docker run -d --name mysql-dev -p 3306:3306 \
  -e MYSQL_ROOT_PASSWORD=root \
  -e MYSQL_DATABASE=mini_spread \
  mysql:8.0

docker run -d --name redis-dev -p 6379:6379 redis:7-alpine
```

#### 2. 初始化数据库

```bash
mysql -h127.0.0.1 -uroot -proot mini_spread < backend/data/schema.sql
```

#### 3. 配置 .env

```bash
cp .env.example .env
# 编辑 .env，填入腾讯云 COS 密钥（本地也用 COS）
# SPRING_PROFILES_ACTIVE=dev 使用开发 Bucket
```

#### 4. 生成 SSL 证书（本地开发）

```bash
mkdir -p config/ssl
openssl req -x509 -newkey rsa:2048 \
  -keyout config/ssl/api.example.com.key \
  -out config/ssl/api.example.com.pem \
  -days 3650 -nodes -subj "/CN=api.example.com"
```

#### 5. 构建并启动后端

```bash
# Docker Compose 一键构建并启动所有服务
docker compose up -d --build
```

> 首次构建较慢（~10-30 分钟），因为 Maven 需下载 Spring Boot 全部依赖。
> 每个服务的 `settings.xml` 配置了阿里云 Maven 镜像加速下载。

#### 6. 启动前端

```bash
# 管理后台
cd frontends/video-admin-web && npm install && npm run dev
# → http://localhost:5173

# 微信小程序
# 用微信开发者工具打开 frontends/wechat-app 目录
```

#### 7. 验证

```bash
# 检查 5 个服务健康状态
# 先拿 token（code 为空/无效回落 visitor token，返回 {code:200, data:{token}} 即说明用户服务已起）
TOKEN=$(curl -s -X POST http://localhost:8081/api/user/login -H 'Content-Type: application/json' -d '{}' | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
curl -H "Authorization: Bearer $TOKEN" 'http://localhost:8083/api/video/recommend?page=1&size=4'  # 推荐服务（需 token，缺/坏/过期 → HTTP 401）
curl http://localhost:8082/api/admin/video/list?page=1  # 管理服务
curl -X POST http://localhost:8084/api/log/action \
  -H 'Content-Type: application/json' \
  -H "Authorization: Bearer $TOKEN" \
  -d '{"videoId":1,"action":"play"}'  # 日志服务（不鉴权仅解析；无 token 解析失败不入库 + warn，HTTP 仍 200）

# Nginx 验证（需先配置 hosts: 127.0.0.1 api.example.com）
curl -k -H "Authorization: Bearer $TOKEN" https://api.example.com/api/video/recommend?page=1
```

---

### 腾讯云 CVM 部署（生产）

#### 1. CVM 初始化

```bash
# 系统：Ubuntu 22.04
# 安全组入站规则（腾讯云控制台，默认拒绝，仅放行以下）：
#   22   TCP   <本地公网IP>/32   允许   # 仅自己出口 IP 可 SSH；家宽 IP 会变，被锁时用 VNC 控制台改规则
#   80   TCP   0.0.0.0/0        允许   # Nginx 容器
#   443  TCP   0.0.0.0/0        允许   # Nginx 容器
#   3306、6379 不放行：同机容器经 CVM 内网 IP 访问宿主机不经过安全组，无需放行（公网管理数据库请走 SSH 隧道）

# 仅需安装 Docker 和 Node.js 20+（JDK/Maven 在构建镜像内，无需装）
apt install -y docker.io docker-compose-v2

# 安装 Node.js 20（Vite 8 要求 ≥20.19）
curl -fsSL https://deb.nodesource.com/setup_20.x | bash -
apt install -y nodejs
systemctl enable --now docker
```

> JDK 和 Maven 在 Docker 构建阶段由 `maven:3.9-eclipse-temurin-8` 镜像提供，Nginx 由 `nginx:alpine` 容器运行，**均不依赖宿主机**。只有 Node.js 需要装在宿主机（管理后台构建产物 `dist/` 不在容器内）。

#### 2. 安装和配置 MySQL

```bash
apt install -y mysql-server
systemctl enable --now mysql

# Ubuntu 的 MySQL root 默认走 auth_socket 插件，sudo 免密进入
sudo mysql <<SQL
CREATE DATABASE mini_spread CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'mini_spread'@'%' IDENTIFIED BY '<强密码>';
GRANT ALL ON mini_spread.* TO 'mini_spread'@'%';
FLUSH PRIVILEGES;
SQL

# 容器经 CVM 内网 IP 访问宿主机，Ubuntu 默认只监听 127.0.0.1，必须放开
# 公网防护依赖安全组（默认拒绝），bind-address 只决定监听范围
sed -i 's/^bind-address.*/bind-address = 0.0.0.0/' /etc/mysql/mysql.conf.d/mysqld.cnf
systemctl restart mysql

# 导入表结构
mysql -umini_spread -p mini_spread < backend/data/schema.sql
```

#### 3. 安装和配置 Redis

```bash
# Ubuntu 22.04 官方源只有 Redis 6.x，项目要求 7.x，使用 Redis 官方 PPA
add-apt-repository -y ppa:redislabs/redis
apt update && apt install -y redis-server

# 配置密码 + 放开监听（原因同 MySQL）
sed -i 's/^# requirepass .*/requirepass <强密码>/' /etc/redis/redis.conf
sed -i 's/^bind 127.0.0.1.*/bind 0.0.0.0/' /etc/redis/redis.conf

systemctl enable --now redis-server
```

#### 4. 配置 .env（生产）

```bash
cp .env.example .env
# 编辑 .env:
#   SPRING_PROFILES_ACTIVE=prod
#   MYSQL_HOST=10.0.0.4            # CVM 内网 IP（容器在桥接网络，连不到宿主机 127.0.0.1，必须用内网 IP）
#   MYSQL_PASSWORD=<密码>
#   REDIS_HOST=10.0.0.4            # CVM 内网 IP（原因同 MySQL: 容器在桥接网络，连不到宿主机 127.0.0.1）
#   REDIS_PASSWORD=<密码>
#   COS_SECRET_ID/KEY=实际密钥
#   COS_CDN_DOMAIN=https://cdn.example.com
#   NGINX_SERVER_NAME=api.example.com     # 修改为实际域名
#   NGINX_SSL_CERT=/etc/nginx/ssl/api.example.com.pem
#   NGINX_SSL_CERT_KEY=/etc/nginx/ssl/api.example.com.key
#   ADMIN_USERNAME/PASSWORD=管理账号
#   JWT_SECRET=随机生成
```

> 域名和 SSL 证书路径直接改 `.env` 即可，无需再修改 Nginx 配置文件。

#### 5. 部署 SSL 证书（如需 Nginx 直接处理 HTTPS）

```bash
mkdir -p config/ssl
# 将真实证书文件放入 config/ssl/ 目录
#   证书文件  → config/ssl/你的域名.pem
#   私钥文件  → config/ssl/你的域名.key
# 确保 .env 中的 NGINX_SSL_CERT / NGINX_SSL_CERT_KEY 路径匹配
```

> **推荐方案**：在腾讯云 CDN 控制台申请免费 SSL 证书，CDN 节点做 HTTPS 终止，源站 Nginx 只监听 80 端口。此时可修改 `config/nginx.conf` 去除 HTTPS server block。

#### 6. 构建管理后台

```bash
cd frontends/video-admin-web && npm install && npm run build && cd ../..
```

#### 7. 启动服务

```bash
# 构建并启动所有容器
docker compose build
docker compose up -d

# 查看日志
docker compose logs -f

# 检查状态
docker compose ps
```

#### 8. 验证生产部署

```bash
# 健康检查（先拿 token: code 为空回落 visitor token）
TOKEN=$(curl -s -X POST https://api.example.com/api/user/login -H 'Content-Type: application/json' -d '{}' | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
curl -H "Authorization: Bearer $TOKEN" 'https://api.example.com/api/video/recommend?page=1&size=4'  # 推荐服务需 token
curl https://api.example.com/api/admin/video/list?page=1

# 管理后台访问
# https://api.example.com/admin/
```

#### 9. （可选加固）启用 ufw 系统防火墙

安全组之外的第二道防线（系统层）。当前生产仅靠安全组防护，可后续再启用。

```bash
# 顺序很重要：先放行所有必要规则，最后才 enable，否则 SSH/业务会断
# 1) SSH：仅放行自己的出口 IP（被锁时用腾讯云 VNC 控制台改安全组）
ufw allow from <本地公网IP> to any port 22 proto tcp

# 2) 容器访问宿主机 MySQL/Redis：Docker 桥接网段，漏掉这步业务会断
ufw allow from 172.16.0.0/12 to any port 3306 proto tcp
ufw allow from 172.16.0.0/12 to any port 6379 proto tcp

# 3) Docker 桥接转发依赖 FORWARD 放行
sed -i 's/^DEFAULT_FORWARD_POLICY=.*/DEFAULT_FORWARD_POLICY="ACCEPT"/' /etc/default/ufw

# 4) 默认拒绝所有入站，然后启用
ufw default deny incoming
ufw enable
ufw status
```

> Docker 发布的端口（Nginx 的 80/443）走 iptables NAT，不受 ufw 规则管控，无需放行；ufw 在这里保护的是 MySQL/Redis 等宿主机裸装服务。

---

### 服务端口一览

| 环境 | 入口 | 用户服务 | 管理服务 | 推荐服务 | 日志服务 | 定时任务 |
|------|------|----------|----------|----------|----------|----------|
| 本地开发 | 各端口直连 | :8081 | :8082 | :8083 | :8084 | :8085（内部） |
| CVM 生产 | Nginx :443 | 内网 :8081 | 内网 :8082 | 内网 :8083 | 内网 :8084 | 内网 :8085 |

### COS Bucket 准备

无论本地还是 CVM，都需要在腾讯云控制台配置：

1. 创建 COS Bucket，**私有读写**权限
2. 配置 CDN 加速域名，开启**回源鉴权**（CDN 使用 COS 授权访问私有 Bucket）
3. 获取 SecretId/SecretKey（[CAM 访问管理](https://console.cloud.tencent.com/cam/capi)）
4. 填入 `.env` 的 `COS_SECRET_ID` / `COS_SECRET_KEY` / `COS_CDN_DOMAIN`
5. CDN 控制台开启**URL 鉴权（类型D）**：主密钥与 `.env` 的 `MINI_SPREAD_CDN_AUTH_KEY` 一致，时间戳格式选**十进制**，有效时长 ≥ 600 秒
6. 填入 `.env` 的 `MINI_SPREAD_CDN_AUTH_KEY`（admin-service / recommend-service 启动必填，空则启动失败）

> **私有 Bucket 访问链路**：
> - **上传**：CVM 生成预签名 PUT URL → 前端直传 COS（SecretKey 不出 CVM）
> - **下载/播放**：前端请求带 TypeD 签名参数的 CDN URL → CDN 校验 sign/t（过期或签名不符 → 403）→ 回源鉴权从 COS 拉取 → 返回给客户端
> - COS Bucket 不对外开放，所有读请求经 CDN 鉴权访问

---

## 边界与约束

| 项 | 说明 |
|------|------|
| 服务独立 | 5 个服务无互调，各自启动不依赖其他服务 |
| 共享数据库 | 5 个服务连同一 MySQL，各管各表，推荐服务只读 t_video_info + t_video_stat |
| 计数最终一致 | 由 job-service 定时任务聚合 t_video_action_log，有 5 分钟延迟 |
| Redis 降级 | 推荐服务 Redis 读取失败降级为空集（不阻塞推荐）；日志服务曝光写入失败仅告警 |
| 日志异步 | `@EnableAsync` + `@Async`，不阻塞前端响应 |
| COS 安全 | Bucket 私有读写，CDN 回源鉴权访问，预签名 URL 上传；下发 CDN URL 带 TypeD 鉴权签名（`MINI_SPREAD_CDN_AUTH_KEY`，空则两服务启动失败） |
| 文件上传 | 视频数据不经过 CVM（预签名 URL 直传 COS），零带宽消耗 |
| 端口 | Nginx 80/443 对外；应用 8081-8085 仅内网 |
| 管理端认证 | 单账号（.env 配置），JWT 24h 过期，localStorage 存储 |
| 认证范围 | 管理端 `/api/admin/**` 需 JWT（jjwt 0.12，24h）；小程序读取路径 `/api/video/**` 需 token（缺/坏/过期 → HTTP 401）；`/api/user/login` 免鉴权（微信失败回落 visitor，双失败 401）；上报 `/api/log/**` 不鉴权仅解析身份 |
| 上报链路不设防 | 上报（`/api/log/**`）token 不验签不验过期，伪造上报（刷播放数/污染他人曝光 ZSet）仍可行——属接受风险；防身份伪造只覆盖读取路径（`/api/video/**`） |
| 文件大小 | 视频 ≤ 100MB，封面 ≤ 5MB |
| 分页限制 | 默认每页 10 条 |
| 配置管理 | .env → Docker Compose env → Spring ${}；敏感信息不入 git |
| MySQL/Redis | CVM 裸装（不在 Docker），后续可平滑迁移 TencentDB |
| SecretKey 安全 | 永不出 CVM，仅在签名那一刻使用，签名 URL 10 分钟过期 |
| SSL 证书 | `config/ssl/` 已加入 .gitignore，永不入库 |
| Nginx 配置 | 模板化（config/nginx.conf，Compose 挂载为模板 envsubst 替换），域名/证书路径通过 .env 注入 |
