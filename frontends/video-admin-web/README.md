# video-admin-web — 视频管理后台

mini-spread 学习项目的 PC Web 视频管理后台：视频 CRUD / 上下架、COS 预签名直传、批量上传（CSV 双模式）、JWT 登录。

技术栈：React 19 + TypeScript + Vite 8 + Ant Design 6 + React Router 7 + Axios。

```bash
npm install
npm run dev      # http://localhost:5173，/api 代理到 localhost:8082
npm run build    # tsc -b && vite build，产物 dist/ 由 Nginx 以 /admin/ 静态托管
npm run lint     # oxlint
```

更多信息见仓库根目录 CLAUDE.md 与 docs/design.md。
