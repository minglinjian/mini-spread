# CLAUDE.md

mini-spread：面向生产上线的短视频信息流应用（C 端微信小程序 feed + B 端 PC 管理后台，5 个 Spring Boot 微服务）。

**项目全貌、架构与文档导航一律见 [README.md](README.md)。本文件只写「我该怎么工作」。**

## 导航：要做 X，先读 Y

| 我要… | 先读 |
|---|---|
| **跑任何命令**（启动、构建、测试、前端） | [docs/onboarding.md](docs/onboarding.md) —— 全库唯一命令来源 |
| 改接口、查端点与鉴权协议 | [docs/api.md](docs/api.md) |
| 改推荐 / 上报 / 召回等跨服务逻辑 | [docs/architecture.md](docs/architecture.md) |
| 改部署、Nginx、compose、环境变量 | [docs/deployment.md](docs/deployment.md) |
| 改某个服务的内部实现 | 该服务目录下的 `README.md` |

## 技术栈硬约束

- **Java 8 + Spring Boot 2.7.18**：只能用 `javax.*`（非 `jakarta.*`）；**不可用** var / records / text blocks。
- **Redis 配置前缀必须 `spring.redis.*`**（Boot 2.7 语法）。写成 `spring.data.redis.*` 不会报错，会被静默忽略并回退连 localhost。
- 前端 Node.js ≥ 20.19（Vite 8 要求）。
- 后端**无 mvnw wrapper**，用系统 Maven，命令须带 `-s settings.xml`（各服务目录下的阿里云镜像配置）。

## 工作方式

- **改动业务代码前，先分析根因并与用户确认后再动手。**
- 可以自行 commit，不必每次停下等指示。
- **一次任务若产生多个提交，任务完成后必须合并成一个**（`git reset --soft` 后重新 commit）。合并前先 `git fetch` 确认未推送；已推送则先征询用户。
- 与任务无关的既有未提交改动，不并入本次任务提交。
- **不要 `git push`**，推送由用户自己做。

## 密钥纪律

- **禁止读取或修改 `.env`**，只允许读写 `.env.example`。改动 `.env.example` 后提示用户自行同步 `.env`。
- 跨服务共享密钥各 `.env` 值必须一致：`USER_AUTH_SECRET`（user + recommend）、`CDN_AUTH_KEY`（admin + recommend）。
- `WECHAT_SECRET` 与 session_key 严禁落日志。
- 已 gitignore、永不提交：各单元 `.env`、`deploy/nginx/ssl/`、`backend/*/lib/`。

## 文档纪律

- 全库注释、文档、UI 文案、commit message 一律**中文**；commit 遵循 conventional commits（`feat:` / `fix:` / `refactor:` / `docs:`）。
- 改设计时同步更新上方导航表对应的那一篇；单个服务的实现细节改其 README。
- 过程性 spec / plan 写入 `docs/superpowers/{specs,plans}/`，按 `YYYY-MM-DD-<topic>.md` 归档。**该目录已 gitignore，不提交**（commit 本身即修改记录）。
- **只写当前状态。** 停用的东西不在代码与文档中保留说明，历史沿革查 `docs/superpowers/`。

## 测试现状

| 模块 | 状态 |
|---|---|
| minispread-common | CdnUrlSigner 有 JUnit 5 测试（全库首个） |
| log-service | 4 个纯逻辑测试类（mq / redis 包），共 21 个测试 |
| video-recommend-service | 2 个召回纯逻辑测试类（recall 包） |
| user / video-admin / job | **无测试**，Docker 构建保持 `-DskipTests` |

服务侧新增测试属于引入新实践，**先与用户确认**。
