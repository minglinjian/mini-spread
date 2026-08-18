# mini-spread 腾讯云 CVM + COS + CDN 重新设计

- 状态：已实现（2026-08-18 归档标注）

## 概述

将 mini-spread 从本地 Docker 开发环境迁移到腾讯云生产环境，核心变更：

- 后端服务部署到腾讯云 CVM（Docker Compose）
- 封面/视频存储从本地文件系统迁移到腾讯 COS + CDN
- MySQL 和 Redis 裸装在 CVM（后续可平滑迁移到 TencentDB）
- 所有配置通过配置文件 + `.env` 管理，敏感信息不入 git

---

## 部署拓扑

```
用户浏览器 / 微信小程序
        │
        ▼
   HTTPS (备案域名)
        │
   ┌────┴──────────────────────┐
   │  CDN (cdn.example.com)    │──── 封面/视频 ────▶ 腾讯 COS (公共读)
   └───────────────────────────┘
        │
   ┌────┴────────────────────────────────────────────┐
   │  CVM (Nginx 反向代理)                             │
   │  api.example.com                                  │
   │                                                   │
   │  /api/user/*    → user-service:8081               │
   │  /api/admin/*   → video-admin-service:8082        │
   │  /api/video/*   → video-recommend-service:8083    │
   │  /api/log/*     → log-service:8084                │
   │                                                   │
   │  ┌───────────────────────────────────────────┐   │
   │  │ Docker Compose (仅应用服务)                 │   │
   │  │  - user-service              :8081        │   │
   │  │  - video-admin-service       :8082        │   │
   │  │  - video-recommend-service   :8083        │   │
   │  │  - log-service               :8084        │   │
   │  │  - nginx                     :80,:443     │   │
   │  └───────────────────────────────────────────┘   │
   │                                                   │
   │  CVM 裸装（非容器化）                               │
   │  - MySQL 8.x   :3306                              │
   │  - Redis 7.x   :6379                              │
   └───────────────────────────────────────────────────┘
```

### 设计原则

1. **代码只有一套** — 永远走 COS SDK，dev/prod 只换配置文件
2. **MySQL/Redis 不在 Docker 中** — 裸装在 CVM，后续切 TencentDB 只改连接地址
3. **URL 由配置拼接** — CDN 域名从配置文件读取，不硬编码
4. **敏感信息不外泄** — `.env` 文件不入 git

---

## 配置管理体系

### 文件结构

```
mini-spread/
├── .env.example                         # 配置模板（可入 git）
├── .env                                 # 实际配置（不入 git）
├── docker-compose.yml                   # 编排 + 环境变量引用
├── config/
│   ├── nginx.conf                       # Nginx HTTPS + 反向代理
│   └── ssl/                             # SSL 证书
│       ├── api.example.com.pem
│       └── api.example.com.key
│
├── backend/
│   ├── video-admin-service/src/main/resources/
│   │   ├── application.yml              # 公共配置
│   │   ├── application-dev.yml          # 开发环境 COS 配置
│   │   └── application-prod.yml         # 生产环境 COS 配置
│   │
│   ├── video-recommend-service/src/main/resources/
│   │   ├── application.yml
│   │   ├── application-dev.yml
│   │   └── application-prod.yml
│   │
│   ├── user-service/src/main/resources/
│   │   ├── application.yml
│   │   ├── application-dev.yml
│   │   └── application-prod.yml
│   │
│   └── log-service/src/main/resources/
│       ├── application.yml
│       ├── application-dev.yml
│       └── application-prod.yml
```

### `.env` 文件（不入 git）

```bash
# ============ MySQL（CVM 裸装）============
MYSQL_HOST=10.0.0.4
MYSQL_PORT=3306
MYSQL_DATABASE=mini_spread
MYSQL_USERNAME=mini_spread
MYSQL_PASSWORD=<生产密码>

# ============ Redis（CVM 裸装）============
REDIS_HOST=10.0.0.4
REDIS_PORT=6379
REDIS_PASSWORD=<Redis密码>

# ============ 腾讯 COS ============
COS_SECRET_ID=AKIDxxxx
COS_SECRET_KEY=xxxx
COS_REGION=ap-guangzhou
COS_BUCKET=mini-spread-prod-1250000000
COS_CDN_DOMAIN=https://cdn.example.com

# ============ 域名 ============
ADMIN_BASE_URL=https://api.example.com
```

### 各服务 `application.yml` 统一模式

所有服务使用 Spring `${ENV_VAR:默认值}` 占位符，本地有默认值，生产通过 Docker Compose `environment` 注入。

#### video-admin-service `application.yml`（公共）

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
    secret-id: ${COS_SECRET_ID}
    secret-key: ${COS_SECRET_KEY}
    region: ${COS_REGION:ap-guangzhou}
    bucket: ${COS_BUCKET}
    cdn-domain: ${COS_CDN_DOMAIN}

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

#### video-admin-service `application-dev.yml`

```yaml
mini-spread:
  cos:
    secret-id: ${COS_SECRET_ID:test-id}
    secret-key: ${COS_SECRET_KEY:test-key}
    region: ap-guangzhou
    bucket: mini-spread-dev-1250000000
    cdn-domain: https://mini-spread-dev-1250000000.cos.ap-guangzhou.myqcloud.com
```

#### video-admin-service `application-prod.yml`

```yaml
mini-spread:
  cos:
    secret-id: ${COS_SECRET_ID}
    secret-key: ${COS_SECRET_KEY}
    region: ${COS_REGION}
    bucket: ${COS_BUCKET}
    cdn-domain: ${COS_CDN_DOMAIN}

server:
  port: 8082

spring:
  datasource:
    url: jdbc:mysql://${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DATABASE}?useSSL=true&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
    username: ${MYSQL_USERNAME}
    password: ${MYSQL_PASSWORD}
```

#### video-recommend-service `application.yml`（公共）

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

#### user-service / log-service `application.yml`

```yaml
server:
  port: 8081  # 或 8084

spring:
  application:
    name: user-service  # 或 log-service
  datasource:
    url: jdbc:mysql://${MYSQL_HOST:localhost}:${MYSQL_PORT:3306}/${MYSQL_DATABASE:mini_spread}?useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
    username: ${MYSQL_USERNAME:root}
    password: ${MYSQL_PASSWORD:root}
    driver-class-name: com.mysql.cj.jdbc.Driver
  jackson:
    date-format: yyyy-MM-dd HH:mm:ss
    time-zone: Asia/Shanghai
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

`application-dev.yml` 和 `application-prod.yml` 仅包含各自的数据源密码等差异项，其余继承公共 `application.yml`。

---

## COS 存储层设计

### 改动范围

仅 **video-admin-service** 引入 COS SDK (`cos_api`)，其他服务不碰文件存储。

### 代码结构

```
video-admin-service/
└── src/main/java/com/minispread/admin/
    └── storage/
        ├── CosStorageService.java       # COS 存储实现
        └── CosConfig.java               # COS 配置类 (@ConfigurationProperties)
```

### CosConfig

```java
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
    // getters...
}
```

### CosStorageService

```java
@Service
public class CosStorageService {

    private final COSClient cosClient;
    private final CosConfig cosConfig;

    public String saveVideo(MultipartFile file) {
        String key = "videos/" + UUID.randomUUID() + ".mp4";
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentType("video/mp4");
        metadata.setContentLength(file.getSize());
        cosClient.putObject(cosConfig.getBucket(), key, file.getInputStream(), metadata);
        return key;
    }

    public String saveCover(MultipartFile file) {
        String key = "covers/" + UUID.randomUUID() + ".jpg";
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentType("image/jpeg");
        metadata.setContentLength(file.getSize());
        cosClient.putObject(cosConfig.getBucket(), key, file.getInputStream(), metadata);
        return key;
    }

    public void delete(String key) {
        cosClient.deleteObject(cosConfig.getBucket(), key);
    }
}
```

返回值为 COS key（如 `videos/abc.mp4`），存入数据库 `t_video.cover_path` / `file_path`。

### 预签名上传 URL（前端直传 COS）

CosStorageService 同时提供预签名 URL 生成能力，支持前端直传 COS——视频数据不经过 CVM，零带宽消耗。

```java
@Service
public class CosStorageService {

    // ... saveVideo / saveCover / delete 同上 ...

    /**
     * 生成预签名上传 URL
     * SecretKey 永远只在 CVM 内存中使用，不离开服务端
     */
    public URL generatePresignedUrl(String key, Date expiration) {
        return cosClient.generatePresignedUrl(
                cosConfig.getBucket(), key, expiration, HttpMethodName.PUT);
    }

    /** 生成唯一 COS key */
    public String generateKey(String dir, String extension) {
        return dir + "/" + UUID.randomUUID().toString() + extension;
    }
}
```

### 上传流程（直传方案 vs 服务端中转）

```
┌────────────────────────────────────────────────────────────────────┐
│  直传方案（推荐）                        服务端中转（旧，已废弃）       │
│                                                                    │
│  浏览器                    COS          浏览器          CVM    COS  │
│   │                         │            │              │      │   │
│   │─① prepare-upload ──→ CVM            │─ multipart ──→│      │   │
│   │←② {key, presignedUrl}              │              │ COS  │   │
│   │                         │            │              │ SDK  │   │
│   │──③ PUT video ─────────→│            │              └──────│─→ │
│   │──③ PUT cover ─────────→│            │←④ {id} ──────│      │   │
│   │                         │            │                     │   │
│   │─④ POST /save ────────→ CVM          │                     │   │
│   │←⑤ {id} ────────────────│            │                     │   │
│                                                                    │
│  视频数据: 0 字节经过 CVM                视频数据: 全部经过 CVM       │
└────────────────────────────────────────────────────────────────────┘
```

**直传三步流程：**
1. `POST /api/admin/video/prepare-upload` — 浏览器发送 `{title, videoExt, coverExt}`，CVM 用 SecretKey 生成 10 分钟有效的预签名 PUT URL，返回 COS key + URL
2. 浏览器 `PUT` 视频和封面到预签名 URL — 数据直传 COS，不经过 CVM
3. `POST /api/admin/video/save` — 浏览器通知 CVM 保存 `{title, videoKey, coverKey}` 到数据库

**安全设计：**
- SecretKey 永不离开 CVM，仅在签名那一刻使用
- 预签名 URL 10 分钟过期，泄露影响有限
- `prepare-upload` 和 `save` 端点走 JWT 认证（`/api/admin/**`），只有管理员可用

### URL 生成

URL 不在存储层生成，由 Service 层返回给 Controller 前拼接。由于 dev/prod 都走 COS，直接读 `cdn-domain` 配置：

```java
// VideoAdminService
public VideoVO toVO(Video video) {
    String cdn = cosConfig.getCdnDomain();   // https://cdn.example.com
    video.setCoverUrl(cdn + "/" + video.getCoverPath());
    video.setVideoUrl(cdn + "/" + video.getFilePath());
    return video;
}
```

推荐服务同理，通过 `mini-spread.cdn-domain` 配置拼接视频 URL 返回给小程序。

### 删除不再需要的代码

| 文件 | 操作 |
|------|------|
| `storage/FileStorageService.java` | 删除（原接口） |
| `config/WebMvcConfig.java` 中 `addResourceHandlers` | 删除 `/uploads/**` 映射 |
| `docker-compose.yml` 中 admin-service 的 `volumes` | 删除 `uploads/` bind mount |

---

## Docker Compose 编排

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

**关键变化**：
- 应用服务用 `expose` 替代 `ports`，端口不暴露到宿主机，仅 Docker 内部网络可达
- 移除 MySQL/Redis 服务定义
- 删除 admin-service 的 `volumes`（uploads）
- 新增 Nginx 服务
- 所有服务添加 `restart: always`

---

## Nginx 配置

### `config/nginx.conf`

```nginx
upstream user-service      { server user-service:8081; }
upstream admin-service     { server video-admin-service:8082; }
upstream recommend-service { server video-recommend-service:8083; }
upstream log-service       { server log-service:8084; }

server {
    listen 80;
    server_name api.example.com;
    return 301 https://$host$request_uri;
}

server {
    listen 443 ssl http2;
    server_name api.example.com;

    ssl_certificate     /etc/nginx/ssl/api.example.com.pem;
    ssl_certificate_key /etc/nginx/ssl/api.example.com.key;
    ssl_protocols       TLSv1.2 TLSv1.3;
    ssl_ciphers         HIGH:!aNULL:!MD5;

    client_max_body_size 100m;

    # 用户服务 — 登录/注册
    location /api/user/ {
        proxy_pass http://user-service/api/user/;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

    # 视频管理服务 — CRUD + 上传 + JWT 认证
    location /api/admin/ {
        proxy_pass http://admin-service/api/admin/;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

    # 视频推荐服务 — 推荐列表 + 热门视频
    location /api/video/ {
        proxy_pass http://recommend-service/api/video/;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

    # 日志服务 — 行为上报
    location /api/log/ {
        proxy_pass http://log-service/api/log/;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

    # 管理后台前端静态文件（生产构建产物）
    location /admin/ {
        alias /usr/share/nginx/html/admin/;
        try_files $uri $uri/ /admin/index.html;
    }
}
```

### 管理后台生产部署

`npm run build` 产出 `dist/`，部署时挂载到 Nginx 容器：

```yaml
# nginx 服务 volumes 中增加:
- ./frontends/video-admin-web/dist:/usr/share/nginx/html/admin:ro
```

---

## 前端调整

### 微信小程序 — `frontends/wechat-app/config.js`

```js
/**
 * 后端服务地址配置
 *
 * 开发环境: 本地 Docker — http://localhost:8081-8084
 * 生产环境: CVM Nginx — https://api.example.com
 *
 * 视频/封面 URL 由服务端拼接 CDN 地址返回，前端无需拼接。
 */
module.exports = {
  // 统一入口（Nginx 反向代理后不再区分端口）
  baseUrl: 'https://api.example.com',

  // CDN 地址（仅用于直连场景，通常无需使用）
  cdnUrl: 'https://cdn.example.com',
}
```

### 微信小程序 — `frontends/wechat-app/utils/api.js`

```js
const config = require('../config')

function call(method, path, data) {
  return new Promise((resolve, reject) => {
    wx.request({
      url: config.baseUrl + path,
      method: method,
      data: data,
      success: res => resolve(res.data),
      fail: reject
    })
  })
}
```

不再需要区分 `userServiceUrl` / `adminServiceUrl` 等多地址——走 Nginx 统一入口。

### PC 管理后台 — `frontends/video-admin-web/vite.config.ts`

本地开发不变，通过 Vite proxy 连本地 Docker 服务：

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
    },
  },
});
```

---

## 数据库

### 表结构不变

与 [原设计](../design.md) 一致，但 `t_video.cover_path` 和 `file_path` 的含义从"本地路径"变为"COS key"：

| 字段 | 原含义 | 新含义 | 示例 |
|------|--------|--------|------|
| `cover_path` | 本地相对路径 | COS key | `covers/uuid.jpg` |
| `file_path` | 本地相对路径 | COS key | `videos/uuid.mp4` |

前端拿到的 URL 由服务端拼接：`{cdn-domain}/{key}` → `https://cdn.example.com/videos/uuid.mp4`

### schema.sql 更新

```sql
CREATE TABLE t_video (
    -- ... 其他字段不变
    cover_path VARCHAR(512) COMMENT 'COS key：封面图存储路径',
    file_path  VARCHAR(512) COMMENT 'COS key：视频文件存储路径',
    -- ...
);
```

---

## MySQL/Redis 迁移到 TencentDB

### 设计目标

迁移只改配置，不动代码。

### MySQL 迁移路径

| 阶段 | MYSQL_HOST | 说明 |
|------|------------|------|
| 初期 | `10.0.0.4`（CVM 内网 IP） | MySQL 裸装在 CVM |
| 迁后 | `10.0.x.x`（TencentDB 内网 IP） | 腾讯云 MySQL 内网地址 |

**前提**：TencentDB 实例需与 CVM 在同一 VPC 同一可用区，保证内网互通。

**步骤**：
1. 腾讯云控制台创建 TencentDB MySQL 8.x 实例
2. DTS 在线迁移数据（或 `mysqldump` + 导入）
3. 修改 `.env` 中 `MYSQL_HOST` 为 TencentDB 内网地址
4. `docker compose down && docker compose up -d` 重启应用

### Redis 同理

| 阶段 | REDIS_HOST | 说明 |
|------|------------|------|
| 初期 | `10.0.0.4`（CVM 内网 IP） | Redis 裸装在 CVM |
| 迁后 | `10.0.x.x`（TencentDB Redis 内网 IP） | 腾讯云 Redis 内网地址 |

**零代码改动**——Spring Boot 连接 CVM 本地 MySQL/Redis 和连接 TencentDB 完全一致，都是标准 JDBC / Lettuce 连接。

### CVM 上安装 MySQL/Redis（初期）

```bash
# MySQL 8.x
yum install -y mysql-server
systemctl enable --now mysqld
# 创建数据库和用户
mysql -uroot -e "CREATE DATABASE mini_spread; CREATE USER 'mini_spread'@'%' IDENTIFIED BY '<密码>'; GRANT ALL ON mini_spread.* TO 'mini_spread'@'%';"

# Redis 7.x
yum install -y redis
# 修改 /etc/redis.conf: bind 0.0.0.0, requirepass <密码>
systemctl enable --now redis
```

---

## API 接口变化

### 视频列表响应 URL 域名变化

接口路径和参数不变。视频/封面 URL 从本地地址换为 CDN 域名：

**之前**：
```json
{
  "coverUrl": "http://localhost:8082/uploads/covers/uuid.jpg",
  "videoUrl": "http://localhost:8082/uploads/videos/uuid.mp4"
}
```

**之后**（无论 dev 还是 prod profile）：
```json
{
  "coverUrl": "https://cdn.example.com/covers/uuid.jpg",
  "videoUrl": "https://cdn.example.com/videos/uuid.mp4"
}
```

dev 环境下 `cdn-domain` 配置为 COS 默认域名（如 `https://mini-spread-dev-xxx.cos.ap-guangzhou.myqcloud.com`）。

### 新增上传接口（直传方案）

原有 `POST /api/admin/video/upload` 保留，新增两个接口支持前端直传 COS：

#### 准备上传
```
POST /api/admin/video/prepare-upload
Content-Type: application/json
Authorization: Bearer <token>

请求: { "title": "视频标题", "videoExt": ".mp4", "coverExt": ".jpg" }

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
- 生成 COS key + 10 分钟有效的预签名 PUT URL
- 需 JWT 认证

#### 保存视频记录
```
POST /api/admin/video/save
Content-Type: application/json
Authorization: Bearer <token>

请求: { "title": "视频标题", "videoKey": "videos/uuid.mp4", "coverKey": "covers/uuid.jpg" }

响应: { "code": 200, "data": { "id": 1 } }
```
- 前端直传 COS 成功后调用，写入数据库
- 需 JWT 认证

---

## 改动清单汇总

| 层级 | 改动 | 说明 |
|------|------|------|
| **video-admin-service** | 新增 `CosStorageService`、`CosConfig` | COS SDK 存储 + 预签名 URL 生成 |
| **video-admin-service** | 删除 `FileStorageService`、`WebMvcConfig` 中静态映射 | 不再需要本地文件服务 |
| **video-admin-service** | 新增 `PrepareUploadRequest/Response`、`SaveVideoRequest` DTO | 直传接口 |
| **video-admin-service** | 新增 `POST /api/admin/video/prepare-upload` + `/save` | 前端直传 COS 方案 |
| **video-admin-service** | `application-dev.yml` + `application-prod.yml` | COS 配置按环境分离 |
| **video-recommend-service** | `application.yml` 加 `mini-spread.cdn-domain` | URL 拼接用 |
| **user-service** | `application-dev.yml` + `application-prod.yml` | 按环境分离 |
| **log-service** | `application-dev.yml` + `application-prod.yml` | 按环境分离 |
| **所有 4 服务** | `application.yml` 统一用 `${}` 占位 | 敏感信息外置 |
| **所有 4 服务** | Dockerfile 无需改动 | — |
| **docker-compose.yml** | 新增 Nginx，删 MySQL/Redis/volumes | 服务端口改为 expose |
| **新增 `config/nginx.conf`** | HTTPS + 反向代理路由 | — |
| **新增 `config/ssl/`** | SSL 证书存放目录 | — |
| **新增 `.env.example`** | 配置模板 | 便于新环境初始化 |
| **wechat-app** `config.js` + `api.js` | 简化为 `baseUrl` 统一入口 | — |
| **video-admin-web** | `UploadPage.tsx` 改为三步直传 | 预签名 URL → PUT COS → save |
| **video-admin-web** `vite.config.ts` | 不变（dev proxy 照旧） | 生产 build 挂 Nginx |
| **`backend/data/schema.sql`** | 注释更新 | `cover_path`/`file_path` 含义说明 |

---

## 实现顺序

| 步骤 | 范围 | 内容 |
|------|------|------|
| 1 | video-admin-service | 引入 COS SDK 依赖、新增 `CosConfig` + `CosStorageService` |
| 2 | video-admin-service | URL 拼接改用 `cdn-domain`，删除本地文件服务代码 |
| 3 | video-admin-service | 拆分 `application-dev.yml` / `application-prod.yml` |
| 4 | 其余 3 服务 | 拆分 application.yml，统一 `${}` 占位 |
| 5 | docker-compose.yml | 重构：Nginx + expose 端口 + 删 MySQL/Redis/volumes |
| 6 | config/ | 新增 `nginx.conf`、`.env.example` |
| 7 | wechat-app | `config.js` + `api.js` 统一 baseUrl |
| 8 | 文档 | 更新 `docs/design.md` |

---

## 新增依赖

### video-admin-service `pom.xml`

```xml
<!-- 腾讯云 COS SDK -->
<dependency>
    <groupId>com.qcloud</groupId>
    <artifactId>cos_api</artifactId>
    <version>5.6.227</version>
</dependency>
```
