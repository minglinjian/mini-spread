# log-service — 日志服务 (:8084)

行为日志接收入队 + 攒批批量落库 + 曝光 ZSet 批量写（只写 Redis 去重数据，不做任何计数/统计）。

## API（`/api/log/**` 不鉴权，仅解析身份）

> 跨服务协议（响应 envelope、鉴权、错误码、限流）与 14 端点总表见 [docs/api.md](../../docs/api.md)。本节只写本服务端点的细节。

三个端点通用契约：**不验签、不验过期**，仅从 `Authorization: Bearer <token>` 的 payload 解析身份（`sub`/`type`，`java.util.Base64` + Jackson，本服务不引入 jjwt、不需要密钥）。token 缺失或解析失败（非合法 base64url / 非 JSON / 缺 sub·type / type 非法）→ **不入队** + `log.warn`（含客户端 IP），HTTP 响应仍 200。

| 端点 | 说明 |
|---|---|
| `POST /api/log/action` | 行为上报：`action=login` → `t_login_log`；其余（exposure/play/click）→ `t_video_action_log`。`exposure` 消息额外写 Redis 曝光 ZSet（消费端批量写） |
| `POST /api/log/share` | 分享归因 → `t_share_log`（分享次数不再统计） |
| `POST /api/log/share-click` | 点击分享卡片归因 → `t_share_click_log`（卡片视频实际播放走正常 action 上报） |

- **数据不直写库**：接收链路只做「身份解析 + 构造消息 + 入队」，`@Async` 异步 send 后立即返回 200；落库与曝光 ZSet 写入全在消费端（攒批）
- 身份写入：user 模式 `user_id=sub`、`visitor_id=''`；visitor 模式 `user_id=0`、`visitor_id=sub`（入队前完成）
- 客户端真实 IP 服务端解析：`X-Forwarded-For` 首个 → `X-Real-IP` → `remoteAddr`（nginx 已配置透传）
- 曝光 ZSet 写入：消费端落库成功后写 Redis，Redis 失败仅告警降级、不影响整批 ACK；身份解析失败的消息不入队，曝光 ZSet 自然不写

## 消息链路（RabbitMQ）

- 队列 `log.report`：durable，走 default exchange（routing key = 队列名），由 log-service 启动时自动声明（幂等，连接重连后重新声明）；生产与消费都在本服务一个进程内，不拆新微服务
- 消息 JSON（`LogMessage`，Jackson 序列化，`ts` = **上报时间**毫秒，落库 `created_at` 用它，消费延迟不影响时间准确性）：

```json
{"type":"action","userId":123,"visitorId":"","videoId":456,"action":"exposure",
 "shareId":null,"shareUser":0,"shareVisitor":"","entrySource":"","scene":0,"ip":"1.2.3.4","ts":1755012345000}
```

- `type` 三取值分流：`action`（组内再按 `action` 分 `login` → `t_login_log`、其余 → `t_video_action_log`）/ `share` → `t_share_log` / `share-click` → `t_share_click_log`
- **攒批双触发**：Spring AMQP batch listener（容器工厂 Java 侧配置），满 `MQ_BATCH_SIZE`（默认 500）条或 `MQ_BATCH_TIMEOUT_MS`（默认 2000 毫秒）超时即交付一批；注意 Boot 2.7 无 yml `batch-timeout` 属性（写 `spring.rabbitmq.listener.simple.batch-timeout` 会被静默忽略），攒批配置必须走 `mini-spread.log.batch-*`（即 `MQ_BATCH_SIZE` / `MQ_BATCH_TIMEOUT_MS`）
- **ACK 时机**：listener 正常返回 = 整批 ACK；`@Transactional` 整批落库，失败全回滚
- **重试与丢弃**：produce / consume 各重试 1 次（`LOG_RETRY_TIMES`，共 2 次尝试）→ 仍失败 `log.error`（含消息内容）丢弃；produce 失败 HTTP 仍 200，consume 失败不 requeue、不积压。语义：**日志允许少量丢失**，可观测性靠 error 日志；不做 DLQ、不做幂等去重
- **迁移预案**：可迁腾讯云 TDMQ RabbitMQ 版（兼容 AMQP 协议），换 `spring.rabbitmq.*` 地址与账号即可，`LogMessageProducer` 接口隔离、业务代码零改动

## 数据（本服务独占管理 4 张表，DDL 见 [backend/data/schema.sql](../data/schema.sql)）

**`t_login_log`**：id / user_id / visitor_id（visitor 模式为 token sub，user 模式空串）/ ip / created_at；索引 `idx_user_time`

**`t_video_action_log`**：id / user_id / video_id / action（exposure/play/click）/ visitor_id / ip / created_at；索引 `idx_video_action_time (video_id, action, created_at)`（供 job-service 聚合）

**`t_share_log`**：id / user_id / visitor_id（分享者）/ video_id / share_id / entry_source（预留）/ scene（微信原始场景值，预留）/ ip / created_at；索引 `idx_share_video_time`、`idx_share_share_id`

**`t_share_click_log`**：id / user_id / visitor_id（点击者）/ share_user / share_visitor（分享者，share_id 解析出）/ video_id（解析失败为 0）/ share_id（原始串原样保留）/ entry_source / scene / ip / created_at；索引 `idx_click_share_id`、`idx_click_video_time`

## 写入的 Redis Key

| Key | 说明 |
|---|---|
| `user:exposure:{userId}` / `visitor:exposure:{visitorId}` | 曝光去重 ZSet，score=秒级时间戳，容量 500，TTL 7 天（均可配：`mini-spread.log.exposure.max-size` / `ttl-seconds`） |

- **消费端批量写入**：批内 `type=action & action=exposure` 的消息按 key 聚合，Lettuce pipeline 批量 ZADD/EXPIRE（每 key 一次往返），最长 ~2 秒延迟；Redis 失败仅告警降级、不影响 ACK
- 有 userId 写 user key，否则写 visitor key，只写一个
- 推荐服务只读此 key，用于 feed 去重

## 结构

```
util/TokenPayloadParser   # 解析 Bearer token payload 取 sub/type（不验签；失败返回 null → 不入队 + warn）
mq/LogMessage             # 上报消息 JSON 模型（Jackson 序列化，ts=上报时间）
mq/LogMessageFactory      # 请求 → LogMessage（身份解析/字段兜底在入队前完成）
mq/LogMessageProducer     # 发送接口（接口抽象，迁腾讯云 MQ 零改动）
mq/RabbitMqLogProducer    # prod 实现：RabbitTemplate + Jackson2JsonMessageConverter
mq/MqConfig               # 队列 log.report 声明 + 攒批容器工厂（500 条/2 秒）+ converter 白名单
mq/LogBatchConsumer       # batch listener：攒批消费 + 重试/丢弃语义（正常返回=整批 ACK）
mq/BatchLogWriter         # 按 type 分组批量落库 4 张表（@Transactional）+ 曝光 ZSet pipeline 写
mq/LogMessageGrouper      # 批内消息按 type 分组
mq/LogMqProperties        # 攒批条数/超时/重试配置（MQ_BATCH_SIZE / MQ_BATCH_TIMEOUT_MS / LOG_RETRY_TIMES）
redis/ExposureRedis       # 曝光 ZSet 写入（消费端 pipeline 批量调用）
config/ExposureProperties # 曝光 ZSet 容量/TTL 配置
controller/LogController / service/impl/LogServiceImpl（@Async 入队，不再直接写库）
```

## 环境变量（.env，模板见 .env.example）

`MYSQL_*`（共享 MySQL）、`REDIS_*`（共享 Redis，写曝光 ZSet）、`MQ_*`（RabbitMQ，见下）。无鉴权相关变量。

| 变量 | 单机部署 | 多机部署 |
|---|---|---|
| `MQ_HOST` | **本机内网 IP**（容器内 127.0.0.1 够不到宿主机，同 MySQL/Redis 的坑） | RabbitMQ 机（第 10 台）内网 IP |
| `MQ_PORT` | 5672 | 同左 |
| `MQ_USERNAME` / `MQ_PASSWORD` | 与 `deploy/rabbitmq` 单元 `.env` 一致 | 同左 |
| `MQ_VHOST` | `/` | `/` |
| `MQ_BATCH_SIZE` / `MQ_BATCH_TIMEOUT_MS` | 可选，默认 500 条 / 2000 毫秒 | 同左 |
| `LOG_RETRY_TIMES` | 可选，默认 1（produce/consume 共用） | 同左 |

## 部署

### 本地开发（mvn 直跑）

前置：本地 MySQL 8 / Redis 7（dev profile 默认 localhost root/root 无密码）、本地 RabbitMQ（`brew install rabbitmq && brew services start rabbitmq`，dev profile 默认 localhost:5672 guest/guest）、已导入 [backend/data/schema.sql](../data/schema.sql)、已构建 minispread-common 进本地 Maven 仓库（见 [backend/minispread-common/README.md](../minispread-common/README.md)）。

```bash
cd backend/log-service
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run   # 端口 8084
```

### Docker 部署（prod）

单机部署（与其他单元同机）与多机部署（独占一台 CVM）**共用本节步骤**，差异只在第 4 步 `.env` 的 IP 填法。整体部署顺序与前置环境见 [docs/deployment.md](../../docs/deployment.md) 第 2 章。**先部署 `deploy/rabbitmq` 单元**（见其 README）再起本单元（log-service 有重试+丢弃兜底，MQ 未就绪不会挂，但正常顺序先 MQ）。

```bash
# 1. 装 Docker + 安全组（22 仅运维 IP；8084 仅 nginx 机内网 IP。单机部署时本单元无需额外放行）
# 2. clone 仓库
git clone <仓库地址> /opt/mini-spread
# 3. 准备公共 jar（二选一，见 backend/minispread-common/README.md）
#    a. 本机构建: cd /opt/mini-spread && bash scripts/sync-common.sh
#    b. 开发机 scp（开发机先跑过 sync-common.sh 才有 lib/）:
#       scp backend/log-service/lib/minispread-common-* \
#           <本机>:/opt/mini-spread/backend/log-service/lib/
# 4. 填 .env（见下方说明）
cd /opt/mini-spread/backend/log-service
cp .env.example .env && vi .env
# 5. 启动
docker compose -p mini-spread-log up -d --build
```

第 4 步 `.env` 关键项（本服务无鉴权/业务密钥）：

| 变量 | 单机部署 | 多机部署 |
|---|---|---|
| `MYSQL_HOST` / `REDIS_HOST` | 均填**本机内网 IP**（容器内 127.0.0.1 指向容器自己，够不到宿主机） | 分别填 MySQL 机 / Redis 机内网 IP |
| `MQ_HOST` | **本机内网 IP**（同左的坑） | RabbitMQ 机（第 10 台）内网 IP |
| `MQ_USERNAME` / `MQ_PASSWORD` | 与 `deploy/rabbitmq` 单元 `.env` 一致 | 同左 |

### 更新重启

```bash
cd /opt/mini-spread && git pull                      # 拉代码
bash scripts/sync-common.sh                          # 重跑（幂等；lib/ 不进 git，不会随 pull 更新）
cd backend/log-service
docker compose -p mini-spread-log up -d --build      # 重建镜像并重启
docker compose -p mini-spread-log restart            # 仅重启（不动镜像）
```

### 日志/状态

```bash
docker compose -p mini-spread-log ps                 # 容器状态
docker compose -p mini-spread-log logs -f            # 跟随日志
docker logs mini-spread-log --tail 100               # 最近 100 行
```
