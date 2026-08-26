# user-service — 用户服务 (:8081)

微信小程序登录服务：`wx.login` code 换身份，签发 user/visitor 双模式 JWT。

## API

> 跨服务协议（响应 envelope、鉴权、错误码、限流）与 14 端点总表见 [docs/api.md](../../docs/api.md)。本节只写本服务端点的细节。

### POST /api/user/login（免鉴权）

请求：`{ "code": "wx_login_code" }`（code 可空；wx.login 临时凭证，一次性、5 分钟有效）

一次请求内服务端按优先级决策签发哪种 token：

| 步骤 | 逻辑 |
|---|---|
| ① 优先 user | code 非空 → 微信 `jscode2session` 换 openId → 查/建 `t_user`（新用户自动注册）→ 签发 user token（7 天）→ `{ "token": "...", "isNew": true }` |
| ② 失败回落 visitor | code 为空，或微信接口失败（40029 等 `WechatApiException`，仅此类失败回落，不回传错误）→ 生成 visitorId（SecureRandom 拒绝采样，BASE62，默认 12 位）→ 签发 visitor token（24 小时）→ `{ "token": "..." }` |
| ③ 双失败 401 | visitorId 生成失败 → HTTP 401（本服务唯一 401 来源） |

- 身份与类型（`sub`/`type`）都在 token claims 中，响应不冗余返回身份字段；客户端只持久化 `token`，按需解码
- `isNew` 是唯一不在 token 中的信息，仅用于日志；visitor 模式为 null
- 微信失败不回传业务错误（直接回落 visitor）；DB 等其他服务端错误仍返回 `{code:500, message}`
- `session_key` 不落日志、不落库、不回传；`WECHAT_SECRET` 严禁入库

## 数据

**`t_user`（本服务独占管理）**（DDL 见 [backend/data/schema.sql](../data/schema.sql)）

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT PK | 自增主键 |
| open_id | VARCHAR(64) UNIQUE | 微信 openId（jscode2session 换取） |
| nick_name | VARCHAR(64) | 昵称 |
| avatar_url | VARCHAR(512) | 头像 |
| created_at | DATETIME | 创建时间 |

## 结构

```
config/WechatProperties    # wechat.*: appid/secret/超时（环境变量注入，带默认值）
config/AuthProperties      # mini-spread.auth.*: secret / user-token-ttl(7天) / visitor-token-ttl(24h) / visitor-id-length(12)
config/JwtUtil             # JWT 签发（jjwt 0.12，HS256，claims: sub/type/exp；type=user|visitor）
service/WechatService      # jscode2session 调用（RestTemplate，超时可配）
exception/                 # WechatApiException（微信失败→回落 visitor）/ TokenIssueException（签发失败→401）
controller/UserController  # 登录决策端点
```

## 环境变量（.env，模板见 .env.example）

| 变量 | 说明 |
|---|---|
| `WECHAT_APPID` / `WECHAT_SECRET` | 微信小程序凭证（appid 须与小程序 project.config.json 一致） |
| `WECHAT_CONNECT_TIMEOUT` / `WECHAT_READ_TIMEOUT` | 微信接口超时，默认 3s / 5s |
| `USER_AUTH_SECRET` | 小程序 JWT 密钥，**必须与 video-recommend-service（验签）完全一致**，不一致表现为全量 401 |
| `MYSQL_*` | 共享 MySQL 连接（各服务同） |

## 部署

### 本地开发（mvn 直跑）

前置：本地 MySQL 8 / Redis 7（dev profile 默认 localhost root/root 无密码）、已导入 [backend/data/schema.sql](../data/schema.sql)、已构建 minispread-common 进本地 Maven 仓库（见 [backend/minispread-common/README.md](../minispread-common/README.md)）；`WECHAT_SECRET` 需先在 shell 中导出。

```bash
cd backend/user-service
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run   # 端口 8081
```

### Docker 部署（prod）

单机部署（与其他单元同机）与多机部署（独占一台 CVM）**共用本节步骤**，差异只在第 4 步 `.env` 的 IP 填法。整体部署顺序与前置环境见 [docs/deployment.md](../../docs/deployment.md) 第 2 章。

```bash
# 1. 装 Docker + 安全组（22 仅运维 IP；8081 仅 nginx 机内网 IP。单机部署时本单元无需额外放行）
# 2. clone 仓库
git clone <仓库地址> /opt/mini-spread
# 3. 准备公共 jar（二选一，见 backend/minispread-common/README.md）
#    a. 本机构建: cd /opt/mini-spread && bash scripts/sync-common.sh
#    b. 开发机 scp（开发机先跑过 sync-common.sh 才有 lib/）:
#       scp backend/user-service/lib/minispread-common-* \
#           <本机>:/opt/mini-spread/backend/user-service/lib/
# 4. 填 .env（见下方说明）
cd /opt/mini-spread/backend/user-service
cp .env.example .env && vi .env
# 5. 启动
docker compose -p mini-spread-user up -d --build
```

第 4 步 `.env` 关键项：

| 变量 | 单机部署 | 多机部署 |
|---|---|---|
| `MYSQL_HOST` | **本机内网 IP**（容器内 127.0.0.1 指向容器自己，够不到宿主机） | MySQL 机内网 IP |
| `USER_AUTH_SECRET` | 与 video-recommend-service 填同一随机值，不一致表现为小程序全量 401 | 同左（user 机与 recommend 机两处一致） |
| `WECHAT_APPID` / `WECHAT_SECRET` | 微信小程序凭证，两种形态相同 | 同左 |

### 更新重启

```bash
cd /opt/mini-spread && git pull                      # 拉代码
bash scripts/sync-common.sh                          # 重跑（幂等；lib/ 不进 git，不会随 pull 更新）
cd backend/user-service
docker compose -p mini-spread-user up -d --build     # 重建镜像并重启
docker compose -p mini-spread-user restart           # 仅重启（不动镜像）
```

### 日志/状态

```bash
docker compose -p mini-spread-user ps                # 容器状态
docker compose -p mini-spread-user logs -f           # 跟随日志
docker logs mini-spread-user --tail 100              # 最近 100 行
```
