# API 接口规范与协议

本文是**跨服务的接口协议与端点总表**。逐个端点的请求体、响应体、业务分支留在各服务 README 的「API」节，下方总表直达。

## 统一响应 envelope

所有接口返回 `{code, data}`：

```json
{ "code": 200, "data": { } }
```

**业务错误也返回 HTTP 200 + 非 200 的 `code`。** 小程序 `utils/api.js` 只认 `statusCode === 200 && code === 200`。

**例外**：鉴权失败（两套 JWT 拦截器：`/api/video/**`、`/api/admin/**`）、管理端登录失败（管理后台 Axios 拦截器按 401 跳登录页，有意为之）、小程序登录「双失败」（user 与 visitor 均不可用）均返回真实 **HTTP 401**，而非 HTTP 200 + 非 200 的 `code`。

## 鉴权

两套彼此独立的 JWT 体系，密钥不同、互不通用：

| 体系 | 密钥 | 签发方 | 校验方 | TTL | 覆盖路径 |
|---|---|---|---|---|---|
| 小程序 | `USER_AUTH_SECRET` | user-service | recommend 验签；log 仅解析 payload，**不验签不验过期** | user 7 天 / visitor 24 小时 | `/api/video/**` 强校验、`/api/log/**` 仅解析 |
| 管理端 | `ADMIN_AUTH_SECRET` | video-admin-service | video-admin-service | 24 小时 | `/api/admin/**`（仅放行 `login`） |

- token 通过 `Authorization: Bearer <token>` 传递。
- 小程序身份有 user / visitor 两种（token claims 的 `type`）：有 userId 走 user 语义，否则走 visitor 语义。
- `USER_AUTH_SECRET` 在 user-service 与 video-recommend-service 两处**必须一致**，不一致表现为小程序全量 401。
- **`/api/log/**` 不设防**：不验签、不验过期，伪造上报（刷播放数、污染曝光 ZSet）属已接受的风险；防伪造只覆盖读取路径。

## 错误码

| code | HTTP | 含义 |
|---|---|---|
| 200 | 200 | 成功 |
| 400 | 200 | 参数错误（如 videoId 非正整数） |
| 401 | 401 | 鉴权失败（token 缺失/非 Bearer/验签失败/过期/type 非法）；管理端登录失败亦为此 |
| 404 | 200 | 资源不存在或已下架 |
| 429 | 200 | 触发限流 |

注：服务端未捕获异常时**没有** `code: 500` 这一形态——框架直接返回**真实 HTTP 500**，响应体为 Spring 默认错误 JSON（`timestamp`/`status`/`error`/`path`），不遵循 `{code, data}` envelope。

## 限流

仅 `/api/video/**`（video-recommend-service）有限流，鉴权之后执行，两级固定窗口（1 秒 INCR，Lua 原子）：

- 全局 QPS：`rl:video:global`
- 按身份 QPS：`rl:video:user:{userId}` / `rl:video:visitor:{visitorId}`

超限返回 **HTTP 200 + `{"code":429,"message":"请求过于频繁，请稍后再试"}`** —— 小程序走错误分支，**不触发重登**。Redis 计数失败时 fail-open 放行。

## 域名路由

Nginx 双域名，是唯一对外入口：

| 域名 | 路径前缀 | 转发到 |
|---|---|---|
| 小程序 API 域名（如 `api.example.com`） | `/api/user/*` | user-service :8081 |
| | `/api/video/*` | video-recommend-service :8083 |
| | `/api/log/*` | log-service :8084 |
| 管理后台域名（如 `admin.example.com`） | `/api/admin/*` | video-admin-service :8082 |
| | `/` | admin-web :8086（前端静态页，与 API 同源） |

## 端点总表

共 14 个端点，与源码 Controller 逐一对应。

### 小程序侧

| 方法 | 路径 | 服务 | 鉴权 | 说明 | 详情 |
|---|---|---|---|---|---|
| POST | `/api/user/login` | user | 免 | code 换身份，签发 user / visitor token | [user-service](../backend/user-service/README.md#api) |
| GET | `/api/video/recommend` | recommend | 小程序 JWT | 推荐 feed（召回 + 特征过滤 + 补全） | [recommend](../backend/video-recommend-service/README.md#api) |
| GET | `/api/video/info` | recommend | 小程序 JWT | 单个已发布视频（分享卡片进入） | [recommend](../backend/video-recommend-service/README.md#api) |
| POST | `/api/log/action` | log | 仅解析 | 行为上报（exposure / play / click / login） | [log-service](../backend/log-service/README.md) |
| POST | `/api/log/share` | log | 仅解析 | 分享上报，写 `t_share_log` | [log-service](../backend/log-service/README.md) |
| POST | `/api/log/share-click` | log | 仅解析 | 分享卡片点击进入上报，写 `t_share_click_log` | [log-service](../backend/log-service/README.md) |

### 管理后台侧

| 方法 | 路径 | 服务 | 鉴权 | 说明 |
|---|---|---|---|---|
| POST | `/api/admin/login` | admin | 免 | 管理员登录，失败返回 **HTTP 401** |
| POST | `/api/admin/video/prepare-upload` | admin | 管理端 JWT | 取 COS 预签名 PUT URL（10 分钟有效） |
| POST | `/api/admin/video/save` | admin | 管理端 JWT | 直传成功后写 `t_video_info`（status=0） |
| GET | `/api/admin/video/list` | admin | 管理端 JWT | 分页列表，支持 ID 精确匹配、标题模糊搜索、分类精确匹配、状态过滤 |
| PUT | `/api/admin/video/{id}` | admin | 管理端 JWT | 编辑视频信息 |
| POST | `/api/admin/video/{id}/publish` | admin | 管理端 JWT | 发布（status → 1） |
| POST | `/api/admin/video/{id}/offline` | admin | 管理端 JWT | 下架（status → 0） |
| POST | `/api/admin/video/batch-upload` | admin | 管理端 JWT | CSV 批量上传（格式见 [architecture.md](architecture.md#业务不变量)） |

管理端全部端点详情见 [video-admin-service README](../backend/video-admin-service/README.md#api)。
