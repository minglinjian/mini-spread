# 小程序端接口鉴权方案设计

> 状态：设计已确认，待实现
> 日期：2026-08-19

## 背景与问题

当前小程序与后端交互**无任何鉴权**：`wx.login` 换回的 `userId` 与客户端生成的 `visitorId` 均以明文参数随请求传递，服务端无条件信任。任何人可：

1. 伪造任意 `userId` 调 `GET /api/video/recommend`，污染该用户的曝光/下发去重 ZSet；
2. 伪造任意 `userId`/`videoId` 上报 `POST /api/log/action`，刷播放计数、伪造曝光；
3. 伪造分享/点击归因数据（`/api/log/share`、`/api/log/share-click`）。

管理端已有 JWT 鉴权（jjwt 0.12，拦截 `/api/admin/**`），小程序侧为空白。

## 防护目标与边界

**目标：防身份伪造（读取路径）。** `/api/video/**`（推荐/视频信息接口）的身份以服务端签发凭证为准，请求中的明文身份一律不被信任。

- 登录用户：签发 **user token**（长期，7 天）
- visitor 模式：签发 **visitor token**（短期，24 小时），visitorId 由**后端生成**（临时身份，每次注册换新）
- **鉴权覆盖范围：仅读取路径**（`/api/video/**`）；上报路径（`/api/log/**`）**不鉴权**：不验签、不验过期，仅解析 token payload 取身份（`sub`/`type`）入库；token 缺失/解析失败 → 不入库 + 告警日志

**边界（明确不做）**：

- **上报链路不设防**：伪造上报（刷播放计数、污染他人曝光 ZSet）仍可行——token 不验签，攻击者可自造 JWT 形串声明任意身份；上报数据本身就是客户端自述行为，鉴权无法证伪行为本身；防伪造只覆盖读取路径，此为接受的风险
- 不防刷量：攻击者仍可不断注册新 visitorId 换匿名 token 灌播放量。防刷需要限流/风控，不在本次范围。
- 不做 token 主动吊销（无踢人/黑名单需求），过期自然失效。
- visitor 身份无连续性保障：token 失效后重登即换新 visitorId，曝光去重历史随之重置（visitor 本就是临时身份，可接受）。

## 已确认的关键决策

| 决策项 | 结论 |
|---|---|
| 防护目标 | 防身份伪造（**读取路径**）：user token + visitor 匿名 token |
| 上报接口处理 | **不鉴权**：不验签、不验过期，仅解析 token payload 取身份入库；token 缺失/解析失败不入库 + 告警日志 |
| 凭证形式 | JWT 无状态 token（HS256，共享密钥，各服务独立验签，零跨服务调用） |
| 有效期 | 差异化 TTL：user token 7 天、visitor token 24 小时（均可配） |
| 续期策略 | 长期 token 缓存 + 401 时静默重登（走登录状态机） |
| 鉴权失败语义 | HTTP 401（与 admin 端一致；项目「业务错误 HTTP 200 + 非 200 code」约定不变，401 为认证失败例外） |
| visitorId 生成 | 移到后端（SecureRandom，BASE62，长度可配），小程序端不再生成 |
| 登录请求次数 | **合并为一次**：客户端只发一个请求，后端内部 user 优先、失败回落 visitor、双失败返回 401 |
| 登录次数限额 | **每次打开硬上限**：启动 + 401 重登 + 手动重试共用计数器，超限本次打开永久拦截（下次打开重置），杜绝无限重登 |
| 客户端持久化 | **只存 token**（一个 Storage key），userId/visitorId 按需从 token payload 解码 |

## 凭证设计

### JWT 结构（HS256）

```
sub   — 身份主体：user token = userId（十进制字符串）；visitor token = visitorId
type  — "user" | "visitor"
exp   — 签发时刻 + TTL
```

无其他 claims（visitorId 只在 visitor 模式下存在，sub 即其值；user 模式没有 visitorId）。

### 签发（user-service）

**端点**：`POST /api/user/login`（免鉴权），**一次请求，服务端内部按优先级签发**：

| 步骤 | 逻辑 |
|---|---|
| ① 优先 user | 请求带非空 `code` → jscode2session → t_user（新用户注册）→ 签发 user token（exp = 7 天）→ 响应 `{token, isNew}` |
| ② 失败回落 visitor | `code` 为空，或 ① 中微信接口失败（40029 等 `WechatApiException`，仅此类失败回落）→ `SecureRandom` 生成新 visitorId（BASE62，长度 `auth.visitor-id-length`，默认 12）→ 签发 visitor token（exp = 24 小时）→ 响应 `{token}` |
| ③ 双失败 401 | ② 中 visitorId 生成失败（SecureRandom 异常等）→ HTTP 401 `{code:401, message}` |

- 回落仅针对微信接口失败：DB 异常等其他服务端错误仍按现有 `{code:500, message}` 业务错误返回，不回落 visitor
- 微信失败不再回传「微信登录失败: invalid code(40029)」类业务错误——客户端无需感知，直接拿到 visitor token

**登录响应**（客户端只取 `token` 持久化）：

- user 模式：`{code:200, data:{token, isNew}}` — `isNew` 是唯一不在 token 中的信息（是否新注册），仅用于日志
- visitor 模式：`{code:200, data:{token}}`
- `type` / `userId` / `visitorId` 一律不返回：身份与类型都在 token claims（`sub` / `type`）中，客户端按需 `decodeToken` 获取，响应不与 token 冗余；`openId` 也不再返回（客户端从未使用）

### 校验（recommend-service）

仅 recommend-service 加 `AuthInterceptor`（拦截全部 `/api/video/**`）：

```
请求 → 拦截器
  ├─ 无 Authorization / 非 Bearer 格式 / 验签失败 / 过期 / type 非法 → HTTP 401（body 返回 {code:401, message}）
  └─ 有效 → 解析 sub/type 存入 request attribute（authUserId / authVisitorId / authType），Controller 只从 attribute 取身份
```

- 验签密钥 `MINI_SPREAD_AUTH_SECRET`（与 admin 端 `JWT_SECRET` **相互独立**）
- 过期判断交给 jjwt（ExpiredJwtException → 401）
- user-service 无拦截器（仅 login 端点免鉴权）
- **log-service 无拦截器**：不验签、不验过期（见下「log-service」契约），无需 jjwt 与密钥

## 接口契约变化（破坏性）

### video-recommend-service

| 接口 | 变化 |
|---|---|
| `GET /api/video/recommend` | **删除** `userId`、`visitorId` 参数；`page`/`size`/`shareId` 保留。身份从 token 取：user 模式读写 `user:exposure/history:{userId}`，visitor 模式读写 `visitor:*:{visitorId}` |
| `GET /api/video/info?videoId=` | 同样要求有效 token（visitor 可访问），业务逻辑不变 |

### log-service（不鉴权，仅解析 token 取身份）

三个端点**不做验签、不做过期校验**（永不返回 401），仅解析 `Authorization: Bearer <token>` 的 payload 取身份：

| 接口 | 变化 |
|---|---|
| `POST /api/log/action` | body **删除** `userId`、`visitorId`；`videoId`/`action` 保留。身份从 token payload 解析：user → `userId=sub`、`visitor_id=''`；visitor → `userId=0`、`visitor_id=sub` |
| `POST /api/log/share` | body 删除当前身份字段（`userId`）；`videoId`/`shareId`/`entrySource`/`scene` 保留；分享者 `user_id`/`visitor_id` 从 token payload 解析 |
| `POST /api/log/share-click` | body 删除当前身份字段（`userId`）；`videoId`/`shareId`/`shareUser`/`shareVisitor`/`entrySource`/`scene` **保留**（卡片侧分享者数据，归因字段非身份字段）；点击者 `user_id`/`visitor_id` 从 token payload 解析 |

- token 缺失或 payload 解析失败（非合法 base64url / 非 JSON / 缺 `sub`·`type` / `type` 非法）→ **不入库**，`log.warn` 告警（含客户端 IP），HTTP 响应仍为 200
- 解析实现：`java.util.Base64` + Jackson（web 依赖自带），**不引入 jjwt、不需要密钥**，log-service 无 auth 配置
- `visitor_id` 列 schema 已是 `NOT NULL DEFAULT ''`，user 模式写空串**无需数据库迁移**

## 小程序端改造

### Storage 与 token 工具

- Storage 只存一个 key：`token`（凭证元组不再需要）
- 新增 `utils/token.js`（取代并删除 `utils/visitor.js`）：
  - `saveToken(token)` / `clearToken()` — Storage 读写
  - `getToken()` — 读 token（Storage + 内存缓存）
  - `decodeToken(token)` — 解 base64url payload → `{sub, type}`（**纯函数、不验签**、只读自己的 token；解析失败返回 null）
  - `getIdentity()` — 解码 + 内存缓存（token 变化时缓存失效），供 share_id 生成复用
- `config.js`：删除 `visitorIdLength`（后端配置取代）、`manualRetryLimit`（被会话总限额取代）；新增 `maxLoginAttemptsPerSession`（每次打开的登录请求总硬上限，默认 5）；`loginAttempts` 保留（启动自动流程轮数，防止启动期长时间超时等待）

### 登录状态机（app.js，冷启动与 401 共用）

```
1. 查缓存 token → 命中直接恢复（不校验 exp，401 时再重登）→ 终态
2. 未命中 → wx.login 取 code（wx.login 本身失败则 code 为空）
   → 单次请求 POST /api/user/login {code}，服务端决定签发哪种 token（user 优先，失败回落 visitor）
   → 成功 saveToken → 终态
   → HTTP 401 / 网络失败 → 按 loginAttempts 重试（每轮重新 wx.login 取新 code）
3. 全部失败且无 token → BLOCKED / BLOCKED_PERMANENT（现有拦截态不变，判定条件由「userId 与 visitorId 皆无」改为「无 token」）
```

- **不再有独立的「user 登录 / visitor 注册」两次请求与两个分支**；旧的 LOGGED_IN / VISITOR 终态只保留为日志概念，由 `decodeToken().type` 区分，不参与流程分支
- 冷启动恢复缓存 token **无需感知身份类型**：业务请求的身份由服务端从 token 解析，客户端仅在 share_id 生成与 login 日志上报判定（type=user 才上报，现行为保留）时按需 `getIdentity()`
- 登录成功只 `saveToken`（type=user 时上报 login 日志）；`isNew` 仅用于日志不持久化
- 旧版 `userId` Storage 缓存弃用：不再读取，留存不清理（状态机第 1 步查不到 token 自然进入登录流程，无需兼容迁移逻辑）
- **每次打开登录总硬限额**：`_loginAttemptCount` 随冷启动清零；每次发出登录请求（启动自动 / 401 触发 / 手动「再试一次」）计数 +1，**成功后不清零**（防止「成功 → 马上 401 → 再重登」循环绕过限额）；计数达到 `maxLoginAttemptsPerSession` → 本次打开不再发起任何登录请求，直接 BLOCKED_PERMANENT（按钮置灰），下次打开重置。启动自动流程每轮失败后最多 `loginAttempts` 轮即进入 BLOCKED（不等耗尽总预算），但已发出的请求照常计数；手动重试额度 = 会话剩余额度（剩余 > 0 按钮可用），`manualRetryLimit` 删除

### api.js

- **删除**自动附带 visitorId 的逻辑（GET 不拼、POST 不加）
- 自动附 `Authorization: Bearer <token>`（实时读 `utils/token.js`）
- **401 处理**：识别 `statusCode === 401` → 清 token → 调 app `runLoginFlow`（防抖：并发 401 共享同一个重登 Promise）→ 成功后原请求**自动重试一次**；重登失败原样 reject。重登是否发起由状态机内的会话限额决定（限额耗尽 → 直接 BLOCKED_PERMANENT，原请求 reject，不再发登录请求）
- 例外：`/api/user/login` 自身的 401 不触发自动重登+重试（登录请求即凭证获取流程，重试由状态机 loginAttempts 控制，避免重入）
- 非 401 错误逻辑不变（`statusCode===200 && code===200` 判定）

### token 中途过期场景（401 驱动，明确时序）

```
t0  冷启动: 缓存 token 恢复（此时有效）
t1  刷视频: recommend / 曝光·播放上报都带 token，正常
t2  token exp 到期 —— 客户端不知情（不预校验 exp，服务端判定为准）
t3  下一次加载请求 → 服务端 401（上报不验过期，照常解析入库）
t4  api.js 识别 401 → 清缓存 token → 触发 runLoginFlow
    （并发 401 共用同一个重登 Promise，防抖，不会重复登录）
t5  runLoginFlow: 无缓存 token → wx.login 取新 code → 单次 POST /api/user/login {code}
    → 服务端决策（user 优先，失败回落 visitor）
t6  saveToken → 原请求自动重试一次（带新 token）→ 成功
t7  后续请求全部正常，用户无感知（多一次静默往返）
```

- **客户端不预校验 exp**：客户端时钟不可信，且预校验路径与 401 路径并存会互相打架；过期完全由服务端 jjwt 判定，401 是唯一且权威的触发源
- 正在播放的视频不受影响；上报不受 token 过期影响（不验过期，照常解析入库），仅加载走重登
- 重登失败（网络/服务端不可用）→ 无 token → 进入 BLOCKED 拦截态（与冷启动失败同一套「请求异常 + 再试一次」UX）
- **重登计入会话限额**：服务端签发坏 token 导致反复 401 的病理循环会被限额切断（达到上限 → BLOCKED_PERMANENT，不再发登录请求）
- 上报的网络失败仍静默丢弃（best-effort 原则不变，与 token 过期无关）
- visitor 模式 24h 过期重登换新 visitorId → 曝光去重重置，可能重看已曝光视频（visitor 身份本就临时，见「边界」）

### reporter.js / shareId.js / index.js

- `reporter.js`：`report(videoId, action)`、`reportShare`、`reportShareClick` 不再传 userId，只传业务字段——身份由服务端从 Authorization 的 token payload 解析，客户端零改动传递身份
- `shareId.js`：`generateShareId` 不再收 `{userId, visitorId}`，内部 `getIdentity()` 取身份：`type=user → user_flag=0 + sub`；`type=visitor → user_flag=1 + sub`；无 token/解码失败 → 沿用现有失败路径返回 `''`（`parseShareId` 不变）
- `index.js`：删除拼 `userId` 参数、`data.userId`、`wx.getStorageSync('visitorId')` 等身份相关逻辑；拦截态判定改为「无 token」；`reporter.report` 调用点去掉 userId 实参

## 配置与密钥

### .env.example 新增

```bash
# 小程序端 JWT 鉴权（与 ADMIN 的 JWT_SECRET 分开，请用不同随机值）
MINI_SPREAD_AUTH_SECRET=<随机密钥>
```

> 修改后提示用户自行同步 `.env`（遵守「禁止读写 .env」约定）。

### 各服务 yml 新增 `mini-spread.auth.*`

| 配置项 | 所属服务 | dev 默认 | prod |
|---|---|---|---|
| `auth.secret` | user / recommend | 本地固定 dev 默认值（仅本地用） | `${MINI_SPREAD_AUTH_SECRET}` 无默认值 |
| `auth.user-token-ttl-seconds` | user | 604800（7 天） | 可被环境变量覆盖，默认同上 |
| `auth.visitor-token-ttl-seconds` | user | 86400（24 小时） | 同上 |
| `auth.visitor-id-length` | user | 12 | 同上 |

- recommend 只需要 `auth.secret`；log-service **不需要任何 auth 配置**（不验签，仅 Base64+Jackson 解析 payload）
- jjwt 0.12（与 admin-service 同版本）加入 user / recommend 两个服务的 pom

## 错误处理约定

- 鉴权失败一律 HTTP 401（**仅 `/api/video/**`**）：响应体 `{code:401, message:"..."}`（无凭证/凭证无效/过期/type 非法）
- 业务错误维持 HTTP 200 + 非 200 code 不变
- 上报类接口（log）**永不 401**（不验签不验过期）；token 缺失/解析失败 → 不入库 + `log.warn` 告警（HTTP 仍 200）；上报网络失败客户端静默丢弃（best-effort 原则不变）
- 登录接口的 401 含义特殊：凭证签发失败（微信不可用且 visitorId 生成失败）；微信单独失败不返回错误（回落 visitor token）；DB 等其他服务端异常仍返回 `{code:500, message}`

## 改动文件清单

### 小程序端

| 文件 | 动作 |
|---|---|
| `utils/token.js` | 新增 |
| `utils/visitor.js` | 删除 |
| `config.js` | 删 `visitorIdLength`/`manualRetryLimit`，新增 `maxLoginAttemptsPerSession` |
| `app.js` | 状态机改造（单次凭证请求 + token 存取 + 会话登录限额） |
| `utils/api.js` | Authorization header + 401 重登重试 |
| `utils/reporter.js` | 去 userId 参数（身份由服务端从 token 解析） |
| `utils/shareId.js` | generateShareId 内部 `getIdentity()` 取身份 |
| `pages/index/index.js` | 去身份参数与存储读取 |

### 后端

| 服务 | 文件 | 动作 |
|---|---|---|
| user-service | pom.xml（+jjwt）、`config/AuthProperties.java`、`config/JwtUtil.java`（新增）、`dto/LoginRequest.java`（code 可空）、`dto/LoginResponse.java`（+token/isNew）、`service/impl/UserServiceImpl.java`（user 优先/visitor 回落）、`controller/UserController.java`（401 兜底）、`application-dev/prod.yml` | 改/增 |
| video-recommend-service | pom.xml（+jjwt）、`config/AuthProperties.java`、`config/JwtUtil.java`、`config/AuthInterceptor.java`、`config/WebMvcConfig.java`（新增）、`controller/RecommendController.java`（删身份参数）、`service/impl/RecommendServiceImpl.java`（身份入参改传递）、`application-dev/prod.yml` | 改/增 |
| log-service | `dto/ActionRequest.java`、`dto/ShareLogRequest.java`、`dto/ShareClickLogRequest.java`（删身份字段）、新增 `util/TokenPayloadParser.java`（Base64+Jackson 解析 sub/type，失败不入库+warn）、`controller/LogController.java`、`service/LogService.java` + `impl/LogServiceImpl.java`（身份入参） | 改/增（**无 jjwt/密钥/yml 变更**） |
| 仓库根 | `.env.example`（+MINI_SPREAD_AUTH_SECRET，user 签发 + recommend 校验共用） | 改 |

### 文档

- 实现落地后同步 `docs/design.md`（架构变化：登录响应、接口契约、认证范围、小程序状态机、Redis key 身份来源）

## 验收标准

全仓库无自动化测试（引入测试属新实践，须先与用户确认），验收采用手工验证：

1. **登录签发**：`POST /api/user/login {code}`（有效 code）返回 user token + isNew；无效/过期 code 或 `{}` 返回 visitor token（解码 sub 验证为后端生成的 BASE62 12 位 visitorId）；微信失败且 visitorId 生成失败 → HTTP 401
2. **拒绝无凭证（仅 video 端点）**：不带 Authorization 调 `/api/video/recommend`、`/api/video/info` → HTTP 401；log 三端点不带 token → 不入库 + warn 告警（HTTP 仍 200）
3. **拒绝坏凭证（仅 video 端点）**：篡改 payload / 过期 token / 错误密钥签的 token → HTTP 401；同样的坏 token 调 log 端点不验签——payload 仍可解析则按声明的身份入库（接受的风险，见「边界」），格式不可解析则不入库 + warn（无 401）
4. **身份一致性**：user token 调 recommend → `user:history:{userId}` 写入与 token sub 一致；visitor token → `visitor:*:{visitorId}` 一致；请求体伪造 userId 不影响服务端身份取值
5. **日志落库**：user 模式 action 日志 `user_id=sub`、`visitor_id=''`；visitor 模式 `user_id=0`、`visitor_id=sub`（身份来自 token payload 解析）；token 过期后上报照常入库（不验过期）
6. **TTL 生效**：签发 exp 分别为 7 天 / 24 小时（解码验证）
7. **小程序端**：开发者工具验证——冷启动恢复缓存 token 不发登录请求；清缓存后单次请求换 token（服务端决定 user/visitor）；手动使 token 失效（如改密钥重启后端）→ 请求 401 → 自动重登 → 重试成功；分享卡片 share_id 携带正确身份（user/visitor 两种模式各验证一次）；反复 401 时登录请求达到会话上限 → 永久拦截不再发起登录请求（下次打开重置）
