# 生产部署与运维指南

生产部署共 8 个 Docker Compose 部署单元（5 个后端服务 + admin-web + Nginx + RabbitMQ），有两种形态，**代码与 compose 文件完全相同，差异只在 `.env` 里的 IP 填法**：

- **单机**：8 个单元 + MySQL / Redis 全部落在 1 台 CVM
- **多机**：一单元一台共 10 台，同地域同 VPC 内网互通

两种形态下 Nginx 都是唯一对外入口。

本文只写**跨单元的顺序、清单与形态差异**；逐单元的分步命令在各单元 README 的「Docker 部署（prod）」节，下方表格直达。

- 本地开发环境（非 Docker）见 [onboarding.md](onboarding.md)
- 架构设计与服务间协调见 [architecture.md](architecture.md)

## 1. 环境准备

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

### 1.1 机器规划

#### 单机形态（1 台）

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

#### 多机形态（10 台）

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

### 1.2 安全组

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

### 1.3 Docker

所有跑容器的机器都要装（单机 1 台；多机 8 台：5 服务机 + admin-web 机 + 入口机 + RabbitMQ 机）。**JDK / Maven / Node 都不需要**，全部在容器内构建。

```bash
apt install -y docker.io docker-compose-v2
systemctl enable --now docker
```

### 1.4 MySQL 8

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

### 1.5 Redis 7

```bash
# Ubuntu 22.04 官方源只有 Redis 6.x，项目要求 7.x，用 Redis 官方 PPA
add-apt-repository -y ppa:redislabs/redis
apt update && apt install -y redis-server

# 配置密码 + 放开监听（原因同 MySQL）
sed -i 's/^# requirepass .*/requirepass <强密码>/' /etc/redis/redis.conf
sed -i 's/^bind 127.0.0.1.*/bind 0.0.0.0/' /etc/redis/redis.conf
systemctl enable --now redis-server
```

### 1.6 腾讯云 COS + CDN

1. 创建 COS Bucket，权限选**私有读写**
2. 配置 CDN 加速域名，开启**回源鉴权**（CDN 授权访问私有 Bucket）
3. CAM 访问管理获取 SecretId / SecretKey
4. CDN 控制台开启 **URL 鉴权（类型 D）**：主密钥即后续 `.env` 的 `CDN_AUTH_KEY`，时间戳格式选**十进制**，有效时长 ≥ 600 秒
5. 记下 `COS_SECRET_ID` / `COS_SECRET_KEY` / `COS_REGION` / `COS_BUCKET` / `COS_CDN_DOMAIN` / `CDN_AUTH_KEY`，第 2 章填 `.env` 时要用

访问链路：上传 = 预签名 PUT URL 前端直传（SecretKey 不出 CVM）；播放 = CDN URL 带 TypeD 签名 → CDN 校验 sign/t → 回源鉴权从 COS 拉取。

### 1.7 域名与 SSL 证书

- **两个域名**：小程序 API 域名（如 `api.example.com`，C 端 `/api/user|video|log`）+ 管理后台域名（如 `admin.example.com`，B 端 `/api/admin/*` 与前端静态页同源）。均需**已备案**，DNS A 记录都指向入口机公网 IP（单机形态即那台唯一的机器）
- **证书推荐方案**：腾讯云 CDN 控制台申请免费证书，两个域名各建一个 CDN 加速域名，CDN 节点做 HTTPS 终止，源站 Nginx 只监听 80（去除 [deploy/nginx/nginx.conf](../deploy/nginx/nginx.conf) 中的两个 HTTPS server block）
- 自持证书方案：两个域名各自证书 `域名.pem` + 私钥 `域名.key` 放入入口机 `deploy/nginx/ssl/`（已 gitignore，**切勿提交**），并让 `.env` 的两组 `NGINX_*_SSL_CERT` / `NGINX_*_SSL_CERT_KEY` 路径匹配；也可用一张 SAN 多域名证书，两组变量填同一路径
- 新域名证书与 DNS 就位后再启动 Nginx（`ssl_certificate` 文件缺失会导致 nginx 整体启动失败，连带小程序 API 一起挂）
- 本地自签证书生成命令见 [deploy/nginx/README.md](../deploy/nginx/README.md) 的「SSL」节

### 1.8 RabbitMQ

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


## 2. 部署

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

各单元启动命令均在单元目录内执行：compose 会自动读取单元目录内的 `.env`（不必单独导出环境变量），`SPRING_PROFILES_ACTIVE` 默认 `prod`（`application-prod.yml` 无默认值、全部强制环境变量）。

本地开发环境（mvn 直跑、npm run dev）不使用 Docker，完整说明见 [onboarding.md](onboarding.md)。

### 2.1 单机部署（1 台机器）

前置：已完成 [1.3 Docker](#13-docker)、[1.4 MySQL 8](#14-mysql-8)、[1.5 Redis 7](#15-redis-7)、[1.6 COS + CDN](#16-腾讯云-cos--cdn)、[1.7 域名与证书](#17-域名与-ssl-证书)、[1.8 RabbitMQ](#18-rabbitmq)（全部装在这一台），安全组已放行 22 + 80/443。

先 clone 仓库（后续所有步骤都在这个目录下）：

```bash
git clone <仓库地址> /opt/mini-spread
```

#### 2.1.1 公共包 minispread-common

5 个 Java 服务共享 `minispread-common`（CdnUrlSigner / RedisConfig / 统一 logback），jar **不进 git**（`backend/*/lib/` 已 gitignore），因此每台跑服务的机器在 `docker compose build` **之前**必须先备好。

```bash
cd /opt/mini-spread && bash scripts/sync-common.sh
```

一次生成 5 个服务的 `lib/`。宿主机无 Maven 时脚本自动用一次性 maven 容器构建，所以这台机器只需要 Docker。细节见 [backend/minispread-common/README.md](../backend/minispread-common/README.md)。

#### 2.1.2 各服务部署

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

#### 2.1.3 Nginx 入口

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

#### 2.1.4 验证

见 [2.3 验证](#23-验证)（两种形态通用）。

#### 2.1.5 拆成多机

单机跑通后要扩到 10 台：新购 9 台 CVM → 按 [1.1 多机形态](#多机形态10-台) 规划 IP → 配 [1.2 安全组](#12-安全组)多机规则 → 按 [2.2](#22-cvm-部署10-台机器) 逐台部署 → 最后改入口机 `.env` 的 `UPSTREAM_*` 为各机内网 IP。**代码与 compose 文件不需要任何改动。**

### 2.2 CVM 部署（10 台机器）

前置：10 台机器按 [1.1 多机形态](#多机形态10-台) 规划完毕、[1.2 安全组](#12-安全组) 逐台配好、8 台跑容器的机器装好 [Docker](#13-docker)、MySQL 机与 Redis 机分别完成 [1.4](#14-mysql-8) / [1.5](#15-redis-7)、RabbitMQ 机完成 [1.8 RabbitMQ](#18-rabbitmq)、[COS+CDN](#16-腾讯云-cos--cdn) 与 [域名证书](#17-域名与-ssl-证书) 已就绪。

每台跑容器的机器都要先 clone 仓库：

```bash
git clone <仓库地址> /opt/mini-spread
```

#### 2.2.1 公共包 minispread-common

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

#### 2.2.2 各服务部署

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

#### 2.2.3 Nginx 入口机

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

#### 2.2.4 验证

见 [2.3 验证](#23-验证)（两种形态通用）。

### 2.3 验证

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

### 2.4 更新发布

单元级更新，改哪个单元只重启哪个：

```bash
cd /opt/mini-spread && git pull                        # 1. 拉代码
bash scripts/sync-common.sh                            # 2. 仅公共模块变更时（幂等；lib/ 不进 git，不随 pull 更新）
cd backend/user-service                                # 3. 进对应单元目录
docker compose -p mini-spread-user up -d --build       # 代码/依赖变更：重建镜像并重启
docker compose -p mini-spread-user restart             # 仅 .env 变更：重启即可
```

各单元的具体命令与日志查看见其 README 的「更新重启」「日志/状态」节。

### 2.5 日志查看与筛选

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
