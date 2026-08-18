# 小程序登录逻辑简化实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将小程序 userId 获取状态机简化为「每次打开走一遍：缓存恢复 → 尝试获取 → visitorId 兜底 → 拦截 + 限次手动重试」，删除 30s 轮询与 onShow 补偿。

**Architecture:** 重写 `app.js` 为单一 `runLoginFlow()` 链路（启动自动流程与拦截态手动重试共用，`_loginRunning` 防重入），4 态状态机；拦截视图按钮超限置灰禁用。纯小程序前端改动 + `docs/design.md` 同步，后端零改动。

**Tech Stack:** 微信小程序原生 JS（无 npm 构建、无自动化测试）；CommonJS 模块。

**Spec:** `docs/superpowers/specs/2026-08-18-simplify-login-design.md`（本计划依据该 spec，执行时对照阅读）

## Global Constraints

- 小程序端所有用户可见文案不得出现「登录」字样（代码注释、console 日志、变量名不受此限）
- 拦截提示文案「请求异常，请稍后重试」不变；按钮文字为「再试一次」
- 后端零改动；`utils/visitor.js` / `utils/api.js` / `utils/reporter.js` 零改动
- 仓库无自动化测试惯例，本任务不新增测试；验证方式：`node --check` 语法检查 + 微信开发者工具手动场景
- 全库注释、文档、UI 文案、commit message 均为中文；commit 遵循 conventional commits
- 提交纪律：任务内多个提交，任务完成后合并为一个（本计划最后一步）；合并前确认未推送（`git log origin/main..HEAD` 非空 = 存在本地未推送提交，可安全重写；为空 = 已全部推送，先征询用户）
- 配置语义：`loginAttempts` = 拿取 userId **总尝试次数**（默认 2）；`manualRetryLimit` = 拦截态手动重试**轮数上限**（默认 2）
- Java 8 / Spring Boot 2.7 约束不涉及（本任务不触碰后端）

---

### Task 1: config.js + app.js 状态机重写

**Files:**
- Modify: `frontends/wechat-app/config.js`（整文件）
- Modify: `frontends/wechat-app/app.js`（整文件）

**Interfaces:**
- Consumes: `utils/visitor.js` 的 `ensureVisitorId()` / `getVisitorId()`；`utils/api.js` 的 `call()`；`utils/reporter.js` 的 `report()`
- Produces（Task 2 依赖，签名不可变）:
  - `getApp().retryLogin()` — 拦截态「再试一次」入口
  - `globalData.userId` / `globalData.loginBlocked` / `globalData.blockedPermanently`（均为初始态: null / false / false）
  - 页面回调（app 经 `_notifyPage` 调用，页面须实现）: `onLoginReady()`（解锁）、`onLoginBlocked()`（进入拦截）、`onLoginBlockedPermanently()`（永久拦截，按钮置灰）
  - `config.loginAttempts`（默认 2）、`config.manualRetryLimit`（默认 2）；`config.loginRetryCount` / `config.pollIntervalMs` 已删除

- [ ] **Step 1: 重写 config.js**

用以下内容整体替换 `frontends/wechat-app/config.js`：

```js
/**
 * 后端服务地址配置
 *
 * 开发环境: 本地 Docker — http://localhost (Nginx 反向代理)
 * 生产环境: CVM Nginx — https://api.example.com
 *
 * 微信小程序需将 baseUrl 添加到后台 request 合法域名列表。
 */
module.exports = {
  // 统一入口（Nginx 反向代理后不再区分端口）
  // 必须用 https：nginx 80 端口 301 跳 https，POST 请求跟随后会被降级成 GET
  baseUrl: 'https://api.flowyflix.com',

  // wx.request 请求超时（毫秒）
  requestTimeout: 10000,

  // 拿取 userId 总尝试次数（每次失败重试前重新 wx.login 获取新 code）
  loginAttempts: 2,

  // 拦截态手动重试轮数上限（超过后本次打开永久拦截，下次打开重置）
  manualRetryLimit: 2,

  // 推荐接口每页请求条数（feed 流分页 size）
  feedSize: 4,

  // 访客ID长度（BASE62 字符数，12 位 ≈ 71bit 熵）
  visitorIdLength: 12
}
```

- [ ] **Step 2: 重写 app.js**

用以下内容整体替换 `frontends/wechat-app/app.js`：

```js
/**
 * 微信小程序入口
 *
 * 身份获取状态机（4 态，每次打开走一遍）:
 *   LOGGED_IN          — 终态: 已拿到 userId（缓存恢复或网络获取成功）
 *   VISITOR            — 终态: userId 无但有 visitorId，正常刷视频（推荐仅靠 visitorId 去重）
 *   BLOCKED            — 拦截态: 两者皆无，可手动重试（≤ manualRetryLimit 轮）
 *   BLOCKED_PERMANENT  — 永久拦截态: 手动重试耗尽，本次打开不再尝试（下次打开重置）
 *
 * 启动流程（onLaunch → runLoginFlow）:
 * 1. 查缓存 userId → 命中直接恢复（不发请求、不产生登录日志）→ LOGGED_IN
 * 2. 未命中 → 串行尝试获取 userId，最多 loginAttempts 次
 *    （code 一次性，每次重试前重新 wx.login）
 * 3. 均失败 → 获取 visitorId（先查缓存，没有再生成）
 *    有 → VISITOR；无 → BLOCKED
 *
 * 拦截态「再试一次」（retryLogin）: 重走 runLoginFlow 完整链路（防重入）
 *   手动重试失败轮数 ≥ manualRetryLimit → BLOCKED_PERMANENT（按钮置灰，本次打开不再响应）
 *
 * 已删除: 30s 轮询、onShow 补偿（onHide/onShow 钩子整体移除）
 */
const config = require('./config')
const api = require('./utils/api')
const reporter = require('./utils/reporter')
const visitor = require('./utils/visitor')

App({
  globalData: {
    userId: null,
    loginBlocked: false,       // 拦截态: userId 与 visitorId 皆无
    blockedPermanently: false, // 永久拦截态: 手动重试耗尽（按钮置灰）
    baseUrl: null  // 各服务地址见 config.js
  },

  _manualRetriesUsed: 0,  // 手动重试失败轮数（每次冷启动重置）
  _loginRunning: false,   // 链路运行中标志（防按钮连点重入）

  onLaunch() {
    this.runLoginFlow(false)
  },

  /**
   * 统一登录链路（启动自动流程与拦截态手动重试共用）
   * @param {boolean} isManualRetry 是否手动重试（拦截态「再试一次」）
   */
  async runLoginFlow(isManualRetry) {
    // 防重入: 链路运行中忽略再次触发（按钮连点）
    if (this._loginRunning) return
    this._loginRunning = true
    try {
      // ① 查缓存 userId: 命中直接恢复（跳过网络获取，不产生登录日志）
      const cachedUserId = wx.getStorageSync('userId')
      if (cachedUserId) {
        this.globalData.userId = cachedUserId
        this._clearBlock()
        console.log('从缓存恢复 userId:', cachedUserId)
        this._notifyPage('onLoginReady')
        return
      }

      // ② 串行尝试获取 userId，最多 loginAttempts 次
      const maxAttempts = config.loginAttempts || 2
      for (let attempt = 1; attempt <= maxAttempts; attempt++) {
        try {
          await this.attemptLogin()
          return  // 成功已在 attemptLogin 内部 saveUserId
        } catch (err) {
          console.warn('获取 userId 失败 (' + attempt + '/' + maxAttempts + '):', err)
        }
      }

      // ③ 均失败 → 获取 visitorId（先查缓存，没有再生成）
      const visitorId = await visitor.ensureVisitorId()
      if (visitorId) {
        // VISITOR 模式: 本次打开不再尝试获取 userId
        this._clearBlock()
        console.log('进入 visitorId 模式:', visitorId)
        this._notifyPage('onLoginReady')
        return
      }

      // 两者皆无 → 拦截（手动重试计数在 blockForLogin 内处理）
      this.blockForLogin(isManualRetry)
    } finally {
      this._loginRunning = false
    }
  },

  /**
   * 拦截态「再试一次」: 重走完整登录链路（含缓存复查、visitorId 重试生成）
   * 手动重试失败轮数 ≥ manualRetryLimit 后按钮置灰，本次打开不再响应
   */
  retryLogin() {
    this.runLoginFlow(true)
  },

  /**
   * 无身份拦截: userId 与 visitorId 都没有
   * isManualRetry=true 手动重试失败 → 计数 +1；false 启动自动流程 → 计数清零
   * 计数 ≥ manualRetryLimit → 永久拦截（按钮置灰），本次打开不再响应
   */
  blockForLogin(isManualRetry) {
    this._manualRetriesUsed = isManualRetry ? this._manualRetriesUsed + 1 : 0

    if (this._manualRetriesUsed >= (config.manualRetryLimit || 2)) {
      this.globalData.loginBlocked = true
      this.globalData.blockedPermanently = true
      console.warn('手动重试次数耗尽，本次打开永久拦截')
      this._notifyPage('onLoginBlockedPermanently')
      return
    }

    this.globalData.blockedPermanently = false
    if (this.globalData.loginBlocked) return  // 重复拦截: 页面状态已就绪，无需再通知

    this.globalData.loginBlocked = true
    console.warn('userId 与 visitorId 均获取失败，进入拦截态')
    this._notifyPage('onLoginBlocked')
  },

  /**
   * 解除拦截态（缓存恢复 / visitorId 模式 / 获取 userId 成功共用）
   */
  _clearBlock() {
    this.globalData.loginBlocked = false
    this.globalData.blockedPermanently = false
  },

  /**
   * 通知当前页面（当前仅首页监听登录状态）
   */
  _notifyPage(method) {
    const pages = getCurrentPages()
    const page = pages[pages.length - 1]
    if (page && typeof page[method] === 'function') {
      page[method]()
    }
  },

  /**
   * 单次获取 userId: wx.login 拿一次性 code → POST /api/user/login
   * @returns {Promise<number>} 成功返回 userId
   */
  attemptLogin() {
    return new Promise((resolve, reject) => {
      wx.login({
        success: (res) => {
          if (!res.code) {
            reject(new Error('wx.login 未返回 code: ' + res.errMsg))
            return
          }
          api.call('POST', '/api/user/login', { code: res.code })
            .then(data => {
              this.saveUserId(data.userId, data.isNew)
              resolve(data.userId)
            })
            .catch(reject)
        },
        fail: (err) => {
          reject(new Error('wx.login 调用失败: ' + (err && err.errMsg)))
        }
      })
    })
  },

  /**
   * 获取 userId 成功统一处理: 写 globalData + Storage + 上报 login + 解锁拦截态
   */
  saveUserId(userId, isNew) {
    this.globalData.userId = userId
    this._clearBlock()
    wx.setStorageSync('userId', userId)
    console.log('获取 userId 成功: userId=' + userId + ', isNew=' + isNew)

    // 上报登录日志（t_login_log）
    reporter.report(userId, null, 'login')

    // 解锁拦截态页面
    this._notifyPage('onLoginReady')
  }
})
```

删除项对照（相对旧版）: `_pollTimer` / `_loginPromise` / `afterVisitorReady` / `quickLogin` / `ensurePolling` / `stopPolling` / `onHide` / `onShow` / `attemptLogin` 中的单飞与「已拿到 userId 不再发请求」守卫（新模型无并发入口）。

- [ ] **Step 3: 语法检查**

Run: `cd frontends/wechat-app && node --check config.js && node --check app.js`
Expected: 无输出（通过）

- [ ] **Step 4: 提交**

```bash
git add frontends/wechat-app/config.js frontends/wechat-app/app.js
git commit -m "feat: 简化登录状态机（app.js 统一链路 + 配置调整）"
```

---

### Task 2: pages/index 拦截 UI

**Files:**
- Modify: `frontends/wechat-app/pages/index/index.js`
- Modify: `frontends/wechat-app/pages/index/index.wxml`
- Modify: `frontends/wechat-app/pages/index/index.wxss`

**Interfaces:**
- Consumes（Task 1 产出）: `getApp().retryLogin()`、`globalData.loginBlocked` / `globalData.blockedPermanently`、回调 `onLoginReady` / `onLoginBlocked` / `onLoginBlockedPermanently`
- Produces: 拦截视图完整交互（提示文字 + 「再试一次」按钮，超限置灰）

- [ ] **Step 1: index.js 修改**

4 处编辑：

1) 头部注释（第 11-13 行）替换：

```js
 * userId 获取由 app.js 状态机负责（每次打开走一遍: 缓存恢复 / 尝试获取 /
 * visitorId 兜底 / 拦截 + 手动重试），页面不参与: 无 userId 也加载推荐（仅
 * visitorId 去重），每次加载实时读最新 userId，迟到获取不打扰当前列表。
```

2) data 增加 `blockedPermanently` 字段，`onLoad` 同步 app 侧状态：

```js
    /** 无身份拦截态（userId 与 visitorId 皆无时由 app 通知进入） */
    loginBlocked: false,

    /** 永久拦截态（手动重试耗尽，按钮置灰） */
    blockedPermanently: false,
```

```js
  onLoad() {
    // 请求代次：用于丢弃过期响应（拦截解锁后的补偿重载会使在途请求失效）
    this._requestSeq = 0

    // 同步 app 侧拦截状态（极端时序下通知可能先于页面就绪）
    const app = getApp()
    this.setData({
      loginBlocked: app.globalData.loginBlocked,
      blockedPermanently: app.globalData.blockedPermanently
    })

    // 无 userId 也加载（visitorId 模式），userId 获取交给 app.js 状态机
    this.loadVideos()
  },
```

3) 三个回调替换/新增：

```js
  /**
   * app 通知: 进入无身份拦截态（userId 与 visitorId 都没有）
   */
  onLoginBlocked() {
    this.setData({ loginBlocked: true, blockedPermanently: false })
  },

  /**
   * app 通知: 手动重试次数耗尽，本次打开永久拦截（按钮置灰）
   */
  onLoginBlockedPermanently() {
    this.setData({ blockedPermanently: true })
  },

  /**
   * app 通知: 获取 userId 成功或回落 visitorId 模式，解锁拦截态
   */
  onLoginReady() {
    this.setData({ loginBlocked: false, blockedPermanently: false })
    if (!this.data.videos.length) {
      this.loadVideos()
    }
  },

  /**
   * 拦截态点击"再试一次" — 交给 app 重走完整登录链路（手动重试计数在 app 侧）
   */
  onRetryLogin() {
    getApp().retryLogin()
  },
```

4) 注释措辞统一（`_requestSeq` 相关两处，把「登录补偿重载」改为「拦截解锁后的补偿重载」）：

- `// 请求代次：响应回来时若期间已有更新的请求（如登录补偿重载），丢弃本次响应`
  → `// 请求代次：响应回来时若期间已有更新的请求（如拦截解锁后的补偿重载），丢弃本次响应`
- `// 过期响应：期间发生过登录补偿重载等更新请求，直接丢弃`
  → `// 过期响应：期间发生过拦截解锁后的补偿重载等更新请求，直接丢弃`

- [ ] **Step 2: index.wxml 修改**

拦截视图（第 12-16 行）替换为：

```xml
  <!-- 无身份拦截（userId 和 visitorId 都没有，重试成功前不进入视频流） -->
  <view wx:elif="{{loginBlocked}}" class="empty">
    <text>请求异常，请稍后重试</text>
    <button class="retry-login-btn" disabled="{{blockedPermanently}}" bindtap="onRetryLogin">再试一次</button>
  </view>
```

- [ ] **Step 3: index.wxss 修改**

`.retry-login-btn` 注释改为「再试一次按钮（无身份拦截态）」，并在其后追加禁用态样式（自定义 class 会覆盖微信原生 disabled 样式，需显式置灰以保证永久拦截态可见区分）：

```css
/* 再试一次按钮禁用态（重试次数耗尽，本次打开永久拦截） */
.retry-login-btn[disabled] {
  color: rgba(255, 255, 255, 0.35);
  background-color: rgba(255, 255, 255, 0.06);
  border-color: rgba(255, 255, 255, 0.35);
}
```

- [ ] **Step 4: 语法检查 + 全端文案检查**

Run:
```bash
cd frontends/wechat-app && node --check pages/index/index.js
grep -rn "登录" frontends/wechat-app --include="*.wxml" | grep -v "<!--"
```
Expected: `node --check` 无输出；第二条 grep 无输出（wxml 可见文案中已无「登录」，注释行除外）

- [ ] **Step 5: 手动场景验证（微信开发者工具，需用户配合）**

按 spec 第 6 节 10 个场景逐项验证：
1. 有缓存 userId：打开 → 直接恢复进 feed，无登录请求发出
2. 无缓存 + 获取成功：打开 → 1 次请求成功 → 进 feed（带 userId），`t_login_log` 落 1 条
3. 无缓存 + 获取失败 + 有/可生成 visitorId：共 2 次请求 → visitor 模式进 feed；全程无轮询请求
4. 无缓存 + 获取失败 + visitorId 生成失败（临时 mock）：→ 拦截视图
5. 拦截态点「再试一次」成功：→ 解锁进 feed
6. 拦截态快速连点按钮：只触发一轮链路（防重入）
7. 两次手动重试均失败：→ 按钮置灰禁用，点击无效
8. 全小程序用户可见文案不含「登录」字样（拦截视图为「请求异常，请稍后重试」+「再试一次」）
9. 永久拦截后杀掉小程序重开：→ 重新走完整流程（计数清零）
10. 后台切前台：无登录请求（onShow 补偿已删）

- [ ] **Step 6: 提交**

```bash
git add frontends/wechat-app/pages/index/
git commit -m "feat: 拦截视图支持限次重试与永久拦截（按钮置灰）"
```

---

### Task 3: docs/design.md 同步

**Files:**
- Modify: `docs/design.md`（4 处）

**Interfaces:**
- Consumes: Task 1/2 的最终行为（状态机、配置项、拦截 UI）

- [ ] **Step 1: config.js 段替换**

`docs/design.md` 中 `### config.js` 下的代码块（约 1106-1123 行）整体替换为：

```js
module.exports = {
  // 统一入口 — Nginx 反向代理后不再区分端口
  baseUrl: 'https://api.example.com',
  // wx.request 超时（毫秒）
  requestTimeout: 10000,

  // 拿取 userId 总尝试次数（每次失败重试前重新 wx.login 取新 code）
  loginAttempts: 2,

  // 拦截态手动重试轮数上限（超过后本次打开永久拦截，下次打开重置）
  manualRetryLimit: 2,

  // 推荐接口每页请求条数（feed 流分页 size）
  feedSize: 4,

  // 访客ID长度（BASE62 字符数，12 位 ≈ 71bit 熵）
  visitorIdLength: 12
}
```

- [ ] **Step 2: app.js 状态机段替换**

`### app.js（启动 + 登录流程）` 下的代码块（约 1158-1187 行，从 `onLaunch (async):` 到结尾 ```）整体替换为：

```js
onLaunch:
  runLoginFlow()   // 每次打开走一遍（不再启动时先确保 visitorId）

runLoginFlow()（启动与手动重试共用，防重入）:
  1. 查缓存 userId → 命中直接恢复（跳过网络获取，不产生登录日志）→ 终态
  2. 未命中 → 串行 attemptLogin()，最多 loginAttempts(2) 次
       wx.login → code → POST /api/user/login
       成功: 存 globalData + Storage + reporter.report(userId, null, 'login')  // 写 t_login_log
       失败: 继续下一次（code 一次性，每次重试重新 wx.login）
  3. 均失败 → 获取 visitorId（先查缓存，没有再生成）
       有 visitorId → visitorId 模式（终态: 本次打开不再尝试 userId）
       两者皆无 → 拦截:
         启动自动流程 → BLOCKED（手动重试计数清零），页面提示"请求异常，请稍后重试"+"再试一次"
         手动重试   → 计数 +1；< manualRetryLimit(2) 保持 BLOCKED；
                      ≥ manualRetryLimit(2) → BLOCKED_PERMANENT（按钮置灰，本次打开永久拦截）

userId 状态机（4 态）:
  LOGGED_IN          — 终态: 已拿到 userId（缓存恢复或网络获取成功）
  VISITOR            — 终态: userId 无但有 visitorId，正常刷视频（推荐仅靠 visitorId 去重）
  BLOCKED            — 拦截态: 两者皆无，可手动重试（≤ manualRetryLimit 轮）
  BLOCKED_PERMANENT  — 永久拦截态: 手动重试耗尽，本次打开不再尝试（下次打开重置）

拦截态"再试一次"（retryLogin）: 重走 runLoginFlow 完整链路（含缓存复查、visitorId 重试生成）
  成功 → 解锁；失败 → 计数 +1；计数耗尽 → 按钮置灰，下次冷启动重置
  拦截态由 app 通知首页（onLoginBlocked / onLoginBlockedPermanently / onLoginReady 回调）

（无 onShow 补偿、无轮询；onHide/onShow 钩子已删除）
```

- [ ] **Step 3: 页面表 pages/index 行替换**

| 旧 | 新 |
|---|---|
| `pages/index` \| swiper 纵向视频流，触底加载，切换时上报曝光；无 userId 也加载推荐（仅 visitorId 去重）；每次加载实时读最新 userId（加载更多自然带上）；userId 与 visitorId 皆无时展示"重新登录"拦截视图（app 通知进入/解锁） | `pages/index` \| swiper 纵向视频流，触底加载，切换时上报曝光；无 userId 也加载推荐（仅 visitorId 去重）；每次加载实时读最新 userId（加载更多自然带上）；userId 与 visitorId 皆无时展示"请求异常，请稍后重试"拦截视图（"再试一次"按钮，手动重试超限后按钮置灰；app 通知进入/解锁） |

- [ ] **Step 4: 核心数据流第 1 段替换**

「## 核心数据流」中第 1 段（约 1222-1229 行）整体替换为：

```
1. 小程序启动
   runLoginFlow（详见「微信小程序前端设计」章节，每次打开走一遍）:
     查缓存 userId → 命中直接恢复（无登录日志）
     未命中 → 串行尝试获取，最多 loginAttempts(2) 次 wx.login → 用户服务 :8081 POST /api/user/login
       → 服务端调 jscode2session → 真实 openId
       → 新用户 INSERT t_user → 返回 userId + isNew
       → 上报 login 日志（t_login_log，含 visitor_id/ip）
     均失败 → 获取 visitorId（先查缓存，没有再生成）→ 有则 visitorId 模式进视频流
     两者皆无 → 拦截态提示"请求异常，请稍后重试"，"再试一次"手动重试 ≤ manualRetryLimit(2) 轮
       超限 → 本次打开永久拦截（按钮置灰），下次打开重新走流程
```

- [ ] **Step 5: 残留检查**

Run:
```bash
grep -n "pollIntervalMs\|loginRetryCount\|重新登录\|30s 轮询\|onShow 补偿" docs/design.md
```
Expected: 无输出（`refreshFeatures` 等无关字样不受影响）

- [ ] **Step 6: 提交 + 合并本任务提交**

```bash
git add docs/design.md
git commit -m "docs: design.md 同步登录状态机简化"
# 合并实现提交为一个（提交纪律；spec/计划文档提交保持独立，项目惯例）
# 合并前确认未推送: git log origin/main..HEAD 非空 = 有未推送提交，可安全重写；
#                  为空 = 已推送，跳过合并、先征询用户
git log --oneline -5        # 确认待合并范围: spec 提交 → 计划提交 → 本任务 3 条实现提交
git reset --soft <计划文档提交 SHA>
git commit -m "feat: 简化小程序登录逻辑（状态机统一链路 + 拦截 UI + 文档）"
```

---

## 完成标准

- [ ] spec 第 6 节 10 个手动场景全部通过（Task 2 Step 5）
- [ ] `node --check` 三个 JS 文件通过；wxml/design.md 文案残留检查无输出
- [ ] 任务提交已合并为单条 commit（`feat: 简化小程序登录逻辑（状态机统一链路 + 拦截 UI + 文档）`）
