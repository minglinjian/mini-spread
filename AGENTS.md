# Agent 操作规范

本文件是本仓库所有 Agent 的唯一操作规范来源；其他 Agent 配置文件只引用本文件，不重复维护规则。

mini-spread 是面向生产上线的短视频信息流应用，包含 C 端微信小程序和 B 端 PC 管理后台。项目全貌、架构与文档导航见 [README.md](README.md)。

## 任务导航

| 我要… | 先读 |
|---|---|
| 运行启动、构建、测试或前端命令 | [docs/onboarding.md](docs/onboarding.md) |
| 改接口、查端点与鉴权协议 | [docs/api.md](docs/api.md) |
| 改推荐、上报、召回等跨服务逻辑 | [docs/architecture.md](docs/architecture.md) |
| 改部署、Nginx、Compose、环境变量 | [docs/deployment.md](docs/deployment.md) |
| 改某个服务的内部实现 | 该服务目录下的 `README.md` |

## 项目结构与模块组织

项目全貌、架构与服务地图见 [README.md](README.md)。`backend/` 包含 5 个独立 Spring Boot 服务及共享模块 `minispread-common`；Java 源码与测试分别位于各模块的 `src/main/`、`src/test/`。`backend/data/schema.sql` 是唯一 DDL 来源。`frontends/video-admin-web/` 是 React + TypeScript 管理后台，`frontends/wechat-app/` 是无 npm 构建的原生微信小程序。部署配置位于 `deploy/`，通用脚本位于 `scripts/`，专题文档位于 `docs/`。

## 构建、测试与本地开发

构建、测试和启动命令统一以 [docs/onboarding.md](docs/onboarding.md) 为唯一来源，不在本文件重复维护。首次运行或修改共享模块后，须先将 `minispread-common` 安装到本地 Maven 仓库。

Node.js 必须不低于 20.19（Vite 8 要求）；后端使用系统 Maven，无 `mvnw`，命令必须带 `-s settings.xml`，使用各模块的阿里云镜像配置。

## 编码风格与命名约定

后端固定 Java 8、Spring Boot 2.7.18：使用 4 空格缩进、`javax.*`，禁止 `var`、record 和文本块。Java 类型用 PascalCase，方法与变量用 camelCase，包名全小写。React 组件与文件用 PascalCase，函数和工具文件用 camelCase；TypeScript 使用 2 空格、单引号和分号。注释、文档及 UI 文案统一使用中文。Redis 配置必须使用 `spring.redis.*`；`spring.data.redis.*` 不适用于 Boot 2.7，会被静默忽略并回退连接 localhost。

## 工作方式

- 改动业务代码前，先分析根因并与用户确认后再动手。
- 可以自行 commit，不必每次停下等指示。
- 一次任务若产生多个提交，任务完成后必须合并成一个（`git reset --soft` 后重新 commit）。合并前先 `git fetch` 确认未推送；已推送则先征询用户。
- 与任务无关的既有未提交改动，不并入本次任务提交。
- 不要 `git push`，推送由用户自己做。

## 测试指南

现有后端测试使用 JUnit 5，文件命名为 `*Test.java` 并镜像生产代码包结构。重点测试纯逻辑、边界条件、超时与失败路径。当前测试集中在 `minispread-common`、`log-service` 和 `video-recommend-service`；为其他服务引入测试实践前先确认范围。服务侧新增测试属于引入新实践，先与用户确认。前端暂无自动化测试，提交前至少执行管理后台 lint 与 build，命令见 [docs/onboarding.md](docs/onboarding.md)。

| 模块 | 测试现状 |
|---|---|
| minispread-common | CdnUrlSigner 有 JUnit 5 测试 |
| log-service | 4 个纯逻辑测试类（mq / redis 包），共 21 个测试 |
| video-recommend-service | 2 个召回纯逻辑测试类（recall 包） |
| user / video-admin / job | 无测试，Docker 构建保持 `-DskipTests` |

## 提交与 Pull Request

提交信息使用中文 Conventional Commits，如 `feat: 推荐召回并发化`、`fix: 修正 nginx 反代端口`、`docs: 更新部署说明`。每个提交聚焦单一变更，勿混入无关工作区修改；不要推送远端。PR 应说明动机、影响模块、验证命令与配置变更，关联 issue；涉及管理界面时附截图，涉及接口或部署时同步更新对应 `docs/` 文档。

## 文档纪律

- 改设计时同步更新任务导航中对应的专题文档；单个服务的实现细节更新该服务的 README。
- 过程性 spec / plan 写入 `docs/superpowers/{specs,plans}/`，按 `YYYY-MM-DD-<topic>.md` 归档。该目录已 gitignore，不提交，commit 本身即修改记录。
- 只写当前状态。停用的东西不在代码与文档中保留说明，历史沿革查 `docs/superpowers/`。
- Agent 操作规范只在本文件维护，其他入口统一引用本文件。

## 安全与配置

禁止读取、修改或提交 `.env`；仅维护 `.env.example`，并提醒使用者手动同步。不得记录 `WECHAT_SECRET`、session key 或其他凭据。跨服务共享密钥必须保持一致：`USER_AUTH_SECRET` 对应 user + recommend，`CDN_AUTH_KEY` 对应 admin + recommend。各部署单元的 `.env`、`deploy/nginx/ssl/` 和 `backend/*/lib/` 已 gitignore，不得提交。
