# Repository Guidelines

## 项目结构与模块组织

项目全貌、架构与服务地图见 [README.md](README.md)。`backend/` 包含 5 个独立 Spring Boot 服务及共享模块 `minispread-common`；Java 源码与测试分别位于各模块的 `src/main/`、`src/test/`。`backend/data/schema.sql` 是唯一 DDL 来源。`frontends/video-admin-web/` 是 React + TypeScript 管理后台，`frontends/wechat-app/` 是无 npm 构建的原生微信小程序。部署配置位于 `deploy/`，通用脚本位于 `scripts/`，专题文档位于 `docs/`。

## 构建、测试与本地开发

构建、测试和启动命令统一以 [docs/onboarding.md](docs/onboarding.md) 为准。常用命令：

- `cd backend/minispread-common && mvn -s settings.xml install`：首次运行或修改共享模块后安装公共 JAR。
- `cd backend/<service> && SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run`：启动单个后端服务。
- `mvn -s settings.xml test`：在目标后端模块中运行测试。
- `cd frontends/video-admin-web && npm install && npm run dev`：启动管理后台开发服务器。
- `npm run build` / `npm run lint`：执行 TypeScript/Vite 构建或 oxlint 检查。

Node.js 必须不低于 20.19；后端使用系统 Maven，无 `mvnw`。

## 编码风格与命名约定

后端固定 Java 8、Spring Boot 2.7.18：使用 4 空格缩进、`javax.*`，禁止 `var`、record 和文本块。Java 类型用 PascalCase，方法与变量用 camelCase，包名全小写。React 组件与文件用 PascalCase，函数和工具文件用 camelCase；TypeScript 使用 2 空格、单引号和分号。注释、文档及 UI 文案统一使用中文。Redis 配置必须使用 `spring.redis.*`。

## 测试指南

现有后端测试使用 JUnit 5，文件命名为 `*Test.java` 并镜像生产代码包结构。重点测试纯逻辑、边界条件、超时与失败路径。当前测试集中在 `minispread-common`、`log-service` 和 `video-recommend-service`；为其他服务引入测试实践前先确认范围。前端暂无自动化测试，提交前至少运行 `npm run lint` 与 `npm run build`。

## 提交与 Pull Request

提交信息使用中文 Conventional Commits，如 `feat: 推荐召回并发化`、`fix: 修正 nginx 反代端口`、`docs: 更新部署说明`。每个提交聚焦单一变更，勿混入无关工作区修改；不要推送远端。PR 应说明动机、影响模块、验证命令与配置变更，关联 issue；涉及管理界面时附截图，涉及接口或部署时同步更新对应 `docs/` 文档。

## 安全与配置

禁止读取、修改或提交 `.env`；仅维护 `.env.example`，并提醒使用者手动同步。不得记录 `WECHAT_SECRET`、session key 或其他凭据。共享的 `USER_AUTH_SECRET`、`CDN_AUTH_KEY` 在对应服务间必须保持一致；SSL 文件和 `backend/*/lib/` 不得提交。
