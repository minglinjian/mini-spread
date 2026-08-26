# 新人快速上手

**本文是全库唯一的命令来源。** 任何启动、构建、测试命令都写在这里，其他文档不重复。

生产部署（Docker）不在本文范围，见 [deployment.md](deployment.md)。

## 1. 装什么

日常开发**不用 Docker**：后端 mvn 直跑，前端 npm，数据库用 Homebrew 服务。

| 依赖 | 版本要求 | 说明 |
|---|---|---|
| JDK | 8 | 项目锁死 Java 8，不可用更高版本语法 |
| Maven | 系统安装即可 | **无 mvnw wrapper**，所有命令须带 `-s settings.xml` |
| Node.js | ≥ 20.19 | Vite 8 硬性要求，仅管理后台需要 |
| MySQL | 8 | `brew install mysql && brew services start mysql` |
| Redis | 7 | `brew install redis && brew services start redis` |
| RabbitMQ | 3.x | `brew install rabbitmq && brew services start rabbitmq`（log-service 上报链路必需） |
| 微信开发者工具 | 最新 | 打开小程序项目用 |

dev profile 默认连 `localhost`：MySQL `root/root`、Redis 无密码、RabbitMQ `guest/guest`。

## 2. 建库导表

```bash
mysql -h127.0.0.1 -uroot -proot -e "CREATE DATABASE IF NOT EXISTS mini_spread CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
mysql -h127.0.0.1 -uroot -proot mini_spread < backend/data/schema.sql
```

表结构说明见 [backend/data/README.md](../backend/data/README.md)。

## 3. 构建公共模块（首次必做）

5 个后端服务都依赖 `minispread-common`（CdnUrlSigner / RedisConfig / 统一 logback）。**首次启动前、以及每次修改该模块后**，都要重新装进本地 Maven 仓库，否则服务编译失败或用到旧代码：

```bash
cd backend/minispread-common && mvn -s settings.xml install
```

## 4. 起后端服务

通用命令（`<service>` 替换为下表目录名）：

```bash
cd backend/<service>
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```

| 服务目录 | 端口 | 启动前必须先 export 的变量 |
|---|---|---|
| `user-service` | 8081 | `WECHAT_SECRET`（登录必需，缺失则登录失败） |
| `video-admin-service` | 8082 | `COS_SECRET_ID` / `COS_SECRET_KEY` / `COS_BUCKET` / `COS_CDN_DOMAIN`（上传必需）、`CDN_AUTH_KEY`（**空则启动失败**） |
| `video-recommend-service` | 8083 | `CDN_AUTH_KEY`（**空则启动失败**）、`RECOMMEND_VALID_CATES`（**空则拦截全部，推荐返回空列表**） |
| `log-service` | 8084 | 无（但需 RabbitMQ 已启动） |
| `job-service` | 8085 | 无（`web-application-type: none`，无 HTTP 接口） |

`CDN_AUTH_KEY` 在 admin 与 recommend 两处必须**填同一个值**，否则视频/封面播放 403。

其余配置 dev profile 已带默认值，开箱即用。各服务的详细前置条件见其目录下 README 的「本地开发（mvn 直跑）」节。

## 5. 起前端

### 管理后台

```bash
cd frontends/video-admin-web
npm install
npm run dev     # http://localhost:5173，/api 代理到 localhost:8082
npm run build   # tsc -b && vite build，产物在 dist/
npm run lint    # oxlint
```

`npm run dev` 的代理直连 video-admin-service (8082)，与后端 mvn 直跑模式正好对应。

### 微信小程序

无 npm 构建。用微信开发者工具直接打开 `frontends/wechat-app/` 目录。

- 后端地址硬编码在 `config.js` 的 `baseUrl`
- appid 须与 `.env` 中的 `WECHAT_APPID` 一致
- 本地联调需 hosts 指向 + 自签证书（自签证书命令见 [deploy/nginx/README.md](../deploy/nginx/README.md#ssl)）

## 6. 本地 vs 生产

| 维度 | 本地开发 | 生产（单机 / 多机） |
|---|---|---|
| 后端启动 | mvn 直跑（dev profile） | docker compose（prod profile） |
| Profile | `dev`：默认值齐全，开箱可启动 | `prod`：无默认值，全部强制环境变量 |
| MySQL / Redis | 本机 Homebrew，localhost，root/root 无密码 | apt 裸装，强密码；多机形态 3306/6379 仅服务机内网 IP 可访 |
| RabbitMQ | 本机 Homebrew（localhost:5672，guest/guest） | `deploy/rabbitmq` 单元（单机同机 / 多机第 10 台）；5672 仅 log-service 机内网 IP 可访 |
| COS | 开发 Bucket（凭证填 shell 环境变量） | 生产 Bucket |
| SSL | 自签名证书（`deploy/nginx/ssl/`，切勿提交） | 真实证书；推荐腾讯云 CDN 做 HTTPS 终止，源站只留 80 |
| 管理后台 | `npm run dev`（5173，代理 localhost:8082） | 独立容器（node 构建 → nginx 托管），8086，与 `/api/admin` 同源 |
| 端口 | 各端口直连宿主机（8081~8085） | 808X 绑 0.0.0.0；多机形态安全组仅放行入口机内网 IP；仅 Nginx 80/443 对外 |
| 域名 | hosts 指向 127.0.0.1 | 已备案域名，DNS 指向入口机公网 IP |
| JDK / Maven | 宿主机需系统 Maven（直跑与公共模块构建用） | 仅存在于 Docker 构建镜像内，宿主机不需要 |

## 7. 代码导览：改 X 去哪

| 我要改… | 去 |
|---|---|
| 推荐召回、去重、特征过滤 | `backend/video-recommend-service/`（召回策略在 `recall/`） |
| 召回池重建、计数聚合等定时任务 | `backend/job-service/`（`recall/` 与 `schedule/`） |
| 行为日志上报、攒批落库 | `backend/log-service/`（`mq/` 与 `redis/`） |
| 视频 CRUD、COS 直传、管理端登录 | `backend/video-admin-service/` |
| 微信登录、JWT 签发 | `backend/user-service/` |
| 管理后台页面 | `frontends/video-admin-web/src/` |
| 小程序 feed、分享 | `frontends/wechat-app/pages/index/` |
| 表结构 | `backend/data/schema.sql`（唯一 DDL 来源） |

## 8. 常见坑

- **Redis 配置前缀写错**：必须 `spring.redis.*`（Boot 2.7 语法）。写成 `spring.data.redis.*` 不会报错，会被静默忽略并回退连 localhost。
- **`CDN_AUTH_KEY` 为空**：video-admin-service 与 video-recommend-service **直接启动失败**，不是运行时报错。
- **`RECOMMEND_VALID_CATES` 为空**：推荐接口拦截全部候选，返回空列表且不报错（fail-closed 设计）。
- **改了 `minispread-common` 没重新 install**：服务仍在用旧 jar，表现为改动「不生效」。回到第 3 节重跑。
- **忘了 `-s settings.xml`**：走默认中央仓库，拉依赖极慢或超时。
- **小程序 appid 不一致**：`project.config.json` 的 appid 必须与 `.env` 的 `WECHAT_APPID` 相同，否则登录拿不到 openId。
- **推荐列表为空**：`video:popular` / `video:new` 由 job-service 定时重建，冷启动时为空属正常；另外新上传视频 `status=0`，需在管理后台手动发布。
