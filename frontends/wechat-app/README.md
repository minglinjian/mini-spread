# wechat-app — 微信小程序

原生小程序（无 npm 构建），抖音式全屏滑动视频流 + 分享卡片。后端地址统一为 Nginx 入口 `baseUrl`（[config.js](config.js)，当前 `https://api.flowyflix.com`）。

## 运行

用微信开发者工具直接打开本目录（appid `wx39b3ab77d63e9dee`，须与 user-service `.env` 的 `WECHAT_APPID` 一致）。本地联调需 hosts 指向 + 自签证书（自签证书命令见 [deploy/nginx/README.md](../../deploy/nginx/README.md#ssl)）。

## 登录与身份

- Storage 只存一个 key `token`（JWT），userId/visitorId 一律不持久化，按需从 token payload 解码（[utils/token.js](utils/token.js)）
- [app.js](app.js) 每次打开走一遍 `runLoginFlow`（冷启动与 401 重登共用状态机，防重入）：
  1. 缓存 token 命中 → 直接恢复（不校验 exp，401 时再重登）→ 终态
  2. 未命中 → 最多 `loginAttempts`(2) 轮 `wx.login` → `POST /api/user/login`（服务端决策签发 user/visitor token）；成功 saveToken + type=user 时上报 login 日志
  3. 全部失败且无 token → 拦截视图（"再试一次"）；登录请求达 `maxLoginAttemptsPerSession`(5) 次 → 本次打开永久拦截（按钮置灰），下次打开重置
- [utils/api.js](utils/api.js) 统一 `call(method, path, data)`：自动附 `Authorization: Bearer <token>`；401 时清 token → 静默重登（并发 401 共享同一重登 Promise）→ 成功后原请求重试一次；`/api/user/login` 自身的 401 不触发自动重登

## 请求与上报

| 操作 | 调用 |
|---|---|
| 登录 | `POST /api/user/login` + type=user 时 `reporter.report(0, 'login')` |
| 加载推荐流 | `GET /api/video/recommend?page=&size=`（page 每次加载 +1，size 取 config.feedSize） |
| 滑动曝光 / 播放 | `reporter.report(videoId, 'exposure'|'play')` |
| 分享 | `onShareAppMessage` 生成 share_id → `reporter.reportShare(...)`（写 t_share_log） |
| 点击分享卡片进入 | 入口识别（query 含 share_id）→ 登录就绪后 parseShareId 校验 → `reporter.reportShareClick(...)` → `GET /api/video/info?videoId=` 卡片视频置首（失败忽略）→ `GET /api/video/recommend?shareId=` 列表追加 |

[utils/reporter.js](utils/reporter.js) 全部静默失败（catch 忽略），上报不阻塞 UI；身份由服务端从 token payload 解析，客户端零传递。

## 分享卡片（share_id 协议）

[utils/shareId.js](utils/shareId.js)：

```
share_id = version(1) + user_flag(1) + user_len(1) + user(变长) + video_len(1) + video(变长) + ts_len(1) + ts(变长)
```

- `user_flag`: 0 = user_id（hex）/ 1 = visitor_id（BASE62 原样，含 g-z 不能按 hex 校验）
- 长度位均为 1 位 hex（段长 1-15）；ts 为 10 位秒级时间戳的 hex；版本号来自 `config.shareIdVersion`（解析按 version 分发，旧版本持续支持）
- `generateShareId({videoId})` 身份从当前 token 解码（type=user → flag 0，type=visitor → flag 1），无 token/失败返回 `''`；`parseShareId` 严格按位解析，失败返回 null（不抛异常）
- 分享图：[utils/shareImage.js](utils/shareImage.js) 隐藏 canvas 预生成「N人看过」角标合成图（5:4），按 videoId 缓存；playCount=0 或合成失败回退原封面；CDN 域名须加入 downloadFile 合法域名

## 入口场景

[utils/entry.js](utils/entry.js)：冷启动 `wx.getLaunchOptionsSync()`，热启动被卡片拉起时 `wx.getEnterOptionsSync()` 兜底；`classifyEntry` 归类 `share_card` / `manual_open`（预留 `ad_traffic`）。主动打开暂不上报。

## 页面与组件

| 文件 | 职责 |
|---|---|
| [pages/index](pages/index/) | swiper 纵向视频流，触底加载，切换上报曝光；无 token 时展示拦截视图（app 通知进入/解锁） |
| [components/video-card](components/video-card/) | 播放/暂停（抖音式）、封面、拖拽进度条 + 时间、标题单行截断 + 底部渐变遮罩 |
| [components/action-bar](components/action-bar/) | 分享按钮（`button open-type="share"`，无计数展示） |
