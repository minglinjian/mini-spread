# feed 操作栏（点赞/收藏/分享）抖音化改版 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把小程序 feed 页右侧操作栏从「Unicode 字符图标 + 圆形衬底」改为抖音式「base64 SVG 描边图标 + 激活态彩色实心 + 回弹动效」。

**Architecture:** 纯前端视觉改版，只动 `components/action-bar`（wxml/wxss/js）。图标以 URL 编码 SVG data-URI 内联在 WXSS `background-image`（5 个状态图），无二进制资源、无新依赖；回弹动效为 WXSS `@keyframes` + js 两个布尔状态位（点击置 true、300ms 复位）。

**Tech Stack:** 微信小程序原生（WXML/WXSS/JS，无 npm 构建）

**Spec:** [docs/superpowers/specs/2026-08-17-action-bar-ui-design.md](../specs/2026-08-17-action-bar-ui-design.md)

## Global Constraints

- 全库注释、文档、UI 文案、commit message 均为中文；commit 遵循 conventional commits。
- 无 mvnw/npm 构建；小程序无自动化测试惯例，验证靠微信开发者工具 + 真机预览（spec §7）。
- **分享行为本次不改**：`onShare`（`wx.showShareMenu` + `triggerEvent` + 上报）原样保留。
- 业务逻辑零改动：乐观计数、`reporter.report` 调用全部保持原样。
- 验证前置：`config.js` 的 `baseUrl` 指向 `https://api.flowyflix.com`；若该域名不可达，feed 为空态看不到操作栏，需先确认后端可达再验证。
- 提交纪律：任务 1~3 各自提交，任务 4 末尾合并为一个提交（合并前确认未推送）。

---

### Task 1: 重写 action-bar 结构（wxml）与样式（wxss）

**Files:**
- Modify: `frontends/wechat-app/components/action-bar/action-bar.wxml`（整文件重写）
- Modify: `frontends/wechat-app/components/action-bar/action-bar.wxss`（整文件重写）

**Interfaces:**
- Consumes: 现有 data 位 `isLiked` / `isFaved`、`displayLikeCount` / `displayFavCount`、`video.shareCount`（js 不动，Task 1 无需改 js）。
- Produces: WXML 新增引用 `likePop` / `favPop`（Task 2 在 js 中定义；未定义时 WXML 求值为空、不加类，安全）；WXSS 类名 `.icon-heart` / `.icon-star` / `.icon-share`、激活态 `.liked` / `.faved`、动效 `.pop`、`@keyframes pop`（Task 2 复用）。

- [ ] **Step 1: 重写 action-bar.wxml**

用 `frontends/wechat-app/components/action-bar/action-bar.wxml` 整文件替换为：

```xml
<!--
  action-bar 组件
  视频右侧操作栏: 点赞 / 收藏 / 分享

  props:
    video  — 视频数据 { id, likeCount, shareCount, favCount }
    userId — 当前用户ID
-->
<view class="action-bar">
  <!-- 点赞 -->
  <view class="action-item" bindtap="onLike">
    <view class="icon-heart {{isLiked ? 'liked' : ''}} {{likePop ? 'pop' : ''}}"></view>
    <text class="count">{{displayLikeCount}}</text>
  </view>

  <!-- 收藏 -->
  <view class="action-item" bindtap="onFav">
    <view class="icon-star {{isFaved ? 'faved' : ''}} {{favPop ? 'pop' : ''}}"></view>
    <text class="count">{{displayFavCount}}</text>
  </view>

  <!-- 分享 -->
  <view class="action-item" bindtap="onShare">
    <view class="icon-share"></view>
    <text class="count">{{video.shareCount || 0}}</text>
  </view>
</view>
```

- [ ] **Step 2: 重写 action-bar.wxss**

用 `frontends/wechat-app/components/action-bar/action-bar.wxss` 整文件替换为：

```css
/**
 * action-bar 样式
 * 抖音式: 无衬底白色描边 SVG 图标（URL 编码 data-URI 内联）+ 激活态彩色实心 + 回弹动效
 * 定位: 悬浮画面右侧，底部与左下标题区对齐、位于进度条上方
 */
.action-bar {
  position: absolute;
  right: 16rpx;
  bottom: calc(108rpx + env(safe-area-inset-bottom));
  display: flex;
  flex-direction: column;
  align-items: center;
  z-index: 30;
}

/* 单个操作项 */
.action-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  margin-bottom: 32rpx;
}

.action-item:last-child {
  margin-bottom: 0;
}

/* 图标公共尺寸（SVG data-URI 内联，避免字符图标跨机型渲染不一致） */
.icon-heart,
.icon-star,
.icon-share {
  width: 48rpx;
  height: 48rpx;
  background-repeat: no-repeat;
  background-size: 100% 100%;
}

/* 点赞: 白色描边心形 */
.icon-heart {
  background-image: url("data:image/svg+xml,%3Csvg%20xmlns='http://www.w3.org/2000/svg'%20viewBox='0%200%2048%2048'%3E%3Cpath%20d='M24%2041%20C9%2031%204%2023%204%2015%20C4%209.5%208.5%205%2014%205%20C19%205%2023%208%2024%2012%20C25%208%2029%205%2034%205%20C39.5%205%2044%209.5%2044%2015%20C44%2023%2039%2031%2024%2041%20Z'%20fill='none'%20stroke='%23ffffff'%20stroke-width='3'%20stroke-linecap='round'%20stroke-linejoin='round'/%3E%3C/svg%3E");
}

/* 点赞激活: 抖音红 #fe2c55 实心 */
.icon-heart.liked {
  background-image: url("data:image/svg+xml,%3Csvg%20xmlns='http://www.w3.org/2000/svg'%20viewBox='0%200%2048%2048'%3E%3Cpath%20d='M24%2041%20C9%2031%204%2023%204%2015%20C4%209.5%208.5%205%2014%205%20C19%205%2023%208%2024%2012%20C25%208%2029%205%2034%205%20C39.5%205%2044%209.5%2044%2015%20C44%2023%2039%2031%2024%2041%20Z'%20fill='%23fe2c55'%20stroke='none'%20stroke-width='0'%20stroke-linecap='round'%20stroke-linejoin='round'/%3E%3C/svg%3E");
}

/* 收藏: 白色描边星形 */
.icon-star {
  background-image: url("data:image/svg+xml,%3Csvg%20xmlns='http://www.w3.org/2000/svg'%20viewBox='0%200%2048%2048'%3E%3Cpath%20d='M24.00%208.00%20L27.94%2018.58%20L39.22%2019.06%20L30.37%2026.07%20L33.40%2036.94%20L24.00%2030.70%20L14.60%2036.94%20L17.63%2026.07%20L8.78%2019.06%20L20.06%2018.58%20Z'%20fill='none'%20stroke='%23ffffff'%20stroke-width='3'%20stroke-linecap='round'%20stroke-linejoin='round'/%3E%3C/svg%3E");
}

/* 收藏激活: 金黄 #ffc832 实心 */
.icon-star.faved {
  background-image: url("data:image/svg+xml,%3Csvg%20xmlns='http://www.w3.org/2000/svg'%20viewBox='0%200%2048%2048'%3E%3Cpath%20d='M24.00%208.00%20L27.94%2018.58%20L39.22%2019.06%20L30.37%2026.07%20L33.40%2036.94%20L24.00%2030.70%20L14.60%2036.94%20L17.63%2026.07%20L8.78%2019.06%20L20.06%2018.58%20Z'%20fill='%23ffc832'%20stroke='none'%20stroke-width='0'%20stroke-linecap='round'%20stroke-linejoin='round'/%3E%3C/svg%3E");
}

/* 分享: 白色描边弧形箭头（无激活态） */
.icon-share {
  background-image: url("data:image/svg+xml,%3Csvg%20xmlns='http://www.w3.org/2000/svg'%20viewBox='0%200%2048%2048'%3E%3Cpath%20d='M12%2031%20C14%2019%2022%2013%2034%2012%20M26.27%209.93%20L34%2012%20L31.93%204.27'%20fill='none'%20stroke='%23ffffff'%20stroke-width='3'%20stroke-linecap='round'%20stroke-linejoin='round'/%3E%3C/svg%3E");
}

/* 计数文字 */
.count {
  margin-top: 8rpx;
  color: #ffffff;
  font-size: 20rpx;
  line-height: 1;
  text-shadow: 0 1rpx 2rpx rgba(0, 0, 0, 0.5);
}

/* 点赞/收藏回弹动效（抖音式 scale 1→1.3→0.92→1） */
@keyframes pop {
  0%   { transform: scale(1); }
  40%  { transform: scale(1.3); }
  70%  { transform: scale(0.92); }
  100% { transform: scale(1); }
}

.icon-heart.pop,
.icon-star.pop {
  animation: pop 0.25s ease-out;
}
```

- [ ] **Step 3: 开发者工具验证静态渲染**

在微信开发者工具中打开 `frontends/wechat-app/`（导入项目），编译。检查：
- 控制台无 WXSS/WXML 报错；
- feed 页右侧操作栏：白色描边心形、星形、弧形箭头各一个，计数文字在图标正下方；
- 点击点赞 → 图标变为红色实心心形、计数 +1；再点 → 变回白色描边、计数 -1；
- 点击收藏 → 黄色实心星形，同样可切回；
- 圆形衬底已消失，图标直接叠在视频画面上。

若某图标不显示：先在浏览器中打开对应 data-URI 验证 SVG 本身（路径已用 python 校验过 XML 良构），再检查 WXSS 中 `url("...")` 引号是否完整。

- [ ] **Step 4: Commit**

```bash
git add frontends/wechat-app/components/action-bar/action-bar.wxml \
        frontends/wechat-app/components/action-bar/action-bar.wxss
git commit -m "feat: action-bar 图标改版为 base64 SVG 描边风格"
```

---

### Task 2: 回弹动效状态位（js）

**Files:**
- Modify: `frontends/wechat-app/components/action-bar/action-bar.js:28-40`（data 块）
- Modify: `frontends/wechat-app/components/action-bar/action-bar.js:61-73`（onLike）
- Modify: `frontends/wechat-app/components/action-bar/action-bar.js:78-88`（onFav）

**Interfaces:**
- Consumes: Task 1 的 WXML 引用 `likePop`/`favPop` 与 WXSS `.pop` / `@keyframes pop`。
- Produces: data 位 `likePop: Boolean` / `favPop: Boolean`（点击置 true，300ms 后复位）；实例字段 `this._likePopTimer` / `this._favPopTimer`。

- [ ] **Step 1: data 新增两个动效开关**

在 [action-bar.js](frontends/wechat-app/components/action-bar/action-bar.js) 的 `data` 块末尾（`displayFavCount` 之后）加入：

```js
    /** 点赞回弹动效开关（点击置 true，300ms 后复位，连续点击可重复触发） */
    likePop: false,

    /** 收藏回弹动效开关 */
    favPop: false
```

- [ ] **Step 2: onLike 触发回弹**

将 `onLike` 中 `this.setData({...})` 与上报之间插入动效触发，完整替换 `onLike` 为：

```js
    onLike() {
      const liked = !this.data.isLiked
      // 本地计数 +-1（乐观更新）
      const count = (this.properties.video.likeCount || 0) + (liked ? 1 : -1)

      this.setData({
        isLiked: liked,
        displayLikeCount: Math.max(0, count)
      })

      // 触发回弹动效（300ms 后复位，连续点击可重复触发）
      this.setData({ likePop: true })
      clearTimeout(this._likePopTimer)
      this._likePopTimer = setTimeout(() => {
        this.setData({ likePop: false })
      }, 300)

      // 上报日志（点赞计数由推荐服务定时任务从日志表聚合）
      reporter.report(this.properties.userId, this.properties.video.id, 'like')
    },
```

- [ ] **Step 3: onFav 触发回弹**

同样地，完整替换 `onFav` 为：

```js
    onFav() {
      const faved = !this.data.isFaved
      const count = (this.properties.video.favCount || 0) + (faved ? 1 : -1)

      this.setData({
        isFaved: faved,
        displayFavCount: Math.max(0, count)
      })

      // 触发回弹动效（300ms 后复位，连续点击可重复触发）
      this.setData({ favPop: true })
      clearTimeout(this._favPopTimer)
      this._favPopTimer = setTimeout(() => {
        this.setData({ favPop: false })
      }, 300)

      reporter.report(this.properties.userId, this.properties.video.id, 'fav')
    },
```

- [ ] **Step 4: 开发者工具验证动效**

- 编译无报错；
- 点赞瞬间红心放大回弹（约 250ms），收藏同理；
- 连续快速点击 3 次，每次都有回弹（验证 300ms 复位生效）；
- 计数切换与上报行为不变（点赞/收藏各 ±1）。

- [ ] **Step 5: Commit**

```bash
git add frontends/wechat-app/components/action-bar/action-bar.js
git commit -m "feat: 点赞/收藏新增回弹动效"
```

---

### Task 3: design.md 组件描述更新

**Files:**
- Modify: `docs/design.md:1225`

**Interfaces:**
- Consumes: 无。
- Produces: 无（纯文档）。

- [ ] **Step 1: 更新 action-bar 一行描述**

将 `docs/design.md` 第 1225 行：

```markdown
| `components/action-bar` | 点赞/收藏/分享 按钮 + 上报 |
```

替换为：

```markdown
| `components/action-bar` | 点赞/收藏/分享按钮（抖音式 base64 SVG 描边图标 + 激活态彩色实心 + 回弹动效）+ 上报 |
```

- [ ] **Step 2: Commit**

```bash
git add docs/design.md
git commit -m "docs: design.md 更新 action-bar 组件描述"
```

---

### Task 4: 真机验证 + 提交合并

**Files:** 无（验证与 git 操作）

**Interfaces:**
- Consumes: Task 1~3 全部产物。
- Produces: 单一合并提交 `feat: feed 操作栏抖音化改版（SVG 图标 + 回弹动效）`。

- [ ] **Step 1: 真机预览验证（需用户配合扫码）**

微信开发者工具 → 预览 → 手机扫码，iOS 与 Android 各验证一次（spec §6 的 SVG data-URI 兼容性风险点）：

- [ ] 白描边心形/星形/弧形箭头渲染正常（重点：Android 真机上 `background-image` 的 SVG data-URI 是否显示）；
- [ ] 点赞 → 红心 + 回弹；收藏 → 黄星 + 回弹；
- [ ] 连续点击动效可重复触发；
- [ ] 计数与日志上报行为与改版前一致；
- [ ] 图标与左下标题、底部进度条无重叠。

若真机（尤其 Android）图标不显示：按 spec §6 回退，另起 PNG 方案（本次不做，需先与用户确认）。

- [ ] **Step 2: 确认未推送后合并本任务提交**

```bash
git log origin/main..HEAD --oneline   # 输出应为空（本任务提交均未推送；若非空，先征询用户）
git log --oneline -5                  # 找到 Task 1 提交的父提交（即本任务第一个实现提交的上一个，通常是 plan 的 docs 提交）
git reset --soft <上一步找到的父提交>
git commit -m "feat: feed 操作栏抖音化改版（SVG 图标 + 回弹动效）

Co-Authored-By: Claude <noreply@anthropic.com>"
```

合并范围说明：本任务实现类提交（Task 1~3）合并为一个 `feat:` 提交；此前已单独提交的 spec/plan 文档（`4ef7c98` 等 docs 提交）保持独立，不与 feat 混入。

- [ ] **Step 3: 复核**

```bash
git log --oneline -3   # 应为: feat 合并提交、plan docs 提交、spec docs 提交
git status             # 工作区干净
```
