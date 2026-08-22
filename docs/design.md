# mini-spread — 总体设计

类抖音短视频流的微信小程序 + PC Web 视频管理后台学习项目。本文档只放**整体设计**（服务拆分、服务间协调、数据流、部署拓扑）；各项目设计见其 README（文末索引）。

## 项目概述

- **微信小程序端（wechat-app）**：全屏滑动浏览视频流，支持播放、分享，所有行为上报日志。
- **管理后台（video-admin-web）**：视频上传、编辑、发布/下架、分页列表、ID/标题搜索、状态过滤，JWT 认证登录。

前后端分离，后端为 5 个独立 Spring Boot 微服务，**服务间没有任何 HTTP 调用**，全部通过共享 MySQL（各服务各管各表）+ 共享 Redis（约定 key）协调。视频/封面存腾讯云 COS（私有 Bucket + CDN 回源鉴权），客户端经预签名 URL 直传，文件永不经过 CVM。

## 技术选型

| 层级 | 技术 |
|---|---|
| 小程序前端 | 微信小程序原生 |
| 管理后台前端 | React 19 + TypeScript + Vite 8 + Ant Design 6 |
| 后端 | Spring Boot 2.7.18（Java 8，`javax.*`）+ MyBatis-Plus，5 个独立应用 |
| 存储 | 共享 MySQL 8（各管各表）+ 共享 Redis 7（约定 key 协调），各独立一台 CVM |
| 文件 | 腾讯云 COS（私有 Bucket + CDN 回源鉴权）+ 下发 URL TypeD 鉴权签名 |
| 上传 | 预签名 URL 前端直传（视频数据不经过 CVM） |
| 定时任务 | Spring `@Scheduled`（job-service） |
| 认证 | JWT（jjwt 0.12）：管理端 `/api/admin/**` 拦截器校验；小程序 user-service 签发、recommend 验签、log-service 仅解析 |
| 容器化 | Docker Compose，7 个独立部署单元（5 服务 + admin-web + Nginx）分属 7 台 CVM |

## 服务拆分

```
┌──────────────────────────────────────────────────────────────────┐
│                   微信小程序前端 (wechat-app)                       │
│                   PC 管理后台 (video-admin-web)                    │
└──────────────────────────┬───────────────────────────────────────┘
                           │ HTTPS（备案域名）
                   ┌───────┴──────────┐
                   │  CDN             │── 封面/视频 ──▶ 腾讯 COS
                   │  cdn.example.com │    (私有读写，CDN 回源鉴权)
                   └──────────────────┘
                           │
                   ┌───────┴──────────────────────────────────────┐
                   │  入口机 CVM — Nginx :80/:443（唯一对外）        │
                   │  api.example.com                              │
                   │  /api/user/*  → user 机:8081                  │
                   │  /api/admin/* → admin 机:8082                 │
                   │  /api/video/* → recommend 机:8083             │
                   │  /api/log/*   → log 机:8084                   │
                   │  /admin/      → admin-web 机:8086             │
                   └───────┬──────────────────────────────────────┘
                           │ 内网（同地域同 VPC，安全组控制）
        ┌──────────┬───────┼───────────┬──────────────┐
        ▼          ▼       ▼           ▼              ▼
   user 机      admin 机  recommend 机  log 机       job 机
   :8081        :8082     :8083        :8084        (无端口，@Scheduled)
              ▼          ▼           ▼              ▼
        ┌─────────────┐   ┌──────────┐        ┌─────────────┐
        │ MySQL 机    │   │ Redis 机 │        │ admin-web 机 │
        │ :3306 裸装   │   │ :6379 裸装│        │ :8086       │
        └─────────────┘   └──────────┘        └─────────────┘
```

### 各服务职责

| 服务 | 端口 | 职责 | 拥有数据表 | 文档 |
|---|---|---|---|---|
| 用户服务 | 8081 | 微信登录（code → jscode2session），签发 user/visitor 双模式 JWT | `t_user` | [backend/user-service/README.md](../backend/user-service/README.md) |
| 视频管理服务 | 8082 | 视频 CRUD/上下架、COS 预签名直传、批量上传、管理端 JWT 认证 | `t_video_info` | [backend/video-admin-service/README.md](../backend/video-admin-service/README.md) |
| 视频推荐服务 | 8083 | 推荐 feed（召回只读 Redis + 特征过滤 + MySQL 补全）、曝光/下发去重、CDN 签名下发 | —（只读 t_video_info/t_video_stat） | [backend/video-recommend-service/README.md](../backend/video-recommend-service/README.md) |
| 日志服务 | 8084 | 行为/分享/点击日志落库，曝光 ZSet 实时写入 | `t_login_log` `t_video_action_log` `t_share_log` `t_share_click_log` | [backend/log-service/README.md](../backend/log-service/README.md) |
| 定时任务服务 | 8085 | 无 HTTP：定时聚合计数 + 重建热门/特征缓存 | `t_video_stat` | [backend/job-service/README.md](../backend/job-service/README.md) |

> **部署方式**：7 个部署单元（5 服务 + admin-web + Nginx）以独立 compose 项目分别跑在 7 台 CVM（同地域同 VPC，内网互通），MySQL/Redis 各独立一台 CVM 裸装。Nginx 入口机 host 网络监听 80/443 唯一对外，反代目标为各服务机内网 IP（`.env` 的 `UPSTREAM_*` 注入）。单元是否独立只看 IP 配置：同机填 127.0.0.1，异机填内网 IP，代码与配置结构不变。

## 服务间协调（共享 MySQL + Redis 约定 key）

### Redis Key 约定

| Key | 写入方 | 读取方 | 说明 |
|---|---|---|---|
| `video:popular` | job-service | recommend | 热门 top100 ZSet，score=播放数（每 5 分钟重建） |
| `video:feature:{video_id}` | job-service | recommend | 视频特征 String(JSON: cate/keyword)，只写 status=1，每 10 分钟重写，TTL 7 天 |
| `user:exposure:{uid}` / `visitor:exposure:{vid}` | log-service | recommend | 曝光去重 ZSet（容量 500，TTL 7 天） |
| `user:history:{uid}` / `visitor:history:{vid}` | recommend | recommend | 下发去重 ZSet（容量 200，TTL 30 分钟） |

- 有 userId 用 `user:` key，否则用 `visitor:` key；同一事件只写一个 key。
- 共享表归属见上表「拥有数据表」列；DDL 唯一来源为 `backend/data/schema.sql`。
- 认证链：user-service 签发 JWT（`USER_AUTH_SECRET`）→ recommend 验签（同密钥）→ log-service 不验签仅解析 payload；管理端另用 `ADMIN_AUTH_SECRET`。

### 两条核心数据流

**C 端**：小程序 `wx.login` → user-service 调微信 `jscode2session` → 落 `t_user`；推荐 feed 召回**只读 Redis**（`video:popular`），特征过滤读 `video:feature:{id}`（cate 白名单 `valid-cates`，fail-closed），MySQL 只做补全；行为上报 log-service 落库（`exposure` 同步写曝光 ZSet）→ job-service 每 5 分钟聚合 → `t_video_stat` → 重建热门池。

**B 端**：JWT 登录 → `prepare-upload` 拿 COS 预签名 PUT URL（10 分钟有效）→ 浏览器直传 COS → `save` 写 `t_video_info`（status=0 未上架，人工审核后手动发布）。

## 部署

### 机器清单（IP 为示例，按实际分配填写）

| 机器 | 部署内容 | compose 项目名 | 端口 |
|---|---|---|---|
| 入口机 | Nginx（唯一对外） | `mini-spread-nginx` | 80/443（host 网络） |
| admin-web 机 | 管理后台静态站 | `mini-spread-admin-web` | 8086 |
| user 机 | user-service | `mini-spread-user` | 8081 |
| admin 机 | video-admin-service | `mini-spread-admin` | 8082 |
| recommend 机 | video-recommend-service | `mini-spread-recommend` | 8083 |
| log 机 | log-service | `mini-spread-log` | 8084 |
| job 机 | job-service | `mini-spread-job` | 无（不发布） |
| MySQL 机 | MySQL 8 裸装 | — | 3306 |
| Redis 机 | Redis 7 裸装 | — | 6379 |

- 所有机器**同地域同 VPC**（内网互通）。服务端口绑 0.0.0.0，访问控制全靠安全组。
- 内网 IP 示例约定（文档统一引用）：入口机 10.0.0.10，user 10.0.0.11，admin 10.0.0.12，recommend 10.0.0.13，log 10.0.0.14，job 10.0.0.15，admin-web 10.0.0.16，MySQL 10.0.0.21，Redis 10.0.0.22。

### 安全组配置清单（入站）

| 机器 | 放行端口 | 来源 | 说明 |
|---|---|---|---|
| 入口机 | 80/443 | 0.0.0.0/0 | 唯一对外入口（保持现状） |
| user 机 | 8081 | 入口机内网 IP | nginx 反代 |
| admin 机 | 8082 | 入口机内网 IP | nginx 反代 |
| recommend 机 | 8083 | 入口机内网 IP | nginx 反代 |
| log 机 | 8084 | 入口机内网 IP | nginx 反代 |
| admin-web 机 | 8086 | 入口机内网 IP | nginx 反代 |
| MySQL 机 | 3306 | 5 台服务机内网 IP | 数据访问链：服务机 → MySQL（nginx 不访问） |
| Redis 机 | 6379 | 5 台服务机内网 IP | 数据访问链：服务机 → Redis（nginx 不访问） |

- 每台机器另放行 22（仅运维出口 IP/32；家宽 IP 会变，被锁时用 VNC 控制台改规则）；job 机除 22 外无任何端口。
- 出站规则所有机器默认全放通，不用配。
- 严禁 `0.0.0.0/0` 放行除 80/443 外的端口（2026-08-15 MySQL 公网暴露事件教训）；来源一律填内网 IP/32，跨机互访走 VPC 内网、不经过公网。

### 部署顺序

```
⓪ 公共 jar      开发机 bash scripts/sync-common.sh 一次 → scp 到各服务机；
               或各服务机 clone 后自行构建（二选一，见 backend/minispread-common/README.md）
               必须在服务机 docker compose build 之前完成（lib/ 不进 git）
① MySQL 机      装 MySQL 8、建库建账号、导 schema.sql（步骤见下）
② Redis 机      装 Redis 7、设密码（步骤见下）
③ 5 台服务机     各自：装 Docker → 安全组 → clone 仓库 → 单元目录 .env
               → docker compose up -d --build（公共 jar 已由 ⓪ 准备）
               （服务间无调用，5 台顺序任意；步骤见各服务 README「CVM 部署」）
④ admin-web 机  装 Docker → 安全组 → clone 仓库 → compose up -d --build
               （见 frontends/video-admin-web/README.md）
⑤ 入口机（最后） 装 Docker → 安全组 → clone 仓库 → ssl 证书 → .env 填各机内网 IP
               → compose up -d（见 deploy/nginx/README.md）
⑥ 验证          curl 健康检查（见下）
```

### 单机测试（可选前置：先在现有这一台 CVM 上把 7 个单元全部跑通）

拆机前可先在一台 CVM 上验证，流程与多机一致，只有 IP 填法不同：

1. 安全组**不用动**（22 运维 IP + 80/443 现状即可）：所有访问都是本机内部流量，不经过安全组
2. clone 仓库 → `bash scripts/sync-common.sh`（一次生成 5 个服务的 lib/）
3. 各服务单元 `.env`：`MYSQL_HOST` / `REDIS_HOST` 填**本机内网 IP**（容器内的 127.0.0.1 是容器自己，够不到宿主机）
4. 入口机 nginx `.env`：`UPSTREAM_*` 填 **127.0.0.1**（同机回环）
5. 按 ③④⑤ 顺序启动各单元（同机执行）
6. 验证通过后，新购 8 台 CVM，按多机流程拆走

### 1. 服务机/入口机初始化（③④⑤ 共有的第一步）

```bash
# 系统：Ubuntu 22.04；仅需安装 Docker（JDK/Maven/Node 都不需要，容器内构建）
apt install -y docker.io docker-compose-v2
systemctl enable --now docker
```

安全组在腾讯云控制台配置（默认拒绝），入站规则按「机器清单」逐台设置；运维出口 IP 会变，被锁时用 VNC 控制台改规则。

### 2. MySQL 机（裸装）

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

# 服务机容器经内网 IP 访问本机，Ubuntu 默认只监听 127.0.0.1，必须放开
# （公网防护依赖安全组默认拒绝，bind-address 只决定监听范围）
sed -i 's/^bind-address.*/bind-address = 0.0.0.0/' /etc/mysql/mysql.conf.d/mysqld.cnf
systemctl restart mysql

# 导入表结构（schema.sql 见 backend/data/README.md）
mysql -umini_spread -p mini_spread < backend/data/schema.sql
```

### 3. Redis 机（裸装）

```bash
# Ubuntu 22.04 官方源只有 Redis 6.x，项目要求 7.x，用 Redis 官方 PPA
add-apt-repository -y ppa:redislabs/redis
apt update && apt install -y redis-server

# 配置密码 + 放开监听（原因同 MySQL）
sed -i 's/^# requirepass .*/requirepass <强密码>/' /etc/redis/redis.conf
sed -i 's/^bind 127.0.0.1.*/bind 0.0.0.0/' /etc/redis/redis.conf
systemctl enable --now redis-server
```

### 4. 各服务机 .env

每台服务机 clone 仓库后在单元目录 `cp .env.example .env` 并填值：

- `MYSQL_HOST` = MySQL 机内网 IP（10.0.0.21）、`REDIS_HOST` = Redis 机内网 IP（10.0.0.22）
- 跨机共享密钥必须一致（值取随机）：`USER_AUTH_SECRET`（user 机 + recommend 机两处）、`CDN_AUTH_KEY`（admin 机 + recommend 机两处）

### 5. 入口机 Nginx 反代（各服务部署好之后）

入口机 [deploy/nginx/.env](../deploy/nginx/.env.example) 的 `UPSTREAM_*` 填各机内网 IP（改 IP 只改 `.env` 再重启容器，conf 不动）：

```env
UPSTREAM_USER=10.0.0.11        # user 机
UPSTREAM_ADMIN=10.0.0.12       # admin 机
UPSTREAM_RECOMMEND=10.0.0.13   # recommend 机
UPSTREAM_LOG=10.0.0.14         # log 机
UPSTREAM_ADMIN_WEB=10.0.0.16   # admin-web 机
```

SSL 证书放入入口机 `deploy/nginx/ssl/`（真实证书 → 域名.pem，私钥 → 域名.key，gitignore 不入库），确保 `.env` 的 `NGINX_SSL_CERT` / `NGINX_SSL_CERT_KEY` 路径匹配。**推荐方案**：腾讯云 CDN 控制台申请免费证书，CDN 节点做 HTTPS 终止，源站 Nginx 只监听 80（去除 conf 中 HTTPS server block）。

### 6. 验证

```bash
# 健康检查（先拿 token: code 为空回落 visitor token）
TOKEN=$(curl -s -X POST https://api.example.com/api/user/login -H 'Content-Type: application/json' -d '{}' | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
curl -H "Authorization: Bearer $TOKEN" 'https://api.example.com/api/video/recommend?page=1&size=4'
# 管理后台: https://api.example.com/admin/
```

### 本地 vs CVM 生产

| 维度 | 本地开发 | CVM 生产 |
|---|---|---|
| 后端启动 | mvn 直跑（dev profile） | docker compose（prod profile，每单元一台 CVM） |
| Profile | `dev`：默认值齐全，开箱可启动 | `prod`：无默认值，全部强制环境变量 |
| MySQL / Redis | 本机（Homebrew，localhost） | 各独立一台 CVM 裸装（apt，强密码） |
| COS | 开发 Bucket | 生产 Bucket |
| SSL | 自签名证书（`deploy/nginx/ssl/`，切勿提交） | 真实证书；推荐腾讯云 CDN 做 HTTPS 终止，源站 Nginx 只留 80 |
| 管理后台 | `npm run dev`（5173，代理 localhost:8082） | 独立容器（node 构建 → nginx 托管），admin-web 机 8086 |
| 端口 | 各端口直连宿主机（8081~8085） | 各机 808X 绑 0.0.0.0，安全组仅放行入口机内网 IP；仅入口机 80/443 对外 |
| 域名 | hosts 指向 127.0.0.1 | 已备案域名，DNS 指向入口机公网 IP |
| JDK / Maven | 宿主机需系统 Maven（直跑/公共模块构建用） | 仅存在于 Docker 构建镜像内，宿主机不需要 |

日常命令（本地 mvn 直跑 / 各机 compose 命令 / admin-web / 小程序）见根 CLAUDE.md「常用命令」。

### COS Bucket 准备

1. 创建 COS Bucket，**私有读写**权限
2. 配置 CDN 加速域名，开启**回源鉴权**（CDN 授权访问私有 Bucket）
3. 获取 SecretId/SecretKey（CAM 访问管理）
4. 填入 admin 机 video-admin-service `.env` 的 `COS_SECRET_ID` / `COS_SECRET_KEY` / `COS_CDN_DOMAIN`
5. CDN 控制台开启 **URL 鉴权（类型D）**：主密钥与 `.env` 的 `CDN_AUTH_KEY` 一致，时间戳格式选**十进制**，有效时长 ≥ 600 秒

访问链路：上传 = 预签名 PUT URL 前端直传（SecretKey 不出 CVM）；播放 = CDN URL 带 TypeD 签名 → CDN 校验 sign/t → 回源鉴权从 COS 拉取。

## 边界与约束

| 项 | 说明 |
|---|---|
| 服务独立 | 5 个服务无互调，各自启动不依赖其他服务；拆机后跨机协调仍只靠共享 MySQL/Redis |
| 共享数据库 | 同一 MySQL 各管各表；recommend 只读 t_video_info + t_video_stat |
| 计数最终一致 | job-service 每 5 分钟聚合，有 5 分钟延迟 |
| Redis 降级 | recommend 读取失败降级为空集（不阻塞推荐）；log-service 曝光写入失败仅告警 |
| 认证范围 | 管理端 `/api/admin/**` 需 JWT（24h，登录失败 HTTP 401）；小程序 `/api/video/**` 需 token（缺/坏/过期 → HTTP 401）；`/api/user/login` 免鉴权；`/api/log/**` 不鉴权仅解析身份 |
| 上报链路不设防 | `/api/log/**` 不验签不验过期，伪造上报（刷播放数/污染曝光 ZSet）属接受风险；防身份伪造只覆盖读取路径 |
| COS 安全 | Bucket 私有读写，CDN 回源鉴权，下发 URL TypeD 签名（`CDN_AUTH_KEY` 空则 admin/recommend 启动失败） |
| 文件限制 | 视频 ≤ 100MB、封面 ≤ 5MB（Nginx `client_max_body_size 100m`） |
| 网络与安全组 | 同 VPC 内网互通；服务 808X 仅入口机内网 IP 可访、MySQL 3306 / Redis 6379 仅 5 台服务机可访、22 仅运维出口 IP；公网管理数据库走 SSH 隧道 |
| 配置管理 | .env → Docker Compose env → Spring `${}`；敏感信息不入 git |
| 统一响应 | `{code, data}` envelope，业务错误 HTTP 200 + 非 200 code；唯一例外：管理端登录失败 HTTP 401 |
| 技术栈约束 | Java 8 + Spring Boot 2.7.18（`javax.*`，不可用 var/records/text blocks）；Redis 配置前缀必须 `spring.redis.*` |

## 各项目文档索引

| 项目 | 文档 |
|---|---|
| 整体设计 | 本文档 |
| user-service | [backend/user-service/README.md](../backend/user-service/README.md) |
| video-admin-service | [backend/video-admin-service/README.md](../backend/video-admin-service/README.md) |
| video-recommend-service | [backend/video-recommend-service/README.md](../backend/video-recommend-service/README.md) |
| log-service | [backend/log-service/README.md](../backend/log-service/README.md) |
| job-service | [backend/job-service/README.md](../backend/job-service/README.md) |
| minispread-common | [backend/minispread-common/README.md](../backend/minispread-common/README.md) |
| 共享建表脚本 | [backend/data/README.md](../backend/data/README.md) |
| wechat-app | [frontends/wechat-app/README.md](../frontends/wechat-app/README.md) |
| video-admin-web | [frontends/video-admin-web/README.md](../frontends/video-admin-web/README.md) |
| Nginx 部署单元 | [deploy/nginx/README.md](../deploy/nginx/README.md) |
| 常用命令 | 根 [CLAUDE.md](../CLAUDE.md) |
