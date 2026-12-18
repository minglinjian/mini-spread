# mini-spread

面向生产上线的短视频信息流应用。C 端为微信小程序（全屏滑动 feed），B 端为 PC Web 视频管理后台。

<p align="center">
  <a href="docs/images/admin.webp"><img src="docs/images/admin.webp" width="76%" alt="PC 视频管理后台的全部视频列表"></a>
  &emsp;
  <a href="docs/images/feed.webp"><img src="docs/images/feed.webp" width="15.76%" alt="iPhone 上的微信小程序全屏短视频信息流"></a>
</p>

后端为 5 个独立 Spring Boot 微服务，**服务间没有任何 HTTP 调用**，全部通过共享 MySQL（各服务各管各表）+ 共享 Redis（约定 key）协调。视频与封面存腾讯云 COS（私有 Bucket + CDN 回源鉴权），客户端经预签名 URL 直传，**文件永不经过 CVM**。

## 文档导航

| 我想… | 看这里 |
|---|---|
| 把项目跑起来、查任何命令 | [docs/onboarding.md](docs/onboarding.md) |
| 对接接口、查端点与鉴权协议 | [docs/api.md](docs/api.md) |
| 理解为什么这么拆、服务间怎么协调 | [docs/architecture.md](docs/architecture.md) |
| 上线部署与运维 | [docs/deployment.md](docs/deployment.md) |
| 某个服务的实现细节 | 下方[服务地图](#服务地图)的「文档」列 |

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

## 架构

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

上图是**逻辑拓扑**，与机器台数无关：8 个部署单元可以全落在 1 台机器，也可以一单元一台分散到 10 台（见 [docs/deployment.md](docs/deployment.md)）。单元是否同机只影响 `.env` 里的 IP 填法，代码与配置结构完全不变。

## 服务地图

| 服务 | 端口 | 职责 | 拥有数据表 | 文档 |
|---|---|---|---|---|
| 用户服务 | 8081 | 微信登录（code → jscode2session），签发 user/visitor 双模式 JWT | `t_user` | [backend/user-service/README.md](backend/user-service/README.md) |
| 视频管理服务 | 8082 | 视频 CRUD/上下架、COS 预签名直传、批量上传、管理端 JWT 认证 | `t_video_info` | [backend/video-admin-service/README.md](backend/video-admin-service/README.md) |
| 视频推荐服务 | 8083 | 推荐 feed（召回只读 Redis + 特征过滤 + MySQL 补全）、曝光/下发去重、CDN 签名下发 | —（只读 t_video_info/t_video_stat） | [backend/video-recommend-service/README.md](backend/video-recommend-service/README.md) |
| 日志服务 | 8084 | 行为/分享/点击日志接收入队 + 攒批消费批量落库，曝光 ZSet 批量写 | `t_login_log` `t_video_action_log` `t_share_log` `t_share_click_log` | [backend/log-service/README.md](backend/log-service/README.md) |
| 定时任务服务 | 8085 | 无 HTTP：定时聚合计数（与召回解耦）+ 召回缓存模块化重建（热门/新视频，独立调度、配置块删留启停）+ 特征缓存 | `t_video_stat` | [backend/job-service/README.md](backend/job-service/README.md) |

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
| `docs/` | 四篇专题文档：architecture / api / deployment / onboarding |
| `docs/superpowers/` | 过程性 spec/plan 归档 |

## 开始

- **本地跑起来** → [docs/onboarding.md](docs/onboarding.md)
- **部署上线** → [docs/deployment.md](docs/deployment.md)
