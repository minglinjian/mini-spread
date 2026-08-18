# 小程序登录逻辑简化方案

- 日期：2026-08-18
- 状态：已实现（2026-08-18 归档标注）
- 范围：`frontends/wechat-app`（app.js / config.js / pages/index）+ `docs/design.md`；后端零改动

## 1. 背景与目标

当前 userId 获取状态机复杂度高（快速链路 + 30s 轮询 + onShow 补偿 + 拦截态无限重试），用户要求简化为「每次打开走一遍、失败兜底 visitorId、再失败拦截、手动重试限次」的确定流程。

用户需求原文：

1. 每次用户打开小程序 → 走登录逻辑
2. 尝试 2 次（可配）拿取 user_id
3. user_id 为空 → 生成 visitor_id
4. user_id 和 visitor_id 都为空 → 拦截并提示「请求异常，请稍后重试」
5. 用户点击提示后 → 重新走登录逻辑（最多 2 次可配，超过后本次打开永久拦截，下一次打开小程序再走登录逻辑）
6. 去掉定时获取逻辑

已与用户确认的 4 个决策：

| 问题 | 决策 |
|---|---|
| 缓存 userId | **保留**：启动时缓存命中直接恢复（不发网络请求、不产生登录日志） |
| onShow 补偿 | **一并去掉**（onHide/onShow 钩子整体删除） |
| 永久拦截 UI | 按钮置灰禁用（`button disabled`），提示文字保持不变 |
| 流程顺序 | **按需求字面**：先尝试 user_id，失败再生成 visitor_id（副作用：首次无缓存 visitorId 用户的登录日志 visitor_id 为空） |

## 2. 现状

当前 `app.js` 状态机（3 态 + 拦截分支）：

```
onLaunch → await ensureVisitorId → 查缓存 userId
  ├─ 命中 → 直接恢复（终态）
  └─ 未命中 → quickLogin: 单飞 attemptLogin，最多 1 + loginRetryCount(2) = 3 次
       ├─ 成功 → saveUserId（上报 login 日志）
       ├─ 失败 + 有 visitorId → visitorId 模式 + ensurePolling（30s 轮询）
       └─ 失败 + 两者皆无 → blockForLogin 拦截
onHide → stopPolling
onShow → 无 userId 时立即补偿尝试 1 次（失败按有/无 visitorId 分支）
拦截态 retryLogin → 重试 visitorId 生成 + quickLogin（可无限次手动重试）
```

配置：`loginRetryCount: 2`（失败后重试次数）、`pollIntervalMs: 30000`。

## 3. 总体方案

### 3.1 新状态机（4 态，均为本次打开内的状态）

| 状态 | 含义 | 进入条件 | 是否终态 |
|---|---|---|---|
| LOGGED_IN | 已拿到 userId | 缓存恢复 或 网络登录成功 | 终态 |
| VISITOR | userId 无但有 visitorId，正常刷视频（仅 visitorId 去重） | loginAttempts 次尝试失败 + visitorId 存在/生成成功 | 终态 |
| BLOCKED | 两者皆无，拦截提示，可手动重试 | 两者皆无 | 非终态（手动重试 ≤ manualRetryLimit 轮） |
| BLOCKED_PERMANENT | 手动重试耗尽，本次打开永久拦截（按钮置灰） | 手动重试失败轮数 ≥ manualRetryLimit | 终态（下次冷启动重置） |

### 3.2 统一登录链路 `runLoginFlow()`（启动与手动重试共用）

```
runLoginFlow():
  ① 查缓存 userId（wx.getStorageSync('userId')）
     命中 → 恢复 globalData.userId + 通知页面 onLoginReady → LOGGED_IN，结束
            （不产生登录日志，与现状一致）
  ② 未命中 → 串行尝试获取 user_id，最多 loginAttempts(2) 次:
       wx.login 拿一次性 code → POST /api/user/login
       成功 → saveUserId(userId)（写 Storage + 上报 login + 通知页面）→ LOGGED_IN，结束
       失败 → 继续下一次（code 一次性，每次重试前重新 wx.login）
  ③ loginAttempts 次均失败 → 获取 visitor_id: 先查缓存（Storage），没有再生成
       （即 visitor.ensureVisitorId()，幂等；生成失败返回空）
       成功 → VISITOR 模式: 通知页面 onLoginReady，结束
       失败（空）→ 拦截:
         a. 启动自动流程 → BLOCKED（手动重试计数 _manualRetriesUsed = 0）
            通知页面 onLoginBlocked
         b. 手动重试流程 → _manualRetriesUsed += 1
            < manualRetryLimit(2) → 保持 BLOCKED，通知页面 onLoginBlocked
            ≥ manualRetryLimit(2) → BLOCKED_PERMANENT，通知页面 onLoginBlockedPermanently
```

- 拦截态点击「再试一次」= 走 `runLoginFlow()` 完整链路（含缓存复查、visitorId 重试生成）。
- 防重入：`_loginRunning` 标志，链路运行中再次触发（按钮连点）直接忽略。
- 每次冷启动（onLaunch）重置 `_manualRetriesUsed = 0`，重新走链路。

### 3.3 删除的逻辑

- `ensurePolling` / `stopPolling` / `_pollTimer`（30s 轮询）
- `onHide` / `onShow` 生命周期钩子（补偿 + 清定时器）
- 单飞 `_loginPromise`（原防 onShow/轮询与快速链路并发；新模型唯一入口是 runLoginFlow，串行 await 天然不并发，防重入由 `_loginRunning` 承担）
- config：`loginRetryCount`、`pollIntervalMs`

### 3.4 保留的逻辑

- `saveUserId()`（写 Storage + 上报 login 日志 + 通知页面）
- `_notifyPage()` 页面回调机制
- `visitor.js` / `api.js` / `reporter.js` 零改动
- 拦截提示文案「请求异常，请稍后重试」（现状已是此文案）
- **小程序端所有用户可见文案不得出现「登录」字样**（登录仅为代码内部概念：注释、console 日志、变量名不受此限）。全端排查结果：可见文案中仅拦截按钮「重新登录」一处，改为「再试一次」

### 3.5 config.js

```js
module.exports = {
  baseUrl: 'https://api.flowyflix.com',
  requestTimeout: 10000,
  // 拿取 user_id 总尝试次数（每次失败重试前重新 wx.login 取新 code）
  loginAttempts: 2,
  // 拦截态手动重试轮数上限（超过后本次打开永久拦截，下次打开重置）
  manualRetryLimit: 2,
  feedSize: 4,
  visitorIdLength: 12
}
```

语义变化：`loginRetryCount: 2`（失败后再试 2 次 = 共 3 次）→ `loginAttempts: 2`（总共尝试 2 次）。

### 3.6 pages/index 页面改动

- `index.js`：
  - data 新增 `blockedPermanently: false`
  - `onLoginBlocked()` → `setData({ loginBlocked: true, blockedPermanently: false })`
  - 新增 `onLoginBlockedPermanently()` → `setData({ blockedPermanently: true })`
  - `onLoginReady()` → `setData({ loginBlocked: false, blockedPermanently: false })` + videos 空则 `loadVideos()`
  - `onRetryLogin()` → `getApp().retryLogin()`（不变，防重入在 app 侧）
  - 头部注释：状态机描述「快速获取 → 30s 轮询 → onShow 补偿」更新为「启动走一遍 + 手动重试」
- `index.wxml`：拦截视图按钮加 `disabled="{{blockedPermanently}}"`（微信原生置灰样式）；按钮文字「重新登录」→「再试一次」（可见文案不含「登录」）
- `index.wxss`：按需补充禁用态样式（原生 disabled 样式已置灰，默认不额外加）

### 3.7 docs/design.md 同步

- config.js 段：`loginRetryCount`/`pollIntervalMs` → `loginAttempts`/`manualRetryLimit`
- app.js 状态机段：整体重写为新 4 态描述
- 页面 & 组件表 `pages/index` 行：补充「拦截态手动重试 ≤ 2 轮，超限按钮禁用」
- 核心数据流第 1 段：快速链路 ≤3 次 → ≤loginAttempts 次；「失败 → 30s 轮询」→「失败 → 生成 visitorId 回落 visitor 模式」；拦截态「无限重试」→「手动重试 ≤ manualRetryLimit 轮」
- `index.js` 头部注释（代码内注释，与 3.6 同步）

## 4. 行为变化清单（相对现状）

1. **顺序**：启动先尝试登录、后生成 visitorId（原来相反）
2. **副作用**：无缓存 visitorId 的用户首次登录请求不带 visitor_id → `t_login_log.visitor_id` 为空（后端无约束，不影响）
3. **无轮询**：userId 失败进入 visitor 模式后，本次打开不再自动升级为 userId（下次打开才会重试）
4. **无 onShow 补偿**：回到前台不再尝试登录
5. **手动重试限次**：无限次 → 最多 manualRetryLimit(2) 轮，超限按钮置灰，本次打开永久拦截
6. **自动尝试次数**：共 3 次（1+2 重试）→ 共 2 次（loginAttempts）
7. **缓存恢复不变**：命中直接恢复、不产生登录日志

## 5. 不做的事（明确排除）

- 后端零改动（`/api/user/login` 接口、`t_login_log` 不变）
- 不改拦截提示文案
- 不动 `visitor.js` / `api.js` / `reporter.js`
- 不抽离 app.js 状态机到独立模块（改动规模小，原地简化，diff 聚焦）
- 不新增自动化测试（仓库无测试惯例）

## 6. 验证方式（仓库无自动化测试惯例）

微信开发者工具手动验证场景：

1. 有缓存 userId：打开 → 直接恢复进 feed，无登录请求发出
2. 无缓存 + 登录成功：打开 → 1 次登录请求成功 → 进 feed（带 userId），`t_login_log` 落 1 条
3. 无缓存 + 登录失败 + 有/可生成 visitorId：共 2 次登录请求 → visitor 模式进 feed；确认全程无轮询请求
4. 无缓存 + 登录失败 + visitorId 生成失败（临时 mock）：→ 拦截视图
5. 拦截态点「再试一次」成功：→ 解锁进 feed
6. 拦截态快速连点按钮：只触发一轮链路（防重入）
7. 两次手动重试均失败：→ 按钮置灰禁用，点击无效
8. 全小程序用户可见文案不含「登录」字样（拦截视图为「请求异常，请稍后重试」+「再试一次」）
9. 永久拦截后杀掉小程序重开：→ 重新走完整流程（计数清零）
10. 后台切前台：无登录请求（onShow 补偿已删）
