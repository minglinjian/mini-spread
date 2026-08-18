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
    } catch (err) {
      // 兜底: 链路内同步异常（如 Storage 读写抛错）也进入拦截视图，不留白屏
      console.error('登录链路异常:', err)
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
    // 永久拦截态不再响应（按钮置灰为 UI 强制，此处为程序化防御）
    if (this.globalData.blockedPermanently) return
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
