/**
 * 微信小程序入口
 *
 * userId 获取状态机（3 态 + 拦截分支）:
 *   USER_ID_EXISTS — 终态: 已获取 userId，永久停止轮询
 *   ANONYMOUS      — visitorId 模式: userId=null，正常刷视频（推荐仅靠 visitorId 去重）
 *   POLLING        — 前台每 pollIntervalMs(30s) 单次尝试获取
 *   LOGIN_BLOCKED  — 拦截态: userId 与 visitorId 皆无 → 不轮询，页面提示"重新登录"
 *
 * 启动流程:
 * 1. await visitor.ensureVisitorId() — 顺序等待访客ID就绪；生成失败 → visitorId 为空，继续启动
 * 2. 查缓存 userId → 命中直接恢复（终态，不产生登录日志）；未命中走快速获取链路
 * 3. 快速获取: 单飞 attemptLogin()（在途请求复用同一个 Promise），
 *    最多 1 + loginRetryCount 次（微信 code 一次性，每次重试前重新 wx.login）
 * 4. 耗尽仍失败 → 有 visitorId: 静默进入 visitorId 模式 + ensurePolling() 启动 30s 轮询
 *                两者皆无: blockForLogin() 拦截（不启动轮询），页面提示"重新登录"
 *
 * 生命周期:
 *   onHide: 清轮询定时器（视频业务不受影响，不再请求 userId）
 *   onShow: 有 userId → 不动；无 userId → 立即尝试 1 次（补偿，不等 30s 定时器）
 *           失败 → 有 visitorId 则 ensurePolling()（幂等: 已有定时器则不动）
 *                  两者皆无则 blockForLogin() 拦截
 *
 * 拦截态"重新登录"（retryLogin）: 先重试 visitor.ensureVisitorId()（可能瞬时失败），再走快速链路
 *   成功 → saveUserId 解锁；失败但 visitorId 恢复 → 回落 visitorId 模式 + 轮询；仍皆无 → 保持拦截
 */
const config = require('./config')
const api = require('./utils/api')
const reporter = require('./utils/reporter')
const visitor = require('./utils/visitor')

App({
  globalData: {
    userId: null,
    loginBlocked: false,  // 无身份拦截态: userId 与 visitorId 皆无
    baseUrl: null  // 各服务地址见 config.js
  },

  _pollTimer: null,     // userId 轮询定时器（onHide 清除）
  _loginPromise: null,  // 单飞: 在途登录请求复用同一个 Promise

  async onLaunch() {
    // 顺序等待访客ID就绪；生成失败 → visitorId 为空，业务不受影响
    await visitor.ensureVisitorId()
    this.afterVisitorReady()
  },

  /**
   * 访客ID就绪后的启动流程: 恢复缓存 userId 或走快速获取链路
   */
  afterVisitorReady() {
    // 先从本地缓存获取 userId（避免重复登录，不产生登录日志）
    const cachedUserId = wx.getStorageSync('userId')
    if (cachedUserId) {
      this.globalData.userId = cachedUserId
      console.log('从缓存恢复 userId:', cachedUserId)
      return
    }

    this.quickLogin()
  },

  /**
   * 快速获取链路: 单飞 attemptLogin()，最多 1 + loginRetryCount 次
   * 耗尽 → 有 visitorId 进入 visitorId 模式 + 轮询；两者皆无 → 拦截
   */
  async quickLogin() {
    const maxAttempts = 1 + (config.loginRetryCount || 0)

    for (let attempt = 1; attempt <= maxAttempts; attempt++) {
      try {
        await this.attemptLogin()
        return  // 成功已在 attemptLogin 内部 saveUserId
      } catch (err) {
        console.warn('快速获取失败 (' + attempt + '/' + maxAttempts + '):', err)
      }
    }

    // 耗尽 → 有 visitorId 进入 visitorId 模式 + 轮询；两者皆无 → 拦截（不启动轮询）
    if (!visitor.getVisitorId()) {
      this.blockForLogin()
      return
    }

    this.globalData.loginBlocked = false
    this.ensurePolling()
    this._notifyPage('onLoginReady')  // 从拦截态回落 visitorId 模式时解锁页面
  },

  /**
   * 无身份拦截: userId 与 visitorId 都没有 → 不启动轮询，通知页面提示重新登录
   */
  blockForLogin() {
    if (this.globalData.loginBlocked) return

    this.globalData.loginBlocked = true
    console.warn('userId 与 visitorId 均获取失败，进入拦截态')
    this._notifyPage('onLoginBlocked')
  },

  /**
   * 拦截态"重新登录": 先重试 visitorId 生成（可能上次瞬时失败），再走快速链路
   */
  async retryLogin() {
    await visitor.ensureVisitorId()
    this.quickLogin()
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
   * 单次登录尝试（单飞）: 在途请求复用同一个 Promise，不并发
   * wx.login 拿一次性 code → POST /api/user/login
   * @returns {Promise<number>} 成功返回 userId
   */
  attemptLogin() {
    // 已拿到 userId（如 onShow 补偿先于快速链路成功）→ 不再发请求
    if (this.globalData.userId) return Promise.resolve(this.globalData.userId)

    // 单飞: 在途请求直接复用
    if (this._loginPromise) return this._loginPromise

    this._loginPromise = new Promise((resolve, reject) => {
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

    // 请求结束后释放单飞锁（无论成败），允许下一次尝试
    this._loginPromise.then(
      () => { this._loginPromise = null },
      () => { this._loginPromise = null }
    )

    return this._loginPromise
  },

  /**
   * 登录成功统一处理: 写 globalData + Storage + 上报 login + 停轮询
   */
  saveUserId(userId, isNew) {
    this.globalData.userId = userId
    this.globalData.loginBlocked = false
    wx.setStorageSync('userId', userId)
    console.log('登录成功: userId=' + userId + ', isNew=' + isNew)
    this.stopPolling()

    // 上报登录日志（t_login_log）
    reporter.report(userId, null, 'login')

    // 解锁拦截态页面
    this._notifyPage('onLoginReady')
  },

  /**
   * 启动前台轮询（幂等）: 每 pollIntervalMs 单次 attemptLogin()，失败不内部重试
   */
  ensurePolling() {
    if (this._pollTimer) return

    const interval = config.pollIntervalMs || 30000
    this._pollTimer = setInterval(() => {
      this.attemptLogin().catch(err => {
        console.warn('轮询获取失败，等待下一周期:', err)
      })
    }, interval)
  },

  /**
   * 停止轮询: onHide / 登录成功时调用
   */
  stopPolling() {
    if (this._pollTimer) {
      clearInterval(this._pollTimer)
      this._pollTimer = null
    }
  },

  /**
   * 进入后台: 停止轮询（视频业务不受影响，不再请求 userId）
   */
  onHide() {
    this.stopPolling()
  },

  /**
   * 回到前台: 有 userId 不动；无 userId 立即补偿 1 次（不等 30s 定时器）
   * 失败 → 有 visitorId 恢复轮询；两者皆无 → 拦截
   */
  onShow() {
    if (this.globalData.userId) return

    this.attemptLogin().catch(err => {
      console.warn('onShow 补偿登录失败:', err)
      if (!visitor.getVisitorId()) {
        this.blockForLogin()   // 两者皆无 → 拦截而非轮询
      } else {
        this.ensurePolling()
      }
    })
  }
})
