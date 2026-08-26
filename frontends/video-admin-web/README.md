# video-admin-web — 视频管理后台

PC Web 管理后台：视频 CRUD / 上下架、COS 预签名直传、批量上传（CSV 双模式）、JWT 登录。

技术栈：React 19 + TypeScript + Vite 8 + Ant Design 6 + React Router 7 + Axios。

```bash
npm install
npm run dev      # http://localhost:5173，/api 代理到 localhost:8082（直连 video-admin-service）
npm run build    # tsc -b && vite build，产物 dist/ 由 Nginx 在管理后台专用域名根路径托管
npm run lint     # oxlint
```

Node.js ≥ 20.19（Vite 8 要求）。

## 部署

### 本地开发（npm run dev）

```bash
npm install
npm run dev    # http://localhost:5173，/api 代理到 localhost:8082（本地直跑的 video-admin-service）
```

### Docker 部署（prod）

单机部署（与其他单元同机）与多机部署（独占一台 CVM）**共用本节步骤，且没有任何差异** —— 本单元不读 `.env`，也不直连 MySQL/Redis，只被 Nginx 以**管理后台专用域名**反代到根路径（`/api/admin/*` 接口同域名）。整体部署顺序与前置环境见 [docs/deployment.md](../../docs/deployment.md) 第 2 章。

```bash
# 1. 装 Docker + 安全组（22 仅运维 IP；8086 仅 nginx 机内网 IP。单机部署时本单元无需额外放行）
# 2. clone 仓库
git clone <仓库地址> /opt/mini-spread
# 3. 启动（容器内 node 构建 → nginx 托管，无需 .env，宿主机不需要 Node）
cd /opt/mini-spread/frontends/video-admin-web
docker compose -p mini-spread-admin-web up -d --build
```

### 更新重启

```bash
cd /opt/mini-spread && git pull
cd frontends/video-admin-web
docker compose -p mini-spread-admin-web up -d --build   # 重建镜像并重启
docker compose -p mini-spread-admin-web restart         # 仅重启（不动镜像）
```

### 日志/状态

```bash
docker compose -p mini-spread-admin-web ps              # 容器状态
docker compose -p mini-spread-admin-web logs -f         # 跟随日志
docker logs mini-spread-admin-web --tail 100            # 最近 100 行
```

## 路由

| 路径 | 页面 | 认证 |
|---|---|---|
| `/login` | LoginPage | 否 |
| `/` | 重定向 → `/videos` | 是 |
| `/videos` | VideoListPage（默认首页） | 是 |
| `/videos/upload` | UploadPage（单视频直传） | 是 |
| `/videos/upload/batch` | BatchUploadPage（CSV 双模式） | 是 |

## 认证

登录成功存 token（localStorage），Axios 拦截器统一注入 `Authorization: Bearer <token>`；响应 401 → 清 token → 跳 `/login`。登录失败（HTTP 401）显示"用户名或密码错误"。

## 视频列表页（VideoListPage）

- 搜索栏：视频ID（精确）/ 标题（LIKE）/ 分类（精确）/ 状态（全部/已发布/未上架），均发送后端；重置清空条件
- 10 列：ID / 标题 / 分类 / 关键词 / 标签 / 封面（缩略图 + ▶，点击弹 Modal 播放）/ 状态 / 上传时间 / 最后编辑时间 / 操作（编辑 + 发布/下架，确认后调用并刷新）
- 分页 `GET /api/admin/video/list`，按 `createdAt` 倒排

## 上传

### 单视频上传（直传 COS）

`prepare-upload`（拿 COS key + 10 分钟预签名 PUT URL）→ 浏览器直传视频/封面到 COS → `save` 写库（status=0 未上架）。视频数据不经过 CVM。

### 批量上传（CSV 双模式）

CSV 格式：UTF-8 / 逗号分隔 / 无表头 / 6 列（`标题,分类,关键词,标签,封面,视频`）。

| 模式 | 说明 |
|---|---|
| 本地文件（前端直传） | CSV 用**相对路径**（相对所选文件夹，`<input webkitdirectory>`，仅 Chrome/Edge）；前端读本地文件直传 COS。每行独立执行（prepare-upload → PUT → save），行失败不阻塞其它行，**失败不清理该行已传对象** |
| 网络地址（后端下载） | CSV 用 HTTP(S) URL → `POST /api/admin/video/batch-upload` 后端下载转存 COS（失败清理已传对象），见 [video-admin-service README](../../backend/video-admin-service/README.md) |

## Vite 代理

```ts
server: {
  port: 5173,
  proxy: { '/api': { target: 'http://localhost:8082', changeOrigin: true } },
}
```
