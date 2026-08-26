# 架构设计与核心概念

mini-spread 后端为 5 个独立 Spring Boot 微服务，**服务间没有任何 HTTP 调用**。本文说明这样拆分的原因、服务之间靠什么咬合、以及哪些约束不能被改动破坏。

服务拓扑图与技术选型见 [README.md](../README.md)；逐服务实现细节见各服务目录下的 README。

## 拆分原则

5 个服务各自独立启动，互不依赖。唯一的协调通道是**共享 MySQL（各服务各管各表）+ 共享 Redis（约定 key）**，外加一条 RabbitMQ 队列（log-service 独占）。任何服务挂掉都不会因调用链断裂而拖垮其他服务。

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
- 共享表归属见 [README.md](../README.md#服务地图)「拥有数据表」列；DDL 唯一来源为 [backend/data/schema.sql](../backend/data/schema.sql)。
- 认证链：user-service 签发 JWT（`USER_AUTH_SECRET`）→ recommend 验签（同密钥）→ log-service 不验签仅解析 payload；管理端另用 `ADMIN_AUTH_SECRET`。

## 两条核心数据流

**C 端**：小程序 `wx.login` → user-service 调微信 `jscode2session` → 落 `t_user`；推荐 feed 召回**只读 Redis**（多路策略按配置合并：`video:new` + `video:popular`），特征过滤读 `video:feature:{id}`（cate 白名单 `valid-cates`，fail-closed），MySQL 只做补全；行为上报 log-service 入 RabbitMQ 队列 → 消费端攒批（500 条/2 秒）落库 + 曝光 ZSet 批量写 → job-service 每 5 分钟聚合 → `t_video_stat` → 各召回模块独立调度重建召回池。

**B 端**：JWT 登录 → `prepare-upload` 拿 COS 预签名 PUT URL（10 分钟有效）→ 浏览器直传 COS → `save` 写 `t_video_info`（status=0 未上架，人工审核后手动发布）。

## 业务不变量

这些约束一旦破坏就会引发线上问题，改动相关代码前务必确认。

- **推荐接口 `page` 参数不参与分页切片。** feed 语义靠 exposure / history 去重实现，`page` 仅回显并记录会话请求次数，为后续内容打散 / 多样性策略预留 —— **不要当作「无用参数」清理掉**。
- **`t_video_info.status`**：`1` 已发布 / `0` 未上架。上传默认写 `0`，人工审核后手动发布；下架即置 `0`。
- **动作枚举**：`exposure` / `play` / `click`（另有 `login` 用于登录日志表 `t_login_log`）。
- **visitorId 由后端生成**：SecureRandom 拒绝采样，BASE62，默认 12 位，作为 visitor token 的 `sub`。客户端 Storage 只存 token，身份按需从 payload 解码。
- **管理后台批量上传 CSV**：UTF-8 编码、逗号分隔、无表头、6 列（标题, 分类, 关键词, 标签, 封面, 视频）。COS 上传成功后才写库，失败时清理已上传对象（防孤儿文件）。`cate` 为分类 ID，离线映射，后端不做校验。
- **文件大小限制**：视频 ≤ 100MB、封面 ≤ 5MB（Nginx `client_max_body_size 100m` 是硬闸门）。
- **小程序请求统一走 `utils/api.js`**：自动附带 Bearer token，遇 401 静默重登后重试一次。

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

## 附录：TKE 集群化评估（备查，未启用）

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

