# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## 项目概述

mini-spread：面向生产上线的短视频信息流应用。C 端为微信小程序（feed 流），B 端为 PC Web 视频管理后台。后端为 5 个独立 Spring Boot 微服务，**服务间没有任何 HTTP 调用**，全部通过共享 MySQL（各服务各管各表）+ 共享 Redis（约定 key）协调。视频/封面文件存腾讯云 COS（私有桶 + CDN 回源鉴权），客户端经预签名 URL 直传，文件永不经过 CVM；后端下发 CDN URL 带腾讯云 TypeD 鉴权签名（`CdnUrlSigner`，密钥 `CDN_AUTH_KEY`，空则 admin/recommend 启动失败）。

生产部署共 8 个 Docker Compose 部署单元（5 服务 + admin-web + Nginx + RabbitMQ），有两种形态，**代码与 compose 文件完全相同，差异只在 `.env` 的 IP 填法**：**单机**（8 单元 + MySQL/Redis 全落 1 台 CVM，服务 `.env` 的 `MYSQL_HOST`/`REDIS_HOST`/`MQ_HOST`（log-service）填本机内网 IP、Nginx `UPSTREAM_*` 填 127.0.0.1）与**多机**（一单元一台共 10 台，同地域同 VPC 内网互通，MySQL/Redis 各独立一台裸装、RabbitMQ 为第 10 台独占）。两种形态下 Nginx 都是唯一对外入口。完整手册见 `docs/design.md` 第 1～2 章。

## 目录结构

| 路径 | 说明 |
|---|---|
| `backend/<service>/` | 5 个 Spring Boot 服务，每个目录含独立 `settings.xml`（阿里云 Maven 镜像）与 `Dockerfile`，无 mvnw wrapper |
| `backend/data/schema.sql` | 共享 MySQL 建表脚本 |
| `frontends/wechat-app/` | 微信小程序（原生，无 npm 构建） |
| `frontends/video-admin-web/` | 管理后台（React 19 + Vite 8 + TS + Ant Design 6） |
| `deploy/nginx/` | Nginx 独立部署单元（host 网络，唯一对外入口，双域名：小程序 API 域名反代 `/api/user|video|log`，管理后台域名同源承载 `/api/admin` + 前端静态页） |
| `deploy/rabbitmq/` | RabbitMQ 独立部署单元（compose 项目名 `mini-spread-mq`，镜像 rabbitmq:3.13-management，队列 `log.report` 由 log-service 声明） |
| `backend/<service>/docker-compose.yml` + `.env.example` | 各服务独立部署单元（compose 项目名 `mini-spread-<域>`，可同机共存或各占一台 CVM，job-service 不发布端口） |
| `backend/minispread-common/` | 公共模块：CdnUrlSigner / RedisConfig / 统一 logback-spring.xml（版本固定 1.0.0） |
| `scripts/` | sync-common.sh（公共 jar 构建分发） |
| `docs/design.md` | 总体设计 + 部署手册（第 1 章环境准备、第 2 章单机/多机部署）；各项目设计见各项目 README.md |
| `docs/superpowers/` | 过程性 spec/plan 归档 |

## 服务地图

| 服务 | 端口 | 职责 |
|---|---|---|
| user-service | 8081 | 微信登录（code → jscode2session → `t_user`） |
| video-admin-service | 8082 | 视频 CRUD/上下架 + COS 预签名直传 + 管理端 JWT 认证（拦截 `/api/admin/**`，仅放行 login） |
| video-recommend-service | 8083 | 推荐 feed（召回 + 去重 + 补全） |
| log-service | 8084 | 行为日志接收入队 + 攒批消费落库（500 条/2 秒）+ 曝光 ZSet 批量写 |
| job-service | 8085 | **无 HTTP 接口**（`web-application-type: none`），定时聚合计数（与召回解耦）+ 召回缓存模块化重建（热门/新视频，独立调度，配置块删留启停） |

- Nginx 路由（双域名）：小程序 API 域名 `api.*` 承载 `/api/user/*`→:8081、`/api/video/*`→:8083、`/api/log/*`→:8084；管理后台域名 `admin.*` 同源承载 `/api/admin/*`→:8082 与 `/`→:8086（前端相对路径 `/api`，无跨域）。反代目标由入口机 `.env` 的 `UPSTREAM_*` 注入 nginx.conf 模板（单机填 127.0.0.1，多机填各服务机内网 IP）。
- 端口：本地 mvn 直跑时各端口直连宿主机（8081~8085）；生产各服务端口绑 0.0.0.0（job-service 不发布），多机形态安全组仅放行入口机内网 IP，唯一对外入口是 host 网络的 Nginx 80/443。

## 常用命令

### 后端（本地 mvn 直跑，日常开发）

前置：本地 MySQL 8 / Redis 7 + RabbitMQ（`brew install rabbitmq && brew services start rabbitmq`，log-service 上报链路用）+ 导入 `backend/data/schema.sql`（命令见 backend/data/README.md；localhost、root/root、Redis 无密码）；首次或公共模块变更后先 `cd backend/minispread-common && mvn -s settings.xml install`。

```bash
cd backend/<service>
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```

- 无 mvnw wrapper，用系统 Maven；`-s settings.xml` 指向各服务目录下的阿里云镜像配置（Docker 构建阶段自动复制，直跑需手动指定）。
- dev profile（`application-dev.yml`）自带默认值：MySQL `localhost:3306/mini_spread`（root/root）、Redis `localhost:6379`、RabbitMQ `localhost:5672`（guest/guest，log-service）、端口 8081~8085 固定、SQL 日志输出。
- dev profile 下仍无默认值的配置（默认空串），需在 shell 中先导出：`WECHAT_SECRET`（user-service 登录必需）、`COS_SECRET_ID` / `COS_SECRET_KEY` / `COS_BUCKET` / `COS_CDN_DOMAIN`（video-admin-service 上传必需）、`CDN_AUTH_KEY`（admin/recommend 两服务启动必需，CDN TypeD 鉴权密钥，空 = 启动失败）、`RECOMMEND_VALID_CATES`（video-recommend-service 推荐必需，空 = 拦截全部返回空列表）。
- 直跑时管理后台 `npm run dev` 的代理（→localhost:8082）正对应此模式。

### 后端（Docker 部署，prod）

**完整手册见 `docs/design.md`**：第 1 章环境准备（机器规划/安全组/Docker/MySQL/Redis/RabbitMQ/COS+CDN/域名证书），第 2 章部署（2.1 单机、2.2 多机，各含 RabbitMQ → 公共包 → 各服务 → Nginx → 验证）。各服务 README「Docker 部署（prod）」有本单元分步命令与 `.env` 单机/多机差异表。通用流程（以 user-service 为例）：

```bash
# 1. 装 Docker（JDK/Maven/Node 都不需要，容器内构建）
apt install -y docker.io docker-compose-v2
# 2. clone 仓库
git clone <仓库地址> /opt/mini-spread
# 3. 准备公共 jar（二选一；详见 backend/minispread-common/README.md）
cd /opt/mini-spread && bash scripts/sync-common.sh   # a. 本机构建（无 Maven 自动用 maven 容器）
# b. 开发机 scp: scp backend/user-service/lib/minispread-common-* <本机>:/opt/mini-spread/backend/user-service/lib/
# 4. 单元目录填 .env（MYSQL_HOST / REDIS_HOST：单机=本机内网 IP，多机=MySQL/Redis 机内网 IP）
cd /opt/mini-spread/backend/user-service
cp .env.example .env && vi .env
# 5. 启动
docker compose -p mini-spread-user up -d --build
```

- **单机形态的坑**：服务容器跑 bridge 网络，`MYSQL_HOST`/`REDIS_HOST` 必须填**本机内网 IP**（容器内 127.0.0.1 指向容器自己）；而 Nginx 用 host 网络，其 `UPSTREAM_*` 反而要填 **127.0.0.1**。
- 部署顺序：RabbitMQ（`deploy/rabbitmq`，早于 log-service；log-service 有重试+丢弃兜底，MQ 未就绪不会挂）→ 公共包（必须早于 `compose build`，`lib/` 不进 git）→ 5 服务 + admin-web（彼此无依赖，顺序任意）→ Nginx（最后，上游须先在）。
- 更新重启：`git pull` →（公共 jar 变更时 `sync-common.sh`）→ 单元目录 `docker compose -p <项目名> up -d --build`；日志/状态：`docker compose -p <项目名> ps` / `logs -f`。
- compose 自动读取单元目录内 `.env`；`SPRING_PROFILES_ACTIVE` 默认 `prod`，`application-prod.yml` 无默认值、全部强制环境变量。
- 本地自签证书：`mkdir -p deploy/nginx/ssl && openssl req -x509 -newkey rsa:2048 -keyout deploy/nginx/ssl/api.example.com.key -out deploy/nginx/ssl/api.example.com.pem -days 3650 -nodes -subj "/CN=api.example.com"`；管理后台域名 `admin.example.com` 再照此生成一份（切勿提交）。
- RabbitMQ 在 compose 内（`deploy/rabbitmq` 单元，镜像 rabbitmq:3.13-management，单机与服务同机、多机第 10 台独占）；MySQL 8 / Redis 7 不在 compose 内，裸装（单机与服务同机，多机各独立一台）。

### 管理后台 frontends/video-admin-web

```bash
npm install
npm run dev      # http://localhost:5173，/api 代理到 localhost:8082（直连 video-admin-service）
npm run build    # tsc -b && vite build，产物 dist/ 由 nginx 在管理后台专用域名根路径静态服务
npm run lint     # oxlint（.oxlintrc.json）
```

Node.js ≥ 20.19（Vite 8 要求）。

### 微信小程序 frontends/wechat-app

无 npm 构建，用微信开发者工具直接打开 `frontends/wechat-app/` 目录。后端地址硬编码在 `config.js` 的 `baseUrl`（当前为 `https://api.flowyflix.com`），本地开发需 hosts 指向 + 自签证书。appid `wx39b3ab77d63e9dee`（须与 `.env` 中 `WECHAT_APPID` 一致）。

## 运行环境差异（本地开发 vs 生产）

| 维度 | 本地开发 | 生产（单机 / 多机） |
|---|---|---|
| 后端启动 | mvn 直跑（dev profile） | docker compose（prod profile） |
| Profile | `dev`：默认值齐全，开箱可启动 | `prod`：无默认值，全部强制环境变量 |
| MySQL / Redis | 本机（Homebrew，localhost） | 裸装（apt，强密码）；多机形态 3306/6379 仅各服务机内网 IP 可访 |
| RabbitMQ | 本机 Homebrew（localhost:5672，guest/guest） | `deploy/rabbitmq` 单元（单机同机 / 多机第 10 台）；5672 仅 log-service 机内网 IP 可访 |
| COS | 开发 Bucket（凭证填 `.env` / shell 环境变量） | 生产 Bucket |
| SSL | 自签名证书（`deploy/nginx/ssl`，切勿提交） | 真实证书；推荐腾讯云 CDN 做 HTTPS 终止，源站 Nginx 只留 80 |
| 管理后台 | `npm run dev`（5173，代理 localhost:8082） | 独立容器（node 构建 → nginx 托管），8086，Nginx 管理后台专用域名根路径反代（与 `/api/admin` 同源）；宿主机无需 Node |
| 端口 | 各端口直连宿主机（8081~8085） | 808X 绑 0.0.0.0；多机形态安全组仅放行入口机内网 IP；仅 Nginx 80/443 对外（host 网络 + 安全组） |
| 域名 | hosts 指向 127.0.0.1 | 已备案域名，DNS 指向入口机公网 IP |
| JDK / Maven | 宿主机需系统 Maven（直跑/公共模块构建用） | 仅存在于 Docker 构建镜像内，宿主机不需要（公共模块用一次性 maven 容器构建） |

## 架构大图

### 服务间协调（无 HTTP 调用，靠共享 MySQL + Redis 约定 key）

| Redis Key | 写入方 | 读取方 | 说明 |
|---|---|---|---|
| `video:popular` | job-service（PopularRecallJob） | recommend | 热门 ZSet，score=播放数；status=1 且 stat 30 天内活跃，默认 top100（窗口/条数/间隔可配） |
| `video:new` | job-service（NewRecallJob） | recommend | 新视频 ZSet，score=修改时间毫秒；status=1 且 7 天内修改，默认 top200（窗口/条数/间隔可配） |
| `video:feature:{video_id}` | job-service | recommend | 视频特征 String(JSON: cate/keyword)，只写 status=1，每 10 分钟重写，TTL 7 天 |
| `user:exposure:{uid}` / `visitor:exposure:{vid}` | log-service（消费端批量写） | recommend | 曝光去重 ZSet（上限 500，TTL 7 天；最长 ~2 秒延迟） |
| `user:history:{uid}` / `visitor:history:{vid}` | recommend | recommend | 下发去重 ZSet（上限 200，TTL 30 分钟） |

- 有 userId 用 `user:` key，否则用 `visitor:` key；同一事件只写一个 key。
- RabbitMQ：队列 `log.report`（durable，log-service 启动时声明），log-service 独占生产/消费，行为上报经它攒批后落库。
- 共享表：`t_user`（user-service）、`t_video_info`（admin-service 写入 / recommend 只读）+ `t_video_stat`（job-service 写入 / recommend 只读）、`t_login_log` / `t_video_action_log` / `t_share_log` / `t_share_click_log`（log-service）。
- job-service 默认每 5 分钟（`job.aggregate.interval-ms` 可配置）对 `t_video_action_log` **全量重算**计数 → upsert `t_video_stat`；召回缓存由各召回模块独立调度重建（`PopularRecallJob` → `video:popular`，`NewRecallJob` → `video:new`，`job.recall.*` 配置块删留启停）。

### 两条核心数据流

- **C 端**：小程序 `wx.login` → user-service 调微信 `jscode2session` → 落 `t_user`；推荐 feed 召回**只读 Redis**（多路策略按配置合并：`video:new` + `video:popular`），特征过滤读 `video:feature:{id}`（cate 白名单 `valid-cates`，fail-closed），MySQL 只做补全；行为上报 log-service 入 RabbitMQ 队列 → 消费端攒批（500 条/2 秒）落库 + 曝光 ZSet 批量写 → job-service 聚合 → 各召回模块独立调度重建召回池。
- **B 端**：JWT 登录 → `prepare-upload` 拿 COS 预签名 PUT URL（10 分钟有效）→ 浏览器直传 COS → `save` 写 `t_video_info`（status=0 未上架，人工审核后发布）。

## 开发约定

### 文档

- 文档分两层：`docs/design.md` 放**整体设计 + 部署手册**（前半：服务拆分、服务间协调、核心数据流；后半：第 1 章环境准备、第 2 章单机/多机部署）；**各项目设计放各项目 README.md**（`backend/<service>/`、`backend/minispread-common/`、`backend/data/`、`frontends/*/`、`deploy/nginx/`），设计变更时更新对应文档（design.md 末尾有索引表）。
- 部署章节的分工：design.md 第 2 章只写**跨单元的顺序、清单与形态差异**，逐单元的分步命令留在各 README 的「Docker 部署（prod）」节，design.md 用表格链接过去 —— 新增服务时必须在 design.md 的 2.1.2 / 2.2.2 两张表里各加一行，否则新服务在部署手册里等于不存在。
- 过程性 spec/plan 写入 `docs/superpowers/{specs,plans}/` 按 `YYYY-MM-DD-<topic>.md` 归档（已落地设计的历史记录，状态已标注「已实现」），**不要**合并回 design.md / README；已作废的旧设计归档已删除。
- `docs/superpowers/` 是本地开发中间过程，**不提交 git**（已 gitignore，commit 本身即修改记录）。

### 密钥与环境变量

- **禁止读取/修改 `.env`**；只允许读写 `.env.example`。修改 `.env.example` 后提示用户自行同步 `.env`。各部署单元各自持有一份 `.env`（`cp .env.example .env`），**只含本单元消费的变量**；跨服务共享密钥各 .env 值必须一致：`USER_AUTH_SECRET`（user + recommend 两处）、`CDN_AUTH_KEY`（admin + recommend 两处）。
- 各单元 `.env`、`deploy/nginx/ssl/`、`backend/*/lib/` 已 gitignore，永不提交；`WECHAT_SECRET` / session_key 严禁落日志。

### 技术栈约束

- 后端 Java 8 + Spring Boot 2.7.18：只能用 `javax.*`（非 `jakarta.*`），不可用 var/records/text blocks。
- Redis 配置前缀必须用 `spring.redis.*`（Boot 2.7 语法），写错前缀会被静默忽略并回退 localhost。
- 全库注释、文档、UI 文案、commit message 均为中文；commit 遵循 conventional commits（`feat:`/`refactor:`/`docs:`/`fix:` 等）。
- **提交纪律**：可以自行 commit，不必每次停下等指示；但一次任务若产生了多个提交，任务完成后必须把该任务的多个提交合并成一个（`git reset --soft` 后重新 commit；合并前确认未推送，已推送则先征询用户）。与任务无关的既有未提交改动不并入任务提交。
- 改动业务代码前，先分析根因并与用户确认后再动手。

### 业务规则要点

- 统一响应 envelope `{code, data}`；业务错误也返回 HTTP 200 + 非 200 code（小程序 `utils/api.js` 只认 `statusCode===200 && code===200`）。例外：管理端登录失败返回 HTTP 401（管理后台 Axios 拦截器按 401 跳登录，有意为之）。
- 推荐接口 `page` 参数**不参与分页切片**（feed 语义靠 exposure/history 去重），仅回显并记录会话请求次数，为后续内容打散/多样性策略预留 —— 不要当"无用参数"清理。
- `t_video_info.status`：1 已发布 / 0 未上架（上传默认 0，人工审核后手动发布；下架即置 0）；动作枚举 `exposure/play/click`（另有 `login` 用于登录日志表；`share` 已废弃无生产者，枚举保留仅兼容历史数据）。
- 管理后台：JWT 24h 过期、单管理员账号（来自 `.env`）；批量上传 CSV 为 UTF-8/逗号分隔/无表头/6 列（标题,分类,关键词,标签,封面,视频），COS 上传成功后才写库、失败清理已传对象（防孤儿文件）；cate 为分类 ID（离线映射，后端不做校验）；视频 ≤100MB、封面 ≤5MB（Nginx `client_max_body_size 100m`）。
- 小程序端：visitorId 由后端生成（SecureRandom，BASE62 12 位，visitor token 的 sub）；客户端 Storage 只存 token，身份按需从 payload 解码；请求统一走 `utils/api.js`（自动附带 Bearer token，401 静默重登后重试一次）。
- 日志上报链路：经 RabbitMQ 队列 `log.report`（log-service 独占生产/消费，攒批 500 条/2 秒）；produce/consume 失败重试 1 次（`LOG_RETRY_TIMES`，共 2 次尝试）后丢弃 + error 日志（日志允许少量丢失，可观测性靠日志）；曝光去重 ZSet 由消费端批量写，最长 ~2 秒延迟（快速翻页时可能出现重复视频）。

### 现状

- `minispread-common` 的 CdnUrlSigner 有 JUnit 5 单元测试（全库首个）；log-service 现有 4 个纯逻辑层 JUnit 5 测试类（mq 包 LogMessageFactoryTest / RabbitMqLogProducerTest / LogMessageGrouperTest，redis 包 ExposureRedisGroupTest，共 21 个测试）；video-recommend-service 现有 2 个召回纯逻辑测试类（recall 包 NewRecallStrategyTest / RecallManagerTest，2026-08 召回模块化引入）；其余服务侧（user / video-admin / job）仍无测试，Docker 构建保持 `-DskipTests`。服务侧新增测试属于引入新实践，先与用户确认。
