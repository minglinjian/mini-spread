# video-recommend-service — 视频推荐服务 (:8083)

小程序推荐 feed：召回**只读 Redis**，MySQL 只做补全；下发 CDN URL 带 TypeD 鉴权签名。

## API

> 跨服务协议（响应 envelope、鉴权、错误码、限流）与 14 端点总表见 [docs/api.md](../../docs/api.md)。本节只写本服务端点的细节。

### GET /api/video/recommend?page=1&size=4（核心接口）

参数：

- `page` — 本次会话第几次请求（客户端每次加载 +1）；不参与切片，仅记录会话请求次数，为后续内容打散/多样性策略预留
- `size` — 每次下发条数（feed 语义）
- `shareId` — 分享ID（可选）：仅记录与回显，不参与召回/过滤，为后续策略预留

**鉴权**：`/api/video/**` 全部由 `AuthInterceptor` 校验 token（缺/非 Bearer/验签失败/过期/type 非法 → HTTP 401）。身份（`authUserId`/`authVisitorId`/`authType`）由拦截器从 token 解析注入 request attribute，**Controller 不接收明文身份参数**。`USER_AUTH_SECRET` 与 user-service 共用（与管理端密钥相互独立）。

**限流**：`/api/video/**` 全部由 `RateLimitInterceptor` 两级限速（鉴权之后执行）：全局 QPS（`rl:video:global`）+ 按身份 QPS（`rl:video:user:{userId}` / `rl:video:visitor:{visitorId}`，固定窗口 1 秒 INCR，Lua 原子）。超限 → HTTP 200 + `{"code":429,"message":"请求过于频繁，请稍后再试"}`（小程序走错误分支，不触发重登）；Redis 计数失败 fail-open 放行。阈值配置见「配置」节。

响应：

```json
{ "code": 200, "data": {
    "list": [{ "id": 1, "title": "视频标题",
               "coverUrl": "https://cdn.example.com/covers/1.jpg?sign=...&t=...",
               "videoUrl": "https://cdn.example.com/videos/1.mp4?sign=...&t=...",
               "duration": 30, "playCount": 1000 }],
    "page": 1, "size": 4, "hasMore": true } }
```

**三步流水线：**

```
步骤① 召回（只读 Redis，禁止读 MySQL）
  a. RecallManager 按配置启用的召回策略（new: ZREVRANGE video:new 优先 + popular: ZREVRANGE video:popular）
     **并发**执行（共用 recommend- 线程池，整体预算 recall.timeout-ms），再回到调用线程按配置顺序串行合并去重
     —— 单路超时/异常降级跳过，输出顺序仍由配置顺序决定
  b. 并发读取去重 ZSet（user/visitor × exposure/history，整体预算 history-timeout-ms）→ 合并为 history 集合
     —— 单份超时/异常按空集处理（可能重复下发该份已看过的视频）
  c. 用 history 过滤候选（曝光过/下发过的不再出）
步骤①.5 特征过滤（只读 Redis）
  d. 分批 MGET video:feature:{id}（feature-batch-size 分批）
  e. 保留 cate ∈ valid-cates 的候选；key 缺失/解析失败/读失败 → 淘汰（fail-closed）
     valid-cates 为空 = 拦截全部（配置必填）
  f. 取前 2*size 个（余量：特征缓存最迟 10 分钟陈旧，下架视频靠步骤② MySQL status=1 拦截）
步骤② 补全（读 MySQL）
  g. SELECT v.*, COALESCE(s.play_count,0) FROM t_video_info v LEFT JOIN t_video_stat s ON v.id=s.id
     WHERE v.status=1 AND v.id IN (2*size 个候选)
  h. Java 侧按召回顺序重排（SQL IN 不保序），取前 size 个
  i. CdnUrlSigner 拼 CDN URL（TypeD 签名）→ VideoVO
  j. ZADD user:history:{userId}（无 userId 用 visitor:history:{visitorId}，只写一个 key）
     —— 只写最终下发的 id；容量裁剪 200 + TTL 续期 1800s（均可配）
```

`hasMore` = 本页填满 size 且特征过滤后剩余数 > size（未填满返回 false，防客户端死循环翻页）。

### GET /api/video/info?videoId=1（分享卡片进入）

返回单个已发布视频（与推荐列表条目同构）；不存在或已下架 → code 404（HTTP 200 + 非 200 code）。同样要求有效 token。

## 读写数据

| Redis Key | 读写 | 说明 |
|---|---|---|
| `video:popular` | 读 | 热门 ZSet（job-service PopularRecallJob 独立调度重建，默认 30 天窗口 top100） |
| `video:new` | 读 | 新视频 ZSet，score=修改时间毫秒（job-service NewRecallJob 独立调度重建，默认 7 天窗口 top200） |
| `video:feature:{videoId}` | 读 | 特征 JSON `{"cate":..,"keyword":..}`（job-service 写入，TTL 7 天） |
| `user/visitor:exposure:{id}` | 读 | 曝光去重 ZSet（log-service 实时写入，容量 500，TTL 7 天） |
| `user/visitor:history:{id}` | 写 | 下发去重 ZSet（容量 200，TTL 30 分钟） |
| `rl:video:global` | 读+写（自用） | 全局限流计数（固定窗口 1 秒，TTL 即窗口） |
| `rl:video:user:{userId}` / `rl:video:visitor:{visitorId}` | 读+写（自用） | 按身份限流计数（固定窗口 1 秒，TTL 即窗口） |

- 有 userId 用 `user:` key，否则用 `visitor:` key，只写/只认一个（身份来自 token）
- 每份去重数据读取失败/超时独立降级为空集（不阻塞推荐，可能重复下发该份已看过的视频）
- MySQL 只读 `t_video_info` + `t_video_stat`（均非本服务管理）

## 配置（application.yml）

```yaml
mini-spread:
  recommend:
    history-max-size: 200      # 下发记录 ZSet 容量
    history-ttl-seconds: 1800  # 下发记录 TTL（30 分钟）
    history-timeout-ms: 300    # 去重数据并发读取整体超时（毫秒），超时的那份按空集处理
    valid-cates: ${RECOMMEND_VALID_CATES:}  # 分类白名单，空 = 拦截全部（fail-closed）
    feature-batch-size: 100    # 特征缓存 MGET 分批大小
    recall:
      timeout-ms: 400          # 多路召回并发执行整体超时（毫秒），超时的那路降级跳过
      strategies:
        - name: new             # 新内容召回（放 popular 前 = 新内容优先曝光）
          size: 50
        - name: popular         # 策略名 = RecallStrategy.name()
          size: 100             # 该策略召回数量
  rate-limit:
    enabled: true              # 限流总开关
    global-qps: 1000           # /api/video/** 全局每秒上限（<= 0 = 不限）
    user-qps: 10               # 登录用户每秒配额（<= 0 = 不限）
    visitor-qps: 10            # 游客每秒配额（<= 0 = 不限）
```

`enabled` 在 prod 不设环境变量（代码默认 true，仅用于紧急停用）。

召回策略可扩展：实现 `RecallStrategy` 接口（name + recall(size)，只读 Redis）+ 配置启用即可，`RecallManager` 自动收集所有策略 Bean。

召回与去重读取共用一个受控线程池（`concurrent/RecommendExecutorConfig`，core 8 / max 32 / queue 64，AbortPolicy）——排队等待计入超时预算，池满时新任务被拒即降级（召回那路跳过 / 去重那份按空集）。

## 结构

```
config/AuthInterceptor   # 校验 /api/video/**，解析 sub/type 注入 request attribute
config/JwtUtil           # 验签解析（jjwt 0.12；ExpiredJwtException → 401）
config/AuthProperties    # mini-spread.auth.secret（与 user-service 共用同一密钥）
config/RecallProperties  # 召回/去重读取配置（含并发整体超时 timeout-ms）
config/RateLimitInterceptor  # 限流拦截器（鉴权后）：全局+按身份两级固定窗口计数，超限 429
config/RateLimitProperties   # 限流配置（mini-spread.rate-limit.*）
concurrent/RecommendExecutorConfig  # 推荐链路共用的有界线程池（召回 + 去重读取）
concurrent/DeadlineTaskRunner       # 并发提交 + 整体 deadline 收割，单任务失败降级为 null
cache/VideoCache         # 特征缓存分批 MGET / 去重 ZSet 单份读取
cache/HistoryLoader      # 去重数据并发加载合并（user/visitor × exposure/history）
recall/                  # RecallStrategy 接口 + ZSetRecallStrategy 基类
                         #   + PopularRecallStrategy / NewRecallStrategy + RecallManager
controller/RecommendController / service/RecommendServiceImpl
```

## 环境变量（.env，模板见 .env.example）

| 变量 | 说明 |
|---|---|
| `USER_AUTH_SECRET` | 小程序 JWT 验签密钥，**必须与 user-service 完全一致** |
| `CDN_AUTH_KEY` | CDN TypeD 鉴权密钥，**必须与 video-admin-service 一致**，空则启动失败 |
| `RECOMMEND_VALID_CATES` | 分类白名单（逗号分隔），空 = 拦截全部返回空列表 |
| `RECOMMEND_RATE_LIMIT_GLOBAL_QPS` | 全局限速阈值（每秒），`<= 0` 不限；prod 缺失则启动失败 |
| `RECOMMEND_RATE_LIMIT_USER_QPS` / `RECOMMEND_RATE_LIMIT_VISITOR_QPS` | 按身份限速阈值（每秒），`<= 0` 不限；prod 缺失则启动失败 |
| `COS_CDN_DOMAIN` / `MYSQL_*` / `REDIS_*` | CDN 域名 / 共享 MySQL / 共享 Redis |

## 部署

### 本地开发（mvn 直跑）

前置：本地 MySQL 8 / Redis 7（dev profile 默认 localhost root/root 无密码）、已导入 [backend/data/schema.sql](../data/schema.sql)、已构建 minispread-common 进本地 Maven 仓库（见 [backend/minispread-common/README.md](../minispread-common/README.md)）；`CDN_AUTH_KEY` / `RECOMMEND_VALID_CATES` 需先在 shell 中导出。

```bash
cd backend/video-recommend-service
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run   # 端口 8083
```

### Docker 部署（prod）

单机部署（与其他单元同机）与多机部署（独占一台 CVM）**共用本节步骤**，差异只在第 4 步 `.env` 的 IP 填法。整体部署顺序与前置环境见 [docs/deployment.md](../../docs/deployment.md) 第 2 章。

```bash
# 1. 装 Docker + 安全组（22 仅运维 IP；8083 仅 nginx 机内网 IP。单机部署时本单元无需额外放行）
# 2. clone 仓库
git clone <仓库地址> /opt/mini-spread
# 3. 准备公共 jar（二选一，见 backend/minispread-common/README.md）
#    a. 本机构建: cd /opt/mini-spread && bash scripts/sync-common.sh
#    b. 开发机 scp（开发机先跑过 sync-common.sh 才有 lib/）:
#       scp backend/video-recommend-service/lib/minispread-common-* \
#           <本机>:/opt/mini-spread/backend/video-recommend-service/lib/
# 4. 填 .env（见下方说明）
cd /opt/mini-spread/backend/video-recommend-service
cp .env.example .env && vi .env
# 5. 启动
docker compose -p mini-spread-recommend up -d --build
```

第 4 步 `.env` 关键项：

| 变量 | 单机部署 | 多机部署 |
|---|---|---|
| `MYSQL_HOST` / `REDIS_HOST` | 均填**本机内网 IP**（容器内 127.0.0.1 指向容器自己，够不到宿主机） | 分别填 MySQL 机 / Redis 机内网 IP |
| `USER_AUTH_SECRET` | 与 user-service 填同一值，不一致表现为全量 401 | 同左（recommend 机与 user 机两处一致） |
| `CDN_AUTH_KEY` | 与 video-admin-service 填同一值，不一致表现为播放 403；**空值直接启动失败** | 同左（recommend 机与 admin 机两处一致） |
| `RECOMMEND_VALID_CATES` | 分类白名单，**空 = 拦截全部返回空列表**，两种形态相同 | 同左 |
| `RECOMMEND_RATE_LIMIT_*` | 限速阈值，prod 缺失则启动失败，两种形态相同 | 同左 |

### 更新重启

```bash
cd /opt/mini-spread && git pull                      # 拉代码
bash scripts/sync-common.sh                          # 重跑（幂等；lib/ 不进 git，不会随 pull 更新）
cd backend/video-recommend-service
docker compose -p mini-spread-recommend up -d --build
docker compose -p mini-spread-recommend restart      # 仅重启（不动镜像）
```

### 日志/状态

```bash
docker compose -p mini-spread-recommend ps           # 容器状态
docker compose -p mini-spread-recommend logs -f      # 跟随日志
docker logs mini-spread-recommend --tail 100         # 最近 100 行
```
