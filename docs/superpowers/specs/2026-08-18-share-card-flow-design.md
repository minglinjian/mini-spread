# 小程序分享与点击卡片进入方案

- 日期：2026-08-18
- 状态：已实现（2026-08-18 归档标注）
- 范围：`backend/data/schema.sql`、`backend/log-service`、`backend/video-recommend-service`、`frontends/wechat-app`、`docs/design.md`
- 前置：本方案建立在既有 share_id 编解码工具之上（`docs/superpowers/specs/2026-08-18-share-id-design.md`，`utils/shareId.js` 已实现），是分享链路的完整业务方案（分享入口、归因上报、卡片进入、入口场景区分）。

## 1. 背景与目标

用户分享视频 → 好友点击分享卡片进入小程序 → 首屏播放卡片视频 + 其后接推荐列表；分享/点击行为落库归因，并预留入口场景字段支撑后续外部广告、引流等场景的区分。

需求原文：

1. video-recommend-service：1.1 推荐列表增加 share_id 参数（备用），下发列表需返回播放次数；1.2 新增接口按 video_id 获取视频信息（与推荐接口数据一致）
2. 建表：2.1 用户分享表；2.2 用户点击卡片表（字段 user_id, visitor_id, video_id, share_id, ip, created_at）
3. 小程序分享时：3.1 生成 share_id 并上报（分享表）；3.2 分享卡片展示播放人数、标题、封面；3.3 下发参数 share_id
4. 点击卡片进入：4.1 走登录拦截逻辑；4.2 登录成功后：校验下发数据 → 解析卡片参数（注意与当前用户数据的区别）→ 上报点击（用卡片的 video_id）→ 按卡片 video_id 请求推荐接口取视频信息并播放 → 请求推荐列表（上传卡片 video_id 和 share_id）→ 卡片视频请求成功则列表追加其后，否则忽略卡片视频 → 卡片视频可继续被分享（逻辑与正常分享一样）；校验失败走常规推荐逻辑
5. 获取微信入口场景（scene）
6. 区分点击卡片进入、主动打开、后续外部广告/引流场景（相关数据预留字段，后面上报入库）

## 2. 已确认决策

| 问题 | 决策 |
|---|---|
| 4.2.1「校验鉴权下发数据（防止修改）」 | **仅前端格式校验**：卡片进入用 `parseShareId` 严格校验（防坏数据、不防伪造，与 share_id spec 既有决策一致）；后端不做 share_id 校验 |
| 3.2 分享卡片展示播放人数 | 微信卡片只支持标题+封面缩略图，**播放人数拼接进标题**：`<标题>｜已播放 <playCount> 次`（playCount>0 才拼接） |
| 4.2.2.4 推荐列表请求上传卡片 video_id | **只传 share_id（备用），不传卡片 video_id**；卡片视频的排除/过滤后续在推荐服务里加，本次不做 |
| 需求 6 预留字段 | **两张新表都加** `entry_source` + `scene`；现有 `t_video_action_log` 不动 |
| 新表写入通道 | **新增独立端点** `POST /api/log/share`、`POST /api/log/share-click`，现有 `/api/log/action` 不动 |
| share 端点的写入范围 | **只写 t_share_log**；分享次数不再统计（2026-08-18 调整：取消 action=share 计数链路与 t_video_stat.share_count，小程序不再展示分享次数） |
| 点击表分享者字段（补充需求） | `t_share_click_log` 增加 `share_user` / `share_visitor`（分享者身份，从 share_id 解析出），上报点击时一并携带 |
| 卡片进入首屏时序 | **先身份 → 再卡片 → 再推荐列表**：有卡片参数时不立即加载推荐，等登录状态机就绪后依次执行卡片流程 |

## 3. 现状盘点

- `utils/shareId.js` 已有：`generateShareId({userId, visitorId, videoId, ts?})` / `parseShareId(shareId)`，严格格式校验、失败返回空、不抛异常。
- 推荐接口已返回 `playCount`（VideoVO，JOIN t_video_stat），需求 1.1 的"返回播放次数"已满足，仅缺 share_id 参数。
- `POST /api/log/action` 按 action 路由 t_login_log / t_video_action_log，Request 无 share_id/scene 字段。
- 小程序分享按钮现状为 `view bindtap`（只弹菜单设置+上报计数），**未真正调起分享面板**；微信无主动调起 API，需改为 `button open-type="share"` 由微信调起并触发页面 `onShareAppMessage`（页面当前没有该回调）。
- 登录状态机（app.js）已有：LOGGED_IN / VISITOR 终态、BLOCKED / BLOCKED_PERMANENT 拦截态，页面经 onLoginReady / onLoginBlocked 回调同步。
- 首页 onLoad 立即加载推荐（不等身份就绪）；拦截态下"再试一次"成功后 onLoginReady 触发补偿重载。

## 4. 总体方案

### 4.1 数据库（backend/data/schema.sql，log-service 管理）

```sql
CREATE TABLE IF NOT EXISTS t_share_log (
    id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '日志ID',
    user_id      BIGINT       NOT NULL DEFAULT 0      COMMENT '分享者用户ID（visitorId 模式为 0）',
    visitor_id   VARCHAR(64)  NOT NULL DEFAULT ''     COMMENT '分享者访客ID（BASE62随机串，长度可配）',
    video_id     BIGINT       NOT NULL                COMMENT '被分享的视频ID',
    share_id     VARCHAR(64)  NOT NULL                COMMENT '分享ID（share_id 协议串）',
    entry_source VARCHAR(32)  NOT NULL DEFAULT ''     COMMENT '业务入口归类（预留）: share_card/manual_open/ad_traffic',
    scene        INT          NULL                    COMMENT '微信原始场景值（预留，如 1007 单聊/1008 群聊/1044 朋友圈）',
    ip           VARCHAR(64)  NOT NULL DEFAULT ''     COMMENT '客户端IP（服务端解析）',
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上报时间',
    PRIMARY KEY (id),
    KEY idx_share_video_time (video_id, created_at),
    KEY idx_share_share_id (share_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户分享表';

CREATE TABLE IF NOT EXISTS t_share_click_log (
    id            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '日志ID',
    user_id       BIGINT      NOT NULL DEFAULT 0      COMMENT '点击者用户ID（visitorId 模式为 0）',
    visitor_id    VARCHAR(64) NOT NULL DEFAULT ''     COMMENT '点击者访客ID',
    share_user    BIGINT      NOT NULL DEFAULT 0      COMMENT '分享者用户ID（share_id 解析出；flag=0 时有值，flag=1 或解析失败为 0）',
    share_visitor VARCHAR(64) NOT NULL DEFAULT ''     COMMENT '分享者访客ID（share_id 解析出；flag=1 时有值，flag=0 或解析失败为空串）',
    video_id      BIGINT      NOT NULL DEFAULT 0      COMMENT '卡片视频ID（解析失败为 0）',
    share_id      VARCHAR(64) NOT NULL                COMMENT '卡片携带的 share_id 原始串（解析失败也原样保留）',
    entry_source  VARCHAR(32) NOT NULL DEFAULT ''     COMMENT '业务入口归类（预留）: share_card/manual_open/ad_traffic',
    scene         INT         NULL                    COMMENT '微信原始场景值（1007 单聊/1008 群聊/1044 朋友圈等）',
    ip            VARCHAR(64) NOT NULL DEFAULT ''     COMMENT '客户端IP（服务端解析）',
    created_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上报时间',
    PRIMARY KEY (id),
    KEY idx_click_share_id (share_id),
    KEY idx_click_video_time (video_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户点击卡片表';
```

- `user_id`/`visitor_id`：分享表为**分享者**、点击表为**点击者**；`share_user`/`share_visitor`：点击表中**分享者**身份（来自 share_id 解析），后续归因不用再反解 share_id。
- 卡片点击不写 `t_video_action_log`（入口归因与 feed 内点击分离）；卡片视频实际播放时走正常 exposure/play 上报。

### 4.2 log-service 新增两个独立端点

```
POST /api/log/share        → 只写 t_share_log
POST /api/log/share-click  → 只写 t_share_click_log
```

- 独立 DTO：`ShareLogRequest { userId, videoId, shareId, visitorId, entrySource?, scene? }`；`ShareClickLogRequest { userId, videoId, shareId, shareUser, shareVisitor, visitorId, entrySource?, scene? }`（visitorId 由小程序 api.js 自动附带，与 ActionRequest 一致）
- 与现有 action 端点同风格：`resolveClientIp` 解析 IP（X-Forwarded-For 首址 → X-Real-IP → remoteAddr）、`@Async` 异步写入、响应 `{code:200, data:null}`
- `shareId` 为空 → log.warn 忽略不入库；`videoId` 点击表允许 0（解析失败场景）；`scene` 可为 null（分享端点现在不传）
- 现有 `/api/log/action` 端点完全不动；share 计数链路（t_video_action_log → job-service → t_video_stat.share_count）已停用（分享次数不再统计）

### 4.3 video-recommend-service 变更

1. `GET /api/video/recommend` 增加可选参数 `shareId`（备用）：仅 log.info 记录 + 响应回显（同 `page` 参数语义），不参与召回/过滤/切片；列表已含 playCount，无需改 VideoVO
2. 新增 `GET /api/video/info?videoId=1`：
   - 返回 `VideoVO`（与推荐列表数据一致：id/title/coverUrl/videoUrl/duration/playCount）
   - videoId 缺失/非正整数 → `code:400`「参数错误」；查无或 status≠1 → `code:404`「视频不存在或已下架」
   - 复用 `VideoMapper.selectByIdsIn(单元素列表)`，零新 SQL；业务错误统一 HTTP 200 + 非 200 code（沿用 envelope 约定）

Nginx 路由（/api/video/*、/api/log/*）已覆盖，无需改动。

### 4.4 小程序

#### 4.4.1 新增 utils/entry.js（入口场景，需求 5/6）

```
getEntryInfo(): 读取入口参数 → { scene, query }
  - 冷启动 wx.getLaunchOptionsSync() 为主；热启动被卡片拉起时 wx.getEnterOptionsSync() 兜底
    （enterOptions 的 query 含 share_id 时优先采用，否则用 launchOptions）
classifyEntry(entry): query.share_id 存在 → 'share_card'；否则 → 'manual_open'
  - 预留 ad_traffic 等扩展点（将来按 scene/query 特征扩展归类函数）
```

主动打开（manual_open）现在不上报（需求 6「后面上报入库」），字段已预留。

#### 4.4.2 reporter.js 扩展

```
reportShare({ userId, videoId, shareId, entrySource })     → POST /api/log/share
reportShareClick({ userId, videoId, shareId, shareUser,
                   shareVisitor, entrySource, scene })     → POST /api/log/share-click
```

静默失败（catch 忽略），与现有 report 风格一致。

#### 4.4.3 分享流程（需求 3）

- **action-bar 改造**：分享按钮 `view bindtap` → `button open-type="share"`（wxss 样式重置保持现外观）；点击由微信调起分享面板并触发页面 `onShareAppMessage`；分享次数不再统计、不再展示（组件无 props）
- **index.js 新增 onShareAppMessage()**：
  1. 取当前视频 `videos[currentIndex]` 与身份（`app.globalData.userId`、`visitor.getVisitorId()`）
  2. `generateShareId({...})` 生成 share_id；失败（返回 ''）→ 降级：path 不带 share_id、console.error 留痕，仍可正常分享
  3. 上报：`reportShare({ shareId, entrySource: '' })`（entry_source/scene 预留字段现在分享时不填）
  4. 返回 `{ title: '<标题>｜已播放 <playCount> 次'（playCount>0 才拼接，原样数字）, path: '/pages/index/index?share_id=<id>', imageUrl: coverUrl }`
- **卡片视频继续被分享（4.2.2.6）**：currentIndex 指向卡片视频时走完全相同逻辑（当前点击者身份 + 卡片视频 id 生成**新** share_id），无需特判

#### 4.4.4 卡片进入流程（需求 4，时序：先身份 → 再卡片 → 再推荐列表）

- **onLoad**：`entry.js` 读取入口参数；query 含 `share_id` → 卡片进入模式：记录 `_shareEntry = { shareId, scene }`，**不立即** loadVideos（保持现有 loading 态）；无 share_id → 主动打开，现有流程不变（立即 loadVideos）
- **热启动接管（onShow）**：小程序已在运行中被卡片拉起时 onLoad 不重跑——onShow 识别入口（getEnterOptionsSync 的 query 含 share_id），同一入口（share_id 相同）由 onLoad 已接管则跳过；新的 share_id 视为新卡片进入：作废旧 feed 在途请求（_requestSeq 自增）、重置列表（videos 清空、currentIndex 归 0）、重建 _shareEntry 后按上述流程执行（身份未就绪时由 onLoginReady 触发）。冷启动 onShow 紧随 onLoad、入口相同，被同入口守卫跳过，不重复执行
- **onLoginReady() 扩展**：身份就绪（LOGGED_IN / VISITOR 两终态）且存在未处理的 `_shareEntry` → `runCardEntryFlow()`；执行后清空 `_shareEntry`（防重复执行）
- **时序防御**：onLoad 先同步 app.globalData 状态（同现有 loginBlocked 同步）；若身份已就绪（globalData.userId 或 Storage visitorId 已有）→ 立即执行卡片流程；否则等 onLoginReady 通知（通知可能先于页面就绪的极端时序已由同步检查覆盖）
- **runCardEntryFlow() 顺序**：
  1. `parseShareId(shareId)` 严格校验（4.2.1 仅前端格式校验）：
     - 成功 → `cardVideoId = parsed.videoId`；按 userFlag 填上报字段（flag=0 → shareUser=parsed.userId、shareVisitor=''；flag=1 → shareUser=0、shareVisitor=parsed.visitorId）——**解析出的是分享者数据，与当前用户身份严格区分**，只用于上报，不参与登录态/去重
     - 失败 → `cardVideoId=0`、shareUser=0、shareVisitor=''
  2. 上报 `reportShareClick({ userId: 当前用户, videoId: cardVideoId, shareId: 原始串, shareUser, shareVisitor, entrySource: 'share_card', scene })`——**用卡片的 video_id**（4.2.2.2）
  3. `cardVideoId > 0` → `api.call('GET', '/api/video/info?videoId=' + cardVideoId)`：成功 → 卡片视频置 `videos` 首位；失败（404/网络）→ 忽略卡片视频
  4. `loadVideos()`（推荐列表，URL 附 share_id 备用参数）→ 追加到卡片视频后：卡片流程的**首次加载走追加分支**（列表已有卡片视频时按 id 去重追加，而非现有的 isFirstPage 整体替换）
  5. 卡片视频为首条 → 补报曝光（沿用 `reportFirstVideoExposure` 逻辑）；卡片流程首次 loadVideos 的 isFirstPage 补报需跳过（防卡片视频曝光重复上报）
- **拦截态**：BLOCKED / BLOCKED_PERMANENT 沿用现有拦截 UI；「再试一次」成功 → onLoginReady → 卡片流程（需求 4.1）；永久拦截则卡片流程不执行
- loadVideos：本会话存在 shareId 时每次请求携带（`buildRecommendUrl` 附加；备用参数，服务端仅记录回显）

#### 4.4.5 失败路径汇总

| 场景 | 行为 |
|---|---|
| share_id 解析失败 | 上报点击（video_id=0、分享者字段空）→ 跳过卡片视频 → 常规推荐 |
| info 接口失败 / 视频已下架 | 忽略卡片视频 → 常规推荐列表 |
| share_id 生成失败 | 分享照常（path 无 share_id），console.error 留痕 |
| 拦截态 / 永久拦截 | 卡片流程等待/不执行，展示现有拦截 UI |
| 卡片进入后翻页 | 正常分页逻辑；卡片视频由现有按 id 去重保证不重复出现 |
| 热启动新卡片进入 | 重置 feed 重新走卡片流程（在途请求作废） |

### 4.5 核心数据流（卡片点击进入）

```
好友点击分享卡片
  → 小程序启动（scene=1007/1008/1044，query 含 share_id）
  → 首页 onLoad 识别卡片进入，暂不加载推荐（loading 态）
  → app.js 登录状态机（缓存恢复 / wx.login / visitorId 兜底 / 拦截）
  → onLoginReady（LOGGED_IN 或 VISITOR 终态）
  → ① parseShareId 严格校验 → 卡片 video_id + 分享者字段
  → ② POST /api/log/share-click（卡片 video_id，可空）→ t_share_click_log
  → ③ GET /api/video/info?videoId → 卡片视频置首（失败忽略）
  → ④ GET /api/video/recommend?shareId=...（备用参数）→ 列表追加其后
  → ⑤ 首条曝光上报（卡片视频）→ 正常刷流
```

## 5. 不做的事（明确排除）

- share_id 服务端签名 / 后端格式校验（仅前端严格格式校验，见决策表）
- 推荐服务对卡片 video_id 的排除/过滤（后续在推荐里加）
- 主动打开（manual_open）与外部广告/引流（ad_traffic）场景的上报（仅预留表字段与归类扩展点）
- share_id 的 ts 时效性校验、防伪校验位
- 自动化测试（仓库无测试惯例；沿用临时验证脚本 + 人工确认）
- job-service、user-service、video-admin-service 零改动

## 6. 验证方式

1. 后端 curl 冒烟（本地 mvn 直跑 dev profile）：
   - `POST /api/log/share` / `POST /api/log/share-click` → 返回 code 200、两表各落一行（含 IP 解析）
   - `POST /api/log/share-click` 空 shareId → 忽略不入库
   - `GET /api/video/info?videoId=<上架id>` → VideoVO；非法/不存在 → 400/404
   - `GET /api/video/recommend?shareId=xxx` → 正常返回且响应回显 shareId
2. 小程序（微信开发者工具人工确认）：
   - 分享面板真实调起；卡片标题含播放次数、封面正确；path 含 share_id
   - 分享后 t_share_log 落一行（share_id 正确、IP 非空）；t_video_action_log 不再产生 share 行为行
   - 卡片点击进入：拦截 UI 正常 → 身份就绪后首条为卡片视频、列表其后、点击表落一行（share_user/share_visitor 按 flag 正确）
   - 伪造/损坏 share_id 卡片进入：走常规推荐，点击表 video_id=0
   - 卡片视频被再次分享：生成新 share_id（当前点击者身份 + 卡片视频）
3. 数据库：本地 MySQL 导入 schema.sql 验证两新表 DDL 与索引

## 7. design.md 同步点

- 「数据库设计」章节：新增 t_share_log / t_share_click_log 两表说明
- 「API 接口设计」：log-service 新增两个端点；推荐服务 shareId 参数 + /api/video/info 接口
- 「微信小程序前端设计」：utils/entry.js 新小节、reporter.js 补充两个上报、分享流程（button open-type=share + onShareAppMessage）、卡片进入流程
- 「核心数据流」：新增分享/卡片点击数据流
