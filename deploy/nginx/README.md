# deploy/nginx — Nginx 部署单元

**唯一对外入口**：host 网络监听宿主机 80/443，按 `/api/<域>/*` 前缀反代各服务 127.0.0.1 端口，并托管管理后台静态产物。

## 路由表

| 前缀 | 反代目标 |
|---|---|
| `/api/user/*` | 127.0.0.1:8081（user-service） |
| `/api/admin/*` | 127.0.0.1:8082（video-admin-service） |
| `/api/video/*` | 127.0.0.1:8083（video-recommend-service） |
| `/api/log/*` | 127.0.0.1:8084（log-service） |
| `/admin/` | 127.0.0.1:8086（video-admin-web 独立容器，静态托管 dist/） |

- 反代目标为 127.0.0.1 固定端口（IP 恒定，无需 resolver / 变量式 `proxy_pass`）——重建任一服务单元后**无需重启 nginx**；分机部署时把 `nginx.conf` 中的 127.0.0.1 改为目标机内网 IP
- `proxy_pass` 用 `$request_uri` 透传原始路径
- `client_max_body_size 100m`（单视频 ≤100MB）
- 日志服务 IP 解析依赖的 `X-Forwarded-For` / `X-Real-IP` 透传在 conf 中配置

## 模板化配置

[nginx.conf](nginx.conf) 挂载为 `/etc/nginx/templates/default.conf.template`，nginx:alpine 入口脚本 `20-envsubst-on-templates.sh` 启动时执行 `envsubst`，将 `${NGINX_SERVER_NAME}` / `${NGINX_SSL_CERT}` / `${NGINX_SSL_CERT_KEY}` 替换为容器环境变量实际值（经 `.env` → docker-compose 注入）。

`.env` 变量（模板见 .env.example）：

| 变量 | 说明 |
|---|---|
| `NGINX_SERVER_NAME` | 域名 |
| `NGINX_SSL_CERT` / `NGINX_SSL_CERT_KEY` | 证书/私钥容器内路径 |

## SSL

- **生产推荐**：腾讯云 CDN 控制台申请免费证书，CDN 节点做 HTTPS 终止，源站 Nginx 只留 80（此时去除 conf 中 HTTPS server block）
- **本地自签**（`ssl/` 已 gitignore，切勿提交）：

```bash
mkdir -p deploy/nginx/ssl
openssl req -x509 -newkey rsa:2048 \
  -keyout deploy/nginx/ssl/api.example.com.key \
  -out deploy/nginx/ssl/api.example.com.pem \
  -days 3650 -nodes -subj "/CN=api.example.com"
```

## 启停

```bash
docker compose -p mini-spread-nginx -f deploy/nginx/docker-compose.yml up -d --build
```

整体编排见 `scripts/start-all.sh`（7 单元按序启停，nginx 最后起、最先停）。
