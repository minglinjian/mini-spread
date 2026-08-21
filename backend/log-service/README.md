# log-service — 日志服务 (:8084)

行为日志落库 + 曝光 ZSet 实时写入（只写 Redis 去重数据，不做任何计数/统计）。

## API（`/api/log/**` 不鉴权，仅解析身份）

三个端点通用契约：**不验签、不验过期**，仅从 `Authorization: Bearer <token>` 的 payload 解析身份（`sub`/`type`，`java.util.Base64` + Jackson，本服务不引入 jjwt、不需要密钥）。token 缺失或解析失败（非合法 base64url / 非 JSON / 缺 sub·type / type 非法）→ **不入库** + `log.warn`（含客户端 IP），HTTP 响应仍 200。

| 端点 | 说明 |
|---|---|
| `POST /api/log/action` | 行为上报：`action=login` → `t_login_log`；其余（exposure/play/click）→ `t_video_action_log`。`exposure` 额外实时写 Redis 曝光 ZSet |
| `POST /api/log/share` | 分享归因 → `t_share_log`（分享次数不再统计） |
| `POST /api/log/share-click` | 点击分享卡片归因 → `t_share_click_log`（卡片视频实际播放走正常 action 上报） |

- 身份写入：user 模式 `user_id=sub`、`visitor_id=''`；visitor 模式 `user_id=0`、`visitor_id=sub`
- 客户端真实 IP 服务端解析：`X-Forwarded-For` 首个 → `X-Real-IP` → `remoteAddr`（nginx 已配置透传）
- 全部 `@Async` 异步写入，不阻塞响应
- 曝光 ZSet 写入：先落库后写 Redis，Redis 失败不影响日志（仅告警降级）；身份解析失败则曝光 ZSet 也不写

## 数据（本服务独占管理 4 张表，DDL 见 [backend/data/schema.sql](../data/schema.sql)）

**`t_login_log`**：id / user_id / visitor_id（visitor 模式为 token sub，user 模式空串）/ ip / created_at；索引 `idx_user_time`

**`t_video_action_log`**：id / user_id / video_id / action（exposure/play/click；share 已废弃无生产者，保留兼容历史数据）/ visitor_id / ip / created_at；索引 `idx_video_action_time (video_id, action, created_at)`（供 job-service 聚合）

**`t_share_log`**：id / user_id / visitor_id（分享者）/ video_id / share_id / entry_source（预留）/ scene（微信原始场景值，预留）/ ip / created_at；索引 `idx_share_video_time`、`idx_share_share_id`

**`t_share_click_log`**：id / user_id / visitor_id（点击者）/ share_user / share_visitor（分享者，share_id 解析出）/ video_id（解析失败为 0）/ share_id（原始串原样保留）/ entry_source / scene / ip / created_at；索引 `idx_click_share_id`、`idx_click_video_time`

## 写入的 Redis Key

| Key | 说明 |
|---|---|
| `user:exposure:{userId}` / `visitor:exposure:{visitorId}` | 曝光去重 ZSet，score=秒级时间戳，容量 500，TTL 7 天（均可配：`mini-spread.log.exposure.max-size` / `ttl-seconds`） |

- 有 userId 写 user key，否则写 visitor key，只写一个
- 推荐服务只读此 key，用于 feed 去重

## 结构

```
util/TokenPayloadParser   # 解析 Bearer token payload 取 sub/type（不验签；失败返回 null → 不入库 + warn）
redis/ExposureRedis       # 曝光 ZSet 实时写入
config/ExposureProperties # 曝光 ZSet 容量/TTL 配置
controller/LogController / service/impl/LogServiceImpl（@Async 分流写 4 张表）
```

## 环境变量（.env，模板见 .env.example）

`MYSQL_*`（共享 MySQL）、`REDIS_*`（共享 Redis，写曝光 ZSet）。无鉴权相关变量。

## 运行

```bash
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run   # 本地直跑，端口 8084
```
