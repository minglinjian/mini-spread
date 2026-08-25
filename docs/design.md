# mini-spread — 总体设计与部署

短视频信息流应用：C 端为微信小程序（全屏滑动 feed），B 端为 PC Web 视频管理后台。

本文档是**唯一整体入口**，分两部分：

- **总体设计**（服务拆分、服务间协调、核心数据流）—— 见下方「项目概述」～「服务间协调」
- **部署手册**（环境准备 → 单机部署 → 多机部署）—— 见 [1. 环境准备](#1-环境准备) 与 [2. 部署](#2-部署)

各项目的接口、实现与配置细节见其 README（[文末索引](#各项目文档索引)）。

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
| 存储 | 共享 MySQL 8（各管各表）+ 共享 Redis 7（约定 key 协调），生产裸装 |
| 文件 | 腾讯云 COS（私有 Bucket + CDN 回源鉴权）+ 下发 URL TypeD 鉴权签名 |
| 上传 | 预签名 URL 前端直传（视频数据不经过 CVM） |
| 定时任务 | Spring `@Scheduled`（job-service） |
| 认证 | JWT（jjwt 0.12）：管理端 `/api/admin/**` 拦截器校验；小程序 user-service 签发、recommend 验签、log-service 仅解析 |
| 容器化 | Docker Compose，8 个独立部署单元（5 服务 + admin-web + Nginx + RabbitMQ），可全部落在 1 台机器或分散到 10 台 |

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
                   │  Nginx :80/:443（唯一对外入口，双域名）          │
                   │  api.example.com    (小程序 API)               │
                   │    /api/user/*  → user:8081                   │
                   │    /api/video/* → recommend:8083              │
                   │    /api/log/*   → log:8084                    │
                   │  admin.example.com (管理后台，同源)             │
                   │    /api/admin/* → admin:8082                  │
                   │    /            → admin-web:8086              │
                   └───────┬──────────────────────────────────────┘
                           │
        ┌──────────┬───────┼───────────┬──────────────┐
        ▼          ▼       ▼           ▼              ▼
   user-service  admin  recommend    log-service   job-service
     :8081       :8082    :8083        :8084     (无端口，@Scheduled)
        └──────────┴───────┼───────────┴──────────────┘
                           │ 共享存储（唯一协调通道）
                   ┌───────┴────────┐
                   │ MySQL   Redis  │
                   │ :3306   :6379  │
                   └────────────────┘
```

上图是**逻辑拓扑**，与机器台数无关：8 个部署单元可以全落在 1 台机器（[2.1 单机部署](#21-单机部署1-台机器)），也可以一单元一台分散到 10 台（[2.2 CVM 部署](#22-cvm-部署10-台机器)）。单元是否同机只影响 `.env` 里的 IP 填法，代码与配置结构完全不变。

### 各服务职责

| 服务 | 端口 | 职责 | 拥有数据表 | 文档 |
|---|---|---|---|---|
| 用户服务 | 8081 | 微信登录（code → jscode2session），签发 user/visitor 双模式 JWT | `t_user` | [backend/user-service/README.md](../backend/user-service/README.md) |
| 视频管理服务 | 8082 | 视频 CRUD/上下架、COS 预签名直传、批量上传、管理端 JWT 认证 | `t_video_info` | [backend/video-admin-service/README.md](../backend/video-admin-service/README.md) |
| 视频推荐服务 | 8083 | 推荐 feed（召回只读 Redis + 特征过滤 + MySQL 补全）、曝光/下发去重、CDN 签名下发 | —（只读 t_video_info/t_video_stat） | [backend/video-recommend-service/README.md](../backend/video-recommend-service/README.md) |
| 日志服务 | 8084 | 行为/分享/点击日志接收入队 + 攒批消费批量落库，曝光 ZSet 批量写 | `t_login_log` `t_video_action_log` `t_share_log` `t_share_click_log` | [backend/log-service/README.md](../backend/log-service/README.md) |
| 定时任务服务 | 8085 | 无 HTTP：定时聚合计数（与召回解耦）+ 召回缓存模块化重建（热门/新视频，独立调度、配置块删留启停）+ 特征缓存 | `t_video_stat` | [backend/job-service/README.md](../backend/job-service/README.md) |

## 服务间协调（共享 MySQL + Redis 约定 key）

### Redis Key 约定

| Key | 写入方 | 读取方 | 说明 |
|---|---|---|---|
| `video:popular` | job-service（PopularRecallJob，独立调度） | recommend | 热门 ZSet，score=播放数；status=1 且 stat 30 天内活跃，默认 top100（窗口/条数/间隔可配） |
| `video:new` | job-service（NewRecallJob，独立调度） | recommend | 新视频 ZSet，score=修改时间毫秒；status=1 且 7 天内修改，默认 top200（窗口/条数/间隔可配） |
| `video:feature:{video_id}` | job-service | recommend | 视频特征 String(JSON: cate/keyword)，只写 status=1，每 10 分钟重写，TTL 7 天 |
| `user:exposure:{uid}` / `visitor:exposure:{vid}` | log-service（消费端 pipeline 批量写） | recommend | 曝光去重 ZSet（容量 500，TTL 7 天；最长 ~2 秒延迟） |
| `user:history:{uid}` / `visitor:history:{vid}` | recommend | recommend | 下发去重 ZSet（容量 200，TTL 30 分钟） |

- 有 userId 用 `user:` key，否则用 `visitor:` key；同一事件只写一个 key。
- RabbitMQ：队列 `log.report`（durable，log-service 启动时声明），log-service 独占生产/消费，行为上报经它攒批（500 条/2 秒）后批量落库。
- 共享表归属见上表「拥有数据表」列；DDL 唯一来源为 [backend/data/schema.sql](../backend/data/schema.sql)。
- 认证链：user-service 签发 JWT（`USER_AUTH_SECRET`）→ recommend 验签（同密钥）→ log-service 不验签仅解析 payload；管理端另用 `ADMIN_AUTH_SECRET`。

### 两条核心数据流

**C 端**：小程序 `wx.login` → user-service 调微信 `jscode2session` → 落 `t_user`；推荐 feed 召回**只读 Redis**（多路策略按配置合并：`video:new` + `video:popular`），特征过滤读 `video:feature:{id}`（cate 白名单 `valid-cates`，fail-closed），MySQL 只做补全；行为上报 log-service 入 RabbitMQ 队列 → 消费端攒批（500 条/2 秒）落库 + 曝光 ZSet 批量写 → job-service 每 5 分钟聚合 → `t_video_stat` → 各召回模块独立调度重建召回池。

**B 端**：JWT 登录 → `prepare-upload` 拿 COS 预签名 PUT URL（10 分钟有效）→ 浏览器直传 COS → `save` 写 `t_video_info`（status=0 未上架，人工审核后手动发布）。

---

# 1. 环境准备

部署前必须先备好的东西。**单机与多机共用本章**，差异只在机器台数与安全组：

| 小节 | 内容 | 单机形态 | 多机形态 |
|---|---|---|---|
| [1.1](#11-机器规划) | 机器规划 | 1 台 | 10 台 |
| [1.2](#12-安全组) | 安全组 | 只需 22 + 80/443 | 逐台按内网 IP 放行 |
| [1.3](#13-docker) | Docker | 装 1 台 | 装 8 台（跑容器的机器） |
| [1.4](#14-mysql-8) | MySQL 8 | 与服务同机裸装 | 独立 1 台裸装 |
| [1.5](#15-redis-7) | Redis 7 | 与服务同机裸装 | 独立 1 台裸装 |
| [1.6](#16-腾讯云-cos--cdn) | 腾讯云 COS + CDN | 相同 | 相同 |
| [1.7](#17-域名与-ssl-证书) | 域名与 SSL 证书 | 相同 | 相同 |
| [1.8](#18-rabbitmq) | RabbitMQ | 与服务同机跑容器 | 独立 1 台（第 10 台） |

系统统一 **Ubuntu 22.04**。

## 1.1 机器规划

### 单机形态（1 台）

8 个 compose 单元 + MySQL + Redis 全部落在同一台 CVM。

```
┌─ 一台 CVM（如 10.0.0.10）───────────────────────────────┐
│  Nginx（host 网络）:80/:443  ← 唯一对外                  │
│    └─ 反代 127.0.0.1:8081/8082/8083/8084/8086          │
│                                                         │
│  user:8081   admin:8082   recommend:8083   log:8084     │
│  job（无端口）              admin-web:8086               │
│    └─ 容器经【本机内网 IP】访问 ↓（不能填 127.0.0.1）      │
│                                                         │
│  MySQL:3306（裸装）        Redis:6379（裸装）            │
│  RabbitMQ:5672/15672（deploy/rabbitmq 单元容器）          │
└─────────────────────────────────────────────────────────┘
```

> **关键坑**：服务容器跑在 bridge 网络，容器内的 `127.0.0.1` 指向容器自己，够不到宿主机。所以 `.env` 的 `MYSQL_HOST` / `REDIS_HOST` / `MQ_HOST`（log-service）必须填**本机内网 IP**（如 10.0.0.10），不能填 127.0.0.1。Nginx 是 host 网络，其 `UPSTREAM_*` 反而**要填 127.0.0.1**。

### 多机形态（10 台）

一个部署单元一台机器，全部**同地域同 VPC**（内网互通）。IP 为示例，按实际分配填写，全文档统一引用这套约定：

| 机器 | 部署内容 | compose 项目名 | 端口 | 内网 IP 示例 |
|---|---|---|---|---|
| 入口机 | Nginx（唯一对外） | `mini-spread-nginx` | 80/443（host 网络） | 10.0.0.10 |
| user 机 | user-service | `mini-spread-user` | 8081 | 10.0.0.11 |
| admin 机 | video-admin-service | `mini-spread-admin` | 8082 | 10.0.0.12 |
| recommend 机 | video-recommend-service | `mini-spread-recommend` | 8083 | 10.0.0.13 |
| log 机 | log-service | `mini-spread-log` | 8084 | 10.0.0.14 |
| job 机 | job-service | `mini-spread-job` | 无（不发布） | 10.0.0.15 |
| admin-web 机 | 管理后台静态站 | `mini-spread-admin-web` | 8086 | 10.0.0.16 |
| RabbitMQ 机 | RabbitMQ（log-service 上报队列） | `mini-spread-mq` | 5672/15672 | 10.0.0.23 |
| MySQL 机 | MySQL 8 裸装 | — | 3306 | 10.0.0.21 |
| Redis 机 | Redis 7 裸装 | — | 6379 | 10.0.0.22 |

服务端口绑 0.0.0.0，访问控制全靠安全组（见 1.2）。

## 1.2 安全组

腾讯云控制台配置，**默认拒绝**。出站规则所有机器默认全放通，不用配。

**单机形态**：只需两条 —— 22（仅运维出口 IP/32）+ 80/443（0.0.0.0/0）。8 个单元之间、以及到 MySQL/Redis/RabbitMQ 的访问都是本机内部流量，不经过安全组。

**多机形态**：逐台配置入站规则。

| 机器 | 放行端口 | 来源 | 说明 |
|---|---|---|---|
| 入口机 | 80/443 | 0.0.0.0/0 | 唯一对外入口 |
| user 机 | 8081 | 入口机内网 IP | nginx 反代 |
| admin 机 | 8082 | 入口机内网 IP | nginx 反代 |
| recommend 机 | 8083 | 入口机内网 IP | nginx 反代 |
| log 机 | 8084 | 入口机内网 IP | nginx 反代 |
| admin-web 机 | 8086 | 入口机内网 IP | nginx 反代 |
| job 机 | —— | —— | 无 HTTP 端口，除 22 外不放行任何端口 |
| RabbitMQ 机 | 5672 | log 机内网 IP | AMQP：log-service 生产/消费（nginx 不访问） |
| RabbitMQ 机 | 15672 | 运维出口 IP/32 | 管理页（看队列堆积） |
| MySQL 机 | 3306 | 5 台服务机内网 IP | 数据访问链：服务机 → MySQL（nginx 不访问） |
| Redis 机 | 6379 | 5 台服务机内网 IP | 数据访问链：服务机 → Redis（nginx 不访问） |

- 每台机器另放行 22（仅运维出口 IP/32）；家宽 IP 会变，被锁时用 VNC 控制台改规则。
- **严禁 `0.0.0.0/0` 放行除 80/443 外的任何端口**（2026-08-15 MySQL 公网暴露事件教训）；来源一律填内网 IP/32，跨机互访走 VPC 内网、不经过公网。
- 公网管理数据库走 SSH 隧道，不要为此开 3306。

## 1.3 Docker

所有跑容器的机器都要装（单机 1 台；多机 8 台：5 服务机 + admin-web 机 + 入口机 + RabbitMQ 机）。**JDK / Maven / Node 都不需要**，全部在容器内构建。

```bash
apt install -y docker.io docker-compose-v2
systemctl enable --now docker
```

## 1.4 MySQL 8

单机形态装在同一台机器上；多机形态独立一台。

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

# 服务容器经内网 IP 访问，Ubuntu 默认只监听 127.0.0.1，必须放开
# （单机形态同样要放开：容器内 127.0.0.1 够不到宿主机）
# 公网防护依赖安全组默认拒绝，bind-address 只决定监听范围
sed -i 's/^bind-address.*/bind-address = 0.0.0.0/' /etc/mysql/mysql.conf.d/mysqld.cnf
systemctl restart mysql
```

导入表结构（clone 仓库后执行，DDL 说明见 [backend/data/README.md](../backend/data/README.md)）：

```bash
mysql -umini_spread -p mini_spread < backend/data/schema.sql
```

## 1.5 Redis 7

```bash
# Ubuntu 22.04 官方源只有 Redis 6.x，项目要求 7.x，用 Redis 官方 PPA
add-apt-repository -y ppa:redislabs/redis
apt update && apt install -y redis-server

# 配置密码 + 放开监听（原因同 MySQL）
sed -i 's/^# requirepass .*/requirepass <强密码>/' /etc/redis/redis.conf
sed -i 's/^bind 127.0.0.1.*/bind 0.0.0.0/' /etc/redis/redis.conf
systemctl enable --now redis-server
```

## 1.6 腾讯云 COS + CDN

1. 创建 COS Bucket，权限选**私有读写**
2. 配置 CDN 加速域名，开启**回源鉴权**（CDN 授权访问私有 Bucket）
3. CAM 访问管理获取 SecretId / SecretKey
4. CDN 控制台开启 **URL 鉴权（类型 D）**：主密钥即后续 `.env` 的 `CDN_AUTH_KEY`，时间戳格式选**十进制**，有效时长 ≥ 600 秒
5. 记下 `COS_SECRET_ID` / `COS_SECRET_KEY` / `COS_REGION` / `COS_BUCKET` / `COS_CDN_DOMAIN` / `CDN_AUTH_KEY`，第 2 章填 `.env` 时要用

访问链路：上传 = 预签名 PUT URL 前端直传（SecretKey 不出 CVM）；播放 = CDN URL 带 TypeD 签名 → CDN 校验 sign/t → 回源鉴权从 COS 拉取。

## 1.7 域名与 SSL 证书

- **两个域名**：小程序 API 域名（如 `api.example.com`，C 端 `/api/user|video|log`）+ 管理后台域名（如 `admin.example.com`，B 端 `/api/admin/*` 与前端静态页同源）。均需**已备案**，DNS A 记录都指向入口机公网 IP（单机形态即那台唯一的机器）
- **证书推荐方案**：腾讯云 CDN 控制台申请免费证书，两个域名各建一个 CDN 加速域名，CDN 节点做 HTTPS 终止，源站 Nginx 只监听 80（去除 [deploy/nginx/nginx.conf](../deploy/nginx/nginx.conf) 中的两个 HTTPS server block）
- 自持证书方案：两个域名各自证书 `域名.pem` + 私钥 `域名.key` 放入入口机 `deploy/nginx/ssl/`（已 gitignore，**切勿提交**），并让 `.env` 的两组 `NGINX_*_SSL_CERT` / `NGINX_*_SSL_CERT_KEY` 路径匹配；也可用一张 SAN 多域名证书，两组变量填同一路径
- 新域名证书与 DNS 就位后再启动 Nginx（`ssl_certificate` 文件缺失会导致 nginx 整体启动失败，连带小程序 API 一起挂）
- 本地自签证书生成命令见 [deploy/nginx/README.md](../deploy/nginx/README.md) 的「SSL」节

## 1.8 RabbitMQ

log-service 上报链路的消息队列（队列 `log.report`，durable，由 log-service 启动时自动声明），独立部署单元 `deploy/rabbitmq/`（compose 项目名 `mini-spread-mq`，镜像 `rabbitmq:3.13-management`，数据卷持久化 `/var/lib/rabbitmq`）。

```bash
# 单机形态与服务同机；多机形态为第 10 台 CVM 独占
cd /opt/mini-spread/deploy/rabbitmq
cp .env.example .env && vi .env   # 只填 MQ_USERNAME / MQ_PASSWORD
docker compose -p mini-spread-mq up -d
```

- `.env` 只含 `MQ_USERNAME` / `MQ_PASSWORD`（guest 账号仅限本机访问，建 `mini_spread` 专用账号），**必须与 `backend/log-service/.env` 的 `MQ_USERNAME` / `MQ_PASSWORD` 完全一致**，否则 log-service 无法连接。
- 端口：5672（AMQP，log-service 生产/消费）、15672（管理页，看队列堆积）；详细部署与监控命令见 [deploy/rabbitmq/README.md](../deploy/rabbitmq/README.md)。
- 本地开发：`brew install rabbitmq && brew services start rabbitmq`（localhost:5672，guest/guest），dev profile 默认直连。
- 迁移预案：可平滑迁至腾讯云 TDMQ RabbitMQ 版（兼容 AMQP 协议），换 log-service 的 `spring.rabbitmq.*` 地址与账号即可，`LogMessageProducer` 接口隔离、业务代码零改动。

---

# 2. 部署

单机与多机**共用同一批 compose 单元、同一批 README 步骤**，唯一差异是 `.env` 里的 IP 填法：

| | 2.1 单机部署 | 2.2 CVM 部署 |
|---|---|---|
| 机器数 | 1 台 | 10 台 |
| 用途 | 上线前低成本验证 / 小流量起步 | 生产目标形态 |
| 公共包准备 | 本机 `sync-common.sh` 跑一次 | 各机自建，或开发机构建后 scp |
| 服务 `.env` 的 `MYSQL_HOST`/`REDIS_HOST`/`MQ_HOST` | **本机内网 IP** | MySQL 机 / Redis 机内网 IP（`MQ_HOST` 仅 log-service，= RabbitMQ 机内网 IP） |
| Nginx `.env` 的 `UPSTREAM_*` | **127.0.0.1** | 各服务机内网 IP |
| 安全组 | 22 + 80/443 | 逐台按内网 IP 放行 |

两种形态的部署顺序一致：**RabbitMQ → 公共包 → 各服务 → Nginx（最后）→ 验证**。RabbitMQ 须早于 log-service（log-service 有重试+丢弃兜底，MQ 未就绪不会挂，但正常顺序先 MQ）；Nginx 放最后是因为它反代的上游必须先在。5 个服务之间无调用，彼此顺序任意。

## 2.1 单机部署（1 台机器）

前置：已完成 [1.3 Docker](#13-docker)、[1.4 MySQL 8](#14-mysql-8)、[1.5 Redis 7](#15-redis-7)、[1.6 COS + CDN](#16-腾讯云-cos--cdn)、[1.7 域名与证书](#17-域名与-ssl-证书)、[1.8 RabbitMQ](#18-rabbitmq)（全部装在这一台），安全组已放行 22 + 80/443。

先 clone 仓库（后续所有步骤都在这个目录下）：

```bash
git clone <仓库地址> /opt/mini-spread
```

### 2.1.1 公共包 minispread-common

5 个 Java 服务共享 `minispread-common`（CdnUrlSigner / RedisConfig / 统一 logback），jar **不进 git**（`backend/*/lib/` 已 gitignore），因此每台跑服务的机器在 `docker compose build` **之前**必须先备好。

```bash
cd /opt/mini-spread && bash scripts/sync-common.sh
```

一次生成 5 个服务的 `lib/`。宿主机无 Maven 时脚本自动用一次性 maven 容器构建，所以这台机器只需要 Docker。细节见 [backend/minispread-common/README.md](../backend/minispread-common/README.md)。

### 2.1.2 各服务部署

7 个单元（RabbitMQ + 5 个后端服务 + admin-web）逐个起，**RabbitMQ 先于 log-service**。每个单元的完整命令见其 README 的「**Docker 部署（prod）**」节（RabbitMQ 单元见其「部署」节；下表「部署步骤」列直达），本节只列清单与本形态特有的 `.env` 填法。

| # | 部署单元 | 目录 | compose 项目名 | 端口 | 本形态 `.env` 关键项 | 部署步骤 |
|---|---|---|---|---|---|---|
| 1 | RabbitMQ | `deploy/rabbitmq` | `mini-spread-mq` | 5672/15672 | `MQ_USERNAME`/`MQ_PASSWORD`（须与 log-service 的 `.env` 一致） | [deploy/rabbitmq README](../deploy/rabbitmq/README.md#部署) |
| 2 | user-service | `backend/user-service` | `mini-spread-user` | 8081 | `MYSQL_HOST`=本机内网 IP；`WECHAT_APPID`/`WECHAT_SECRET`；`USER_AUTH_SECRET` | [user-service README](../backend/user-service/README.md#docker-部署prod) |
| 3 | video-admin-service | `backend/video-admin-service` | `mini-spread-admin` | 8082 | `MYSQL_HOST`=本机内网 IP；`COS_*`（见 1.6）；`CDN_AUTH_KEY`；`ADMIN_USERNAME`/`ADMIN_PASSWORD`/`ADMIN_AUTH_SECRET` | [video-admin-service README](../backend/video-admin-service/README.md#docker-部署prod) |
| 4 | video-recommend-service | `backend/video-recommend-service` | `mini-spread-recommend` | 8083 | `MYSQL_HOST`/`REDIS_HOST`=本机内网 IP；`USER_AUTH_SECRET`；`CDN_AUTH_KEY`；`RECOMMEND_VALID_CATES`；`RECOMMEND_RATE_LIMIT_*` | [video-recommend-service README](../backend/video-recommend-service/README.md#docker-部署prod) |
| 5 | log-service | `backend/log-service` | `mini-spread-log` | 8084 | `MYSQL_HOST`/`REDIS_HOST`/`MQ_HOST`=本机内网 IP | [log-service README](../backend/log-service/README.md#docker-部署prod) |
| 6 | job-service | `backend/job-service` | `mini-spread-job` | 无（不发布） | `MYSQL_HOST`/`REDIS_HOST`=本机内网 IP | [job-service README](../backend/job-service/README.md#docker-部署prod) |
| 7 | admin-web | `frontends/video-admin-web` | `mini-spread-admin-web` | 8086 | **无 `.env`**（容器内 node 构建 → nginx 托管） | [video-admin-web README](../frontends/video-admin-web/README.md#docker-部署prod) |

单元通用流程（以 user-service 为例，其余同理，只换目录与项目名）：

```bash
cd /opt/mini-spread/backend/user-service
cp .env.example .env && vi .env     # MYSQL_HOST 填本机内网 IP，不是 127.0.0.1
docker compose -p mini-spread-user up -d --build
```

**跨单元共享密钥必须一致**（值取随机字符串，不一致的表现见括号）：

| 变量 | 出现位置 | 不一致的表现 |
|---|---|---|
| `USER_AUTH_SECRET` | user-service + video-recommend-service | 小程序全量 401 |
| `CDN_AUTH_KEY` | video-admin-service + video-recommend-service | 视频/封面播放 403（且空值直接启动失败） |

### 2.1.3 Nginx 入口

上面 7 个单元全部起来后再部署，它是唯一对外入口。完整说明见 [deploy/nginx/README.md](../deploy/nginx/README.md#docker-部署prod)。

```bash
cd /opt/mini-spread/deploy/nginx
# 两个域名证书放入 ssl/（gitignore，不入库；或用 CDN 终止 HTTPS，见 1.7）
# 新域名 DNS 与证书就位后再启动，否则 nginx 整体启动失败
cp .env.example .env && vi .env
docker compose -p mini-spread-nginx up -d
```

本形态 `.env` 的 `UPSTREAM_*` **全部填 127.0.0.1**（Nginx 用 host 网络，回环即宿主机，各服务端口已发布到宿主机）：

```env
UPSTREAM_USER=127.0.0.1
UPSTREAM_ADMIN=127.0.0.1
UPSTREAM_RECOMMEND=127.0.0.1
UPSTREAM_LOG=127.0.0.1
UPSTREAM_ADMIN_WEB=127.0.0.1
```

改 IP 只改 `.env` 再重启容器，`nginx.conf` 模板不动（启动时 envsubst 替换）。

### 2.1.4 验证

见 [2.3 验证](#23-验证)（两种形态通用）。

### 2.1.5 拆成多机

单机跑通后要扩到 10 台：新购 9 台 CVM → 按 [1.1 多机形态](#多机形态10-台) 规划 IP → 配 [1.2 安全组](#12-安全组)多机规则 → 按 [2.2](#22-cvm-部署10-台机器) 逐台部署 → 最后改入口机 `.env` 的 `UPSTREAM_*` 为各机内网 IP。**代码与 compose 文件不需要任何改动。**

## 2.2 CVM 部署（10 台机器）

前置：10 台机器按 [1.1 多机形态](#多机形态10-台) 规划完毕、[1.2 安全组](#12-安全组) 逐台配好、8 台跑容器的机器装好 [Docker](#13-docker)、MySQL 机与 Redis 机分别完成 [1.4](#14-mysql-8) / [1.5](#15-redis-7)、RabbitMQ 机完成 [1.8 RabbitMQ](#18-rabbitmq)、[COS+CDN](#16-腾讯云-cos--cdn) 与 [域名证书](#17-域名与-ssl-证书) 已就绪。

每台跑容器的机器都要先 clone 仓库：

```bash
git clone <仓库地址> /opt/mini-spread
```

### 2.2.1 公共包 minispread-common

jar 不进 git，**5 台服务机各自都要有**，且必须在该机 `docker compose build` 之前完成。二选一（细节见 [backend/minispread-common/README.md](../backend/minispread-common/README.md)）：

```bash
# a. 各服务机自己构建（脚本自动用 maven 容器，机器只需 Docker）
cd /opt/mini-spread && bash scripts/sync-common.sh

# b. 开发机构建一次后 scp 到各服务机（开发机需先跑过 sync-common.sh 才有 lib/）
scp backend/user-service/lib/minispread-common-* <user机>:/opt/mini-spread/backend/user-service/lib/
scp backend/video-admin-service/lib/minispread-common-* <admin机>:/opt/mini-spread/backend/video-admin-service/lib/
scp backend/video-recommend-service/lib/minispread-common-* <recommend机>:/opt/mini-spread/backend/video-recommend-service/lib/
scp backend/log-service/lib/minispread-common-* <log机>:/opt/mini-spread/backend/log-service/lib/
scp backend/job-service/lib/minispread-common-* <job机>:/opt/mini-spread/backend/job-service/lib/
```

admin-web 机不涉及公共包（纯前端单元）。

### 2.2.2 各服务部署

7 台机器各起一个单元（RabbitMQ 先于 log-service，其余顺序任意）。每台的完整命令见其 README 的「**Docker 部署（prod）**」节（RabbitMQ 单元见其「部署」节；下表「部署步骤」列直达）。

| # | 机器 | 部署单元 | 目录 | compose 项目名 | 端口 | 本形态 `.env` 关键项 | 部署步骤 |
|---|---|---|---|---|---|---|---|
| 1 | RabbitMQ 机 10.0.0.23 | RabbitMQ | `deploy/rabbitmq` | `mini-spread-mq` | 5672/15672 | `MQ_USERNAME`/`MQ_PASSWORD`（须与 log 机 `.env` 一致） | [deploy/rabbitmq README](../deploy/rabbitmq/README.md#部署) |
| 2 | user 机 10.0.0.11 | user-service | `backend/user-service` | `mini-spread-user` | 8081 | `MYSQL_HOST`=10.0.0.21；`WECHAT_APPID`/`WECHAT_SECRET`；`USER_AUTH_SECRET` | [user-service README](../backend/user-service/README.md#docker-部署prod) |
| 3 | admin 机 10.0.0.12 | video-admin-service | `backend/video-admin-service` | `mini-spread-admin` | 8082 | `MYSQL_HOST`=10.0.0.21；`COS_*`（见 1.6）；`CDN_AUTH_KEY`；`ADMIN_*` | [video-admin-service README](../backend/video-admin-service/README.md#docker-部署prod) |
| 4 | recommend 机 10.0.0.13 | video-recommend-service | `backend/video-recommend-service` | `mini-spread-recommend` | 8083 | `MYSQL_HOST`=10.0.0.21；`REDIS_HOST`=10.0.0.22；`USER_AUTH_SECRET`；`CDN_AUTH_KEY`；`RECOMMEND_VALID_CATES`；`RECOMMEND_RATE_LIMIT_*` | [video-recommend-service README](../backend/video-recommend-service/README.md#docker-部署prod) |
| 5 | log 机 10.0.0.14 | log-service | `backend/log-service` | `mini-spread-log` | 8084 | `MYSQL_HOST`=10.0.0.21；`REDIS_HOST`=10.0.0.22；`MQ_HOST`=10.0.0.23 | [log-service README](../backend/log-service/README.md#docker-部署prod) |
| 6 | job 机 10.0.0.15 | job-service | `backend/job-service` | `mini-spread-job` | 无（不发布） | `MYSQL_HOST`=10.0.0.21；`REDIS_HOST`=10.0.0.22 | [job-service README](../backend/job-service/README.md#docker-部署prod) |
| 7 | admin-web 机 10.0.0.16 | admin-web | `frontends/video-admin-web` | `mini-spread-admin-web` | 8086 | **无 `.env`** | [video-admin-web README](../frontends/video-admin-web/README.md#docker-部署prod) |

单元通用流程（以 user 机为例）：

```bash
cd /opt/mini-spread/backend/user-service
cp .env.example .env && vi .env     # MYSQL_HOST = MySQL 机内网 IP
docker compose -p mini-spread-user up -d --build
```

**跨机共享密钥必须一致**（两台机器的 `.env` 里填同一个值）：

| 变量 | 出现位置 | 不一致的表现 |
|---|---|---|
| `USER_AUTH_SECRET` | user 机 + recommend 机 | 小程序全量 401 |
| `CDN_AUTH_KEY` | admin 机 + recommend 机 | 视频/封面播放 403（且空值直接启动失败） |

### 2.2.3 Nginx 入口机

上面 7 台全部部署完成后，**最后**部署入口机。完整说明见 [deploy/nginx/README.md](../deploy/nginx/README.md#docker-部署prod)。

```bash
cd /opt/mini-spread/deploy/nginx
# 两个域名证书放入 ssl/（gitignore，不入库；或用 CDN 终止 HTTPS，见 1.7）
# 新域名 DNS 与证书就位后再启动，否则 nginx 整体启动失败
cp .env.example .env && vi .env
docker compose -p mini-spread-nginx up -d
```

本形态 `.env` 的 `UPSTREAM_*` 填**各服务机内网 IP**：

```env
UPSTREAM_USER=10.0.0.11        # user 机
UPSTREAM_ADMIN=10.0.0.12       # admin 机
UPSTREAM_RECOMMEND=10.0.0.13   # recommend 机
UPSTREAM_LOG=10.0.0.14         # log 机
UPSTREAM_ADMIN_WEB=10.0.0.16   # admin-web 机
```

改 IP 只改 `.env` 再重启容器，`nginx.conf` 模板不动（启动时 envsubst 替换）。job 机不在反代范围内（无 HTTP 接口）。

### 2.2.4 验证

见 [2.3 验证](#23-验证)（两种形态通用）。

## 2.3 验证

两种形态验证方式相同，都从公网域名走 Nginx 入口：

```bash
# 1. 拿 token（code 为空回落 visitor token）
TOKEN=$(curl -s -X POST https://api.example.com/api/user/login \
  -H 'Content-Type: application/json' -d '{}' \
  | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')

# 2. 推荐 feed（应返回 code=200 + 视频列表）
curl -H "Authorization: Bearer $TOKEN" \
  'https://api.example.com/api/video/recommend?page=1&size=4'

# 3. 管理后台（专用域名，根路径）
open https://admin.example.com/
```

排查顺序：先看单元自身容器状态与日志（`docker compose -p <项目名> ps` / `logs -f`），再看入口机 Nginx 日志确认反代是否打到了正确的上游。

**首次部署注意**：视频上传后 `status=0`（未上架），需在管理后台手动发布；`video:popular` 由 job-service 每 5 分钟重建，冷启动时推荐列表为空是正常的。

## 2.4 更新发布

单元级更新，改哪个单元只重启哪个：

```bash
cd /opt/mini-spread && git pull                        # 1. 拉代码
bash scripts/sync-common.sh                            # 2. 仅公共模块变更时（幂等；lib/ 不进 git，不随 pull 更新）
cd backend/user-service                                # 3. 进对应单元目录
docker compose -p mini-spread-user up -d --build       # 代码/依赖变更：重建镜像并重启
docker compose -p mini-spread-user restart             # 仅 .env 变更：重启即可
```

各单元的具体命令与日志查看见其 README 的「更新重启」「日志/状态」节。

## 2.5 日志查看与筛选

各服务只写 stdout（统一 logback 纯文本，无 ANSI 彩色），由 Docker json-file 驱动落盘（compose 已配 50MB×3 轮转，文件在 `/var/lib/docker/containers/<容器ID>/<容器ID>-json.log`，一般无需直接碰文件）：

```bash
docker logs -f <容器名>                                       # 实时跟随
docker logs --tail 200 <容器名> 2>&1 | grep -E "ERROR|WARN"     # 最近 200 行筛选错误/警告
docker logs --since 30m <容器名> 2>&1 | grep -E "ERROR|WARN"    # 近 30 分钟筛选
docker inspect -f '{{.LogPath}}' <容器名>                       # 查该容器日志文件路径
```

| 单元 | 容器名（container_name） |
|---|---|
| user-service | `mini-spread-user` |
| video-admin-service | `mini-spread-admin` |
| video-recommend-service | `mini-spread-recommend` |
| log-service | `mini-spread-log` |
| job-service | `mini-spread-job` |
| admin-web | `mini-spread-admin-web` |
| Nginx | `mini-spread-nginx` |
| RabbitMQ | `mini-spread-mq` |

- 日志级别大写（ERROR/WARN），grep 无转义符干扰；也可在单元目录 `docker compose -p <项目名> logs -f`。
- 排查顺序：先看单元自身容器日志，再看入口机 Nginx 日志确认反代是否打到正确上游。

---

## 附：本地开发环境

日常开发不用 Docker：后端 mvn 直跑（dev profile），管理后台 `npm run dev`，小程序用微信开发者工具。完整命令见根 [CLAUDE.md](../CLAUDE.md)「常用命令」，各服务的直跑前置条件见其 README 的「本地开发（mvn 直跑）」节。

| 维度 | 本地开发 | 生产（单机 / 多机） |
|---|---|---|
| 后端启动 | mvn 直跑（dev profile） | docker compose（prod profile） |
| Profile | `dev`：默认值齐全，开箱可启动 | `prod`：无默认值，全部强制环境变量 |
| MySQL / Redis | 本机 Homebrew，localhost，root/root 无密码 | apt 裸装，强密码，仅内网 IP 可访 |
| RabbitMQ | 本机 Homebrew（localhost:5672，guest/guest） | deploy/rabbitmq 单元（单机同机 / 多机第 10 台）；5672 仅 log-service 机内网 IP 可访 |
| COS | 开发 Bucket | 生产 Bucket |
| SSL | 自签名证书（`deploy/nginx/ssl/`，切勿提交） | 真实证书；推荐腾讯云 CDN 做 HTTPS 终止，源站只留 80 |
| 管理后台 | `npm run dev`（5173，代理 localhost:8082） | 独立容器（node 构建 → nginx 托管），8086 |
| 端口 | 各端口直连宿主机（8081~8085） | 各 808X 绑 0.0.0.0，安全组控制；仅 Nginx 80/443 对外 |
| 域名 | hosts 指向 127.0.0.1 | 已备案域名，DNS 指向入口机公网 IP |
| JDK / Maven | 宿主机需系统 Maven（直跑/公共模块构建用） | 仅存在于 Docker 构建镜像内，宿主机不需要 |

## 附：TKE 集群部署评估（备查，未启用）

> 状态：2026-08-22 评估结论备查。当前部署形态仍为第 2 章的 compose 单机/多机；启用本方案前需先补齐「前置改动」三件事。

### 结论

4 个无状态服务 + admin-web 适合集群化；job-service 保持单实例。Dockerfile 可原样复用，改动集中在部署层（新增 K8s 清单 + 替换入口 Nginx）。

### 组件映射

| 组件 | 现状（compose） | TKE 集群 |
|---|---|---|
| user/admin/recommend/log-service | 各一台 CVM 的 compose 单元 | Deployment + Service + HPA，**镜像原样复用** |
| job-service | 单实例、无端口 | Deployment **replicas: 1**（K8s 天然保证只有 1 个，不改代码），不建 Service/Ingress |
| admin-web | compose 单元 | Deployment（Dockerfile 已是「node 构建 → nginx 托管」，照搬）+ 独立 Ingress host（管理后台域名，根路径） |
| 入口 Nginx | 唯一对外入口（host 网络） | **被替换**：TKE Ingress Controller + 腾讯云 CLB，双域名 host 规则（小程序 API + 管理后台）与现有 [nginx.conf](../deploy/nginx/nginx.conf) 对应，证书挂 CLB |
| MySQL / Redis | 裸装 CVM | 云数据库（TKE 同 VPC 直连） |
| COS / CDN / 小程序 | — | 不动 |

- **Dockerfile 一行不用改**：5 个服务的多阶段构建照旧，在开发机 `sync-common.sh` 生成 `lib/` 后构建镜像，推**腾讯云 CCR 私有镜像仓库**，集群拉取。「每台 CVM 各自构建」流程随之消失。
- **`.env` 收敛为 ConfigMap + Secret**：跨机共享密钥（`USER_AUTH_SECRET` / `CDN_AUTH_KEY`）进 Secret，每服务配置进 ConfigMap。扩副本不再有「装 Docker → clone → 填 .env → 起 compose」流程。
- K8s 清单放 `deploy/k8s/` 与 compose **并存**，compose 保留为单机回退形态。

### 前置改动（启用前必须完成，均需确认后实施）

1. **健康检查端点**：全库 5 个服务均无 actuator，K8s probe 无 HTTP 端点可探，TCP 探针会掩盖「JVM 活着但初始化失败」。需补轻量 `/health` 或引入 actuator（服务侧代码改动）。
2. **job-service 更新策略**：RollingUpdate 的 Pod 重叠窗口会让两个 `@Scheduled` 实例同时跑，触发 [PopularRecallJob.java](../backend/job-service/src/main/java/com/minispread/job/recall/PopularRecallJob.java) / [NewRecallJob.java](../backend/job-service/src/main/java/com/minispread/job/recall/NewRecallJob.java) 的「先 DEL 后 ZADD」竞态。Deployment 配 `strategy: Recreate`（一行 YAML，不改代码）。
3. **网络模式选 VPC-CNI**：Global Router 下 Pod 用 overlay IP，每次调度变动、云数据库安全组无法按 IP 白名单；VPC-CNI 让 Pod 直拿 VPC 内网 IP，安全组按子网段放行，与现有「按内网 IP 管控」心智一致。**建集群时就要选，事后迁移很痛。**

### 收益与代价

- **收益**：HPA 弹性扩缩（对「多台 CVM」诉求的终极形态，从手工加机变成按 CPU/QPS 自动加 Pod）；滚动发布零停机；Pod 自动拉起；配置收敛进集群。
- **代价**：新增 K8s 对象面（约 20+ 个 YAML）；CCR 仓库与推送流程；集群管理费 + 节点费（小集群起步，比 9 台小 CVM 未必便宜，弹性在）；团队需会 `kubectl`。

### 迁移路径（可并行不踩坑）

旧 CVM 架构继续跑 → TKE + 云数据库并行建好 → 逐个服务灰度（先 log-service 等低风险单元）→ 最后改 DNS 切流量到 CLB → 确认稳定后下线旧机。

## 边界与约束

| 项 | 说明 |
|---|---|
| 服务独立 | 5 个服务无互调，各自启动不依赖其他服务；跨机协调仍只靠共享 MySQL/Redis |
| 共享数据库 | 同一 MySQL 各管各表；recommend 只读 t_video_info + t_video_stat |
| 计数最终一致 | job-service 每 5 分钟聚合，有 5 分钟延迟 |
| Redis 降级 | recommend 读取失败降级为空集（不阻塞推荐）；log-service 曝光写入失败仅告警、不影响 ACK |
| 上报链路 | 行为日志经 RabbitMQ 队列 `log.report`（log-service 独占生产/消费）；produce/consume 失败重试 1 次（`LOG_RETRY_TIMES`，共 2 次尝试）后丢弃 + error 日志（日志允许少量丢失，可观测性靠日志） |
| MQ 迁移预案 | 可迁腾讯云 TDMQ RabbitMQ 版（兼容 AMQP 协议）：换 log-service 的 `spring.rabbitmq.*` 地址与账号即可，`LogMessageProducer` 接口隔离、业务代码零改动 |
| 认证范围 | 管理端 `/api/admin/**` 需 JWT（24h，登录失败 HTTP 401）；小程序 `/api/video/**` 需 token（缺/坏/过期 → HTTP 401）；`/api/user/login` 免鉴权；`/api/log/**` 不鉴权仅解析身份 |
| 上报链路不设防 | `/api/log/**` 不验签不验过期，伪造上报（刷播放数/污染曝光 ZSet）属接受风险；防身份伪造只覆盖读取路径 |
| COS 安全 | Bucket 私有读写，CDN 回源鉴权，下发 URL TypeD 签名（`CDN_AUTH_KEY` 空则 admin/recommend 启动失败） |
| 文件限制 | 视频 ≤ 100MB、封面 ≤ 5MB（Nginx `client_max_body_size 100m`） |
| 网络与安全组 | 同 VPC 内网互通；服务 808X 仅入口机可访、MySQL 3306 / Redis 6379 仅服务机可访、22 仅运维出口 IP；公网管理数据库走 SSH 隧道 |
| 配置管理 | .env → Docker Compose env → Spring `${}`；敏感信息不入 git |
| 统一响应 | `{code, data}` envelope，业务错误 HTTP 200 + 非 200 code；唯一例外：管理端登录失败 HTTP 401 |
| 技术栈约束 | Java 8 + Spring Boot 2.7.18（`javax.*`，不可用 var/records/text blocks）；Redis 配置前缀必须 `spring.redis.*` |

## 各项目文档索引

| 项目 | 文档 |
|---|---|
| 整体设计与部署 | 本文档 |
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
