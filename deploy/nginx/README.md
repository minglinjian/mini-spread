# deploy/nginx — Nginx 部署单元

**唯一对外入口**：host 网络监听宿主机 80/443，按**双域名**拆分流量——小程序 API 域名只服务 C 端接口，管理后台域名承载后台接口与前端静态页。

## 路由表

**小程序 API 域名**（`NGINX_SERVER_NAME`，如 api.example.com）：

| 前缀 | 反代目标 |
|---|---|
| `/api/user/*` | `UPSTREAM_USER`（user 机内网 IP:8081） |
| `/api/video/*` | `UPSTREAM_RECOMMEND`（recommend 机内网 IP:8083） |
| `/api/log/*` | `UPSTREAM_LOG`（log 机内网 IP:8084） |

**管理后台域名**（`NGINX_ADMIN_SERVER_NAME`，如 admin.example.com）：

| 前缀 | 反代目标 |
|---|---|
| `/api/admin/*` | `UPSTREAM_ADMIN`（admin 机内网 IP:8082） |
| `/` | `UPSTREAM_ADMIN_WEB`（admin-web 机内网 IP:8086，根路径托管） |

- 后台前端与 `/api/admin/*` 同域名同源，前端相对路径 `/api` 无需改、无跨域

- 反代目标 IP 由 [.env](.env) 的 `UPSTREAM_*` 注入 [nginx.conf](nginx.conf) 模板（nginx:alpine 启动时 envsubst 替换），改 IP 只改 `.env` 再重启容器，conf 不动
- `proxy_pass` 用 `$request_uri` 透传原始路径
- `client_max_body_size 100m`（单视频 ≤100MB）
- `X-Forwarded-For` / `X-Real-IP` 透传（log-service 客户端 IP 解析依赖）
- 管理后台 SPA fallback 由 admin-web 容器内 nginx 处理，本层只反代

## .env 变量（模板见 .env.example）

| 变量 | 说明 |
|---|---|
| `NGINX_SERVER_NAME` | 小程序 API 域名 |
| `NGINX_SSL_CERT` / `NGINX_SSL_CERT_KEY` | 小程序 API 域名证书/私钥容器内路径 |
| `NGINX_ADMIN_SERVER_NAME` | 管理后台域名 |
| `NGINX_ADMIN_SSL_CERT` / `NGINX_ADMIN_SSL_CERT_KEY` | 管理后台域名证书/私钥容器内路径（可复用同一张 SAN 多域名证书的路径） |
| `UPSTREAM_*` | 5 个上游服务内网 IP（同机部署填 127.0.0.1） |

## SSL

- **生产推荐**：腾讯云 CDN 控制台申请免费证书，CDN 节点做 HTTPS 终止，源站 Nginx 只留 80（此时去除 conf 中 HTTPS server block）
- **本地自签**（`ssl/` 已 gitignore，切勿提交）：

```bash
mkdir -p deploy/nginx/ssl
openssl req -x509 -newkey rsa:2048 \
  -keyout deploy/nginx/ssl/api.example.com.key \
  -out deploy/nginx/ssl/api.example.com.pem \
  -days 3650 -nodes -subj "/CN=api.example.com"
openssl req -x509 -newkey rsa:2048 \
  -keyout deploy/nginx/ssl/admin.example.com.key \
  -out deploy/nginx/ssl/admin.example.com.pem \
  -days 3650 -nodes -subj "/CN=admin.example.com"
```

## 本地开发（可选）

前置：本机已装 Docker（macOS Docker Desktop 需在设置中开启 host 网络）；各服务已在本机 mvn 直跑（localhost:8081~8084）。注意 `/admin/` 反代固定 8086，本地无 admin-web 容器时该路径不可用——管理后台本地开发直接用 `npm run dev`（5173），不经 nginx。

```bash
cd deploy/nginx
cp .env.example .env    # UPSTREAM_* 填 127.0.0.1
docker compose -p mini-spread-nginx up -d
```

## Docker 部署（prod）

**本单元永远最后部署**：它反代的 6 个上游单元必须先全部起来。整体部署顺序与前置环境见 [docs/deployment.md](../../docs/deployment.md) 第 2 章。

单机部署与多机部署共用本节步骤，差异只在第 3 步 `UPSTREAM_*` 的填法。

```bash
# 1. clone 仓库
git clone <仓库地址> /opt/mini-spread && cd /opt/mini-spread/deploy/nginx
# 2. 证书放入 ssl/（gitignore，不入库；或用腾讯云 CDN 终止 HTTPS，见上方 SSL 节）
#    两个域名都需证书；新域名的 DNS A 记录与证书必须就位后再启动（ssl_certificate 文件缺失会导致 nginx 整体启动失败）
# 3. 填 .env：两个域名 + 两组证书路径 + UPSTREAM_*（见下表）
cp .env.example .env && vi .env
# 4. 启动
docker compose -p mini-spread-nginx up -d
```

第 3 步 `UPSTREAM_*` 填法：

| 部署形态 | `UPSTREAM_*` 填什么 | 为什么 |
|---|---|---|
| 单机（7 单元同机） | 全部填 `127.0.0.1` | 本容器用 host 网络，回环即宿主机，各服务端口已发布到宿主机 |
| 多机（一单元一台） | 各服务机内网 IP | 跨机走 VPC 内网 |

注意与服务单元相反：服务容器跑 bridge 网络，其 `MYSQL_HOST` 单机时必须填**本机内网 IP** 而非 127.0.0.1。

## 更新重启

```bash
cd /opt/mini-spread && git pull
cd deploy/nginx
docker compose -p mini-spread-nginx up -d    # conf/证书变更
docker compose -p mini-spread-nginx restart  # 仅 .env IP 变更
```

## 日志/状态

```bash
docker compose -p mini-spread-nginx ps            # 容器状态
docker compose -p mini-spread-nginx logs -f       # 访问/错误日志（跟随）
docker logs mini-spread-nginx --tail 100          # 最近 100 行
```
