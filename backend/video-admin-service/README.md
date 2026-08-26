# video-admin-service — 视频管理服务 (:8082)

管理后台后端：视频 CRUD/上下架、COS 预签名直传、批量上传、管理员 JWT 认证。

## API

> 跨服务协议（响应 envelope、鉴权、错误码、限流）与 14 端点总表见 [docs/api.md](../../docs/api.md)。本节只写本服务端点的细节。

| 端点 | 说明 |
|---|---|
| `POST /api/admin/login` | 管理员登录（免鉴权），返回 24h JWT |
| `POST /api/admin/video/prepare-upload` | 生成 COS key + 10 分钟预签名 PUT URL（SecretKey 不出 CVM） |
| `POST /api/admin/video/save` | 直传完成后写 `t_video_info`（status=0 未上架） |
| `GET /api/admin/video/list` | 分页列表 + 搜索：`page`/`size`/`id`（精确）/`title`（LIKE）/`cate`（精确）/`status`（不传=全部），按 `created_at DESC`；返回的 `coverUrl`/`videoUrl` 为带 TypeD 签名的 CDN URL |
| `PUT /api/admin/video/{id}` | 修改标题/分类/关键词/标签/封面（multipart 表单全量覆盖；`coverFile` 可选，封面经 CVM 中转上传 COS——直传架构下唯一例外，≤5MB） |
| `POST /api/admin/video/{id}/publish` | 发布（status=1，人工审核后手动执行） |
| `POST /api/admin/video/{id}/offline` | 下架（status=0） |
| `POST /api/admin/video/batch-upload` | 批量上传（CSV，网络地址模式，见下） |

除 login 外全部 `/api/admin/**` 需 `Authorization: Bearer <token>`；登录失败返回 HTTP 401（管理后台按 401 跳登录）。管理员账号来自 `.env`（`ADMIN_USERNAME`/`ADMIN_PASSWORD`），单账号。

## 文件存储：COS 私有 Bucket + CDN 回源鉴权 + TypeD 签名

- **上传**：`prepare-upload` 生成预签名 PUT URL → 浏览器直传 COS → `save` 写库。视频数据不经过 CVM。
- **下发**：`CdnUrlSigner`（minispread-common）给 CDN URL 附加 TypeD 鉴权参数：`?sign=<md5>&t=<Unix秒>`，`md5 = MD5(鉴权密钥 + 文件路径 + 时间戳)`（参数间无分隔符，文件路径以 `/` 开头）。
- 鉴权密钥 = `CDN_AUTH_KEY`（与 CDN 控制台主密钥一致），**为空则启动失败**（fail-fast）。有效时长在 CDN 控制台配置（建议 ≥600s），时间戳格式选**十进制**；开启 TypeD 后 CDN 缓存自动忽略 sign/t 参数。

## 批量上传（CSV 网络地址模式）

CSV 为 UTF-8/逗号分隔/无表头/6 列：`标题,分类,关键词,标签,封面URL,视频URL`。逐行：下载 → `putObject` COS → 写库（status=0）；**COS 成功后才写库**，行失败删除该行已传对象（防孤儿文件）。`uploadToCos` 校验响应码非 200 直接报错（Java 8 `HttpURLConnection` 不跟随 http→https 跨协议重定向）。本地文件模式在前端实现（见 [frontends/video-admin-web/README.md](../../frontends/video-admin-web/README.md)）。

## 数据

**`t_video_info`（本服务独占管理，recommend 只读）**（DDL 见 [backend/data/schema.sql](../data/schema.sql)）

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT PK | 自增主键 |
| title | VARCHAR(128) | 标题 |
| cover_path / video_path | VARCHAR(512) | 封面/视频 COS Key |
| cate | VARCHAR(32) | 分类ID（离线映射，只存 ID 不做校验） |
| keyword / tags | VARCHAR(256) | 关键词/标签，逗号分隔 |
| status | TINYINT DEFAULT 0 | 1 已发布 / 0 未上架 |
| duration | INT DEFAULT 0 | 时长（秒） |
| created_at / updated_at | DATETIME | 创建/最后更新时间 |

索引：`idx_status (status)`、`idx_cate (cate)`

## 结构

```
config/CosConfig          # COS 配置（secretId/secretKey/region/bucket/cdnDomain）+ COSClient Bean
config/JwtUtil            # 管理端 JWT 生成/校验（jjwt 0.12）
config/JwtAuthInterceptor # 拦截 /api/admin/**，仅放行 login
config/WebMvcConfig       # 拦截器注册
storage/CosStorageService # 预签名 URL 生成 + 封面中转上传
controller/AuthController / VideoAdminController
```

## 环境变量（.env，模板见 .env.example）

| 变量 | 说明 |
|---|---|
| `COS_SECRET_ID` / `COS_SECRET_KEY` / `COS_REGION` / `COS_BUCKET` / `COS_CDN_DOMAIN` | 腾讯云 COS + CDN 配置 |
| `CDN_AUTH_KEY` | CDN TypeD 鉴权密钥，**必须与 video-recommend-service 一致**，空则启动失败 |
| `ADMIN_USERNAME` / `ADMIN_PASSWORD` / `ADMIN_AUTH_SECRET` | 管理端账号与 JWT 密钥（与小程序端 `USER_AUTH_SECRET` 用不同随机值） |
| `MYSQL_*` | 共享 MySQL 连接 |

## 部署

### 本地开发（mvn 直跑）

前置：本地 MySQL 8 / Redis 7（dev profile 默认 localhost root/root 无密码）、已导入 [backend/data/schema.sql](../data/schema.sql)、已构建 minispread-common 进本地 Maven 仓库（见 [backend/minispread-common/README.md](../minispread-common/README.md)）；`COS_SECRET_ID` / `COS_SECRET_KEY` / `COS_BUCKET` / `COS_CDN_DOMAIN` / `CDN_AUTH_KEY` 需先在 shell 中导出。

```bash
cd backend/video-admin-service
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run   # 端口 8082
```

### Docker 部署（prod）

单机部署（与其他单元同机）与多机部署（独占一台 CVM）**共用本节步骤**，差异只在第 4 步 `.env` 的 IP 填法。整体部署顺序与前置环境见 [docs/deployment.md](../../docs/deployment.md) 第 2 章。

```bash
# 1. 装 Docker + 安全组（22 仅运维 IP；8082 仅 nginx 机内网 IP。单机部署时本单元无需额外放行）
# 2. clone 仓库
git clone <仓库地址> /opt/mini-spread
# 3. 准备公共 jar（二选一，见 backend/minispread-common/README.md）
#    a. 本机构建: cd /opt/mini-spread && bash scripts/sync-common.sh
#    b. 开发机 scp（开发机先跑过 sync-common.sh 才有 lib/）:
#       scp backend/video-admin-service/lib/minispread-common-* \
#           <本机>:/opt/mini-spread/backend/video-admin-service/lib/
# 4. 填 .env（见下方说明）
cd /opt/mini-spread/backend/video-admin-service
cp .env.example .env && vi .env
# 5. 启动
docker compose -p mini-spread-admin up -d --build
```

第 4 步 `.env` 关键项：

| 变量 | 单机部署 | 多机部署 |
|---|---|---|
| `MYSQL_HOST` | **本机内网 IP**（容器内 127.0.0.1 指向容器自己，够不到宿主机） | MySQL 机内网 IP |
| `CDN_AUTH_KEY` | 与 video-recommend-service 填同一值，不一致表现为播放 403；**空值直接启动失败** | 同左（admin 机与 recommend 机两处一致） |
| `COS_*` | 腾讯云 COS + CDN 凭证，两种形态相同（准备步骤见 deployment.md 1.6） | 同左 |
| `ADMIN_USERNAME` / `ADMIN_PASSWORD` / `ADMIN_AUTH_SECRET` | 管理端账号与 JWT 密钥，本单元独有 | 同左 |

### 更新重启

```bash
cd /opt/mini-spread && git pull                      # 拉代码
bash scripts/sync-common.sh                          # 重跑（幂等；lib/ 不进 git，不会随 pull 更新）
cd backend/video-admin-service
docker compose -p mini-spread-admin up -d --build    # 重建镜像并重启
docker compose -p mini-spread-admin restart          # 仅重启（不动镜像）
```

### 日志/状态

```bash
docker compose -p mini-spread-admin ps               # 容器状态
docker compose -p mini-spread-admin logs -f          # 跟随日志
docker logs mini-spread-admin --tail 100             # 最近 100 行
```
