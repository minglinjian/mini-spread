/**
 * 微信小程序入口
 *
 * 凭证状态机（每次打开走一遍，冷启动与 401 重登共用）:
 *   有 token       — 终态（缓存恢复或获取成功；不校验 exp，401 时再重登）
 *   BLOCKED        — 拦截态: 无 token，可手动重试（额度 = 会话剩余限额）
 *   BLOCKED_PERMANENT — 永久拦截态: 登录请求达到本次打开总限额，不再尝试（下次打开重置）
 *
 * 登录次数限额（每次打开硬上限）:
 *   _loginAttemptCount 随冷启动清零；每次发出登录请求 +1（成功后不清零，防
 *   「成功 → 马上 401 → 再重登」循环）；达到 maxLoginAttemptsPerSession 后
 *   不再发起任何登录请求，直接 BLOCKED_PERMANENT。
 *
 * 登录是一次请求: POST /api/user/login {code}，服务端内部决策签发
 * user token（code 有效）或 visitor token（code 无效/为空回落）。
 */
const config = require('./config')
const api = require('./utils/api')
const reporter = require('./utils/reporter')
const token = require('./utils/token')

App({
  globalData: {
    loginBlocked: false,       // 拦截态: 无 token
    blockedPermanently: false  // 永久拦截态: 会话登录限额耗尽（按钮置灰）
  },

  _loginAttemptCount: 0,  // 本次打开的登录请求总计数（冷启动清零）
  _loginRunning: false,   // 链路运行中标志（防按钮连点重入）
  _loginPromise: null,    // 进行中的登录流程 Promise（并发调用加入同一份流程）

  onLaunch() {
    this.runLoginFlow(false)
  },

  /**
   * 统一登录链路（启动自动流程、拦截态手动重试、api.js 401 重登共用）
   * @param {boolean} isManualRetry 是否手动重试（拦截态「再试一次」）
   */
  /**
   * 统一登录链路（启动自动流程、拦截态手动重试、api.js 401 重登共用）
   * 防重入: 链路运行中返回进行中的 Promise（并发调用**加入**同一份流程，
   * 而不是直接丢弃——否则首屏请求 401 撞上启动流程会被误判「重登失败」而报错）
   * @param {boolean} isManualRetry 是否手动重试（拦截态「再试一次」）
   * @returns {Promise} 流程完成时 resolve（内部兜底永不 reject）
   */
  runLoginFlow(isManualRetry) {
    if (this._loginRunning) return this._loginPromise
    this._loginRunning = true
    this._loginPromise = this._runLoginFlowInternal(isManualRetry)
    this._loginPromise.then(
      () => this._finishLoginFlow(),
      () => this._finishLoginFlow()
    )
    return this._loginPromise
  },

  /**
   * 登录链路主体（由 runLoginFlow 包装防重入，勿直接调用）
   */
  async _runLoginFlowInternal(isManualRetry) {
    try {
      // ① 查缓存 token: 命中直接恢复（跳过网络获取，不产生登录日志）→ 终态
      // 注意: 此刻页面尚未创建，_notifyPage 必然落空——页面就绪由 onLoad 独立检查
      // globalData/token 兜底（时序防御，勿依赖此处的通知）
      if (token.getToken()) {
        this._clearBlock()
        console.log('从缓存恢复 token')
        this._notifyPage('onLoginReady')
        return
      }

      // ② 单次请求获取凭证，最多 loginAttempts 轮（每轮重新 wx.login 取新 code）
      const maxRounds = config.loginAttempts || 2
      for (let round = 1; round <= maxRounds; round++) {
        try {
          await this.attemptLogin()
          return // 成功已在 attemptLogin 内 saveToken
        } catch (err) {
          console.warn('获取凭证失败 (' + round + '/' + maxRounds + '):', err)
        }
      }

      // ③ 全部失败且无 token → 拦截（限额判定在 blockForLogin 内）
      this.blockForLogin(isManualRetry)
    } catch (err) {
      // 兜底: 链路内同步异常（如 Storage 读写抛错）也进入拦截视图，不留白屏
      console.error('登录链路异常:', err)
      this.blockForLogin(isManualRetry)
    }
  },

  /**
   * 登录流程结束复位（成功与失败分支共用）
   */
  _finishLoginFlow() {
    this._loginRunning = false
    this._loginPromise = null
  },

  /**
   * 拦截态「再试一次」: 重走完整登录链路（含缓存复查）
   * 会话限额耗尽 → 不再响应（按钮已置灰，此处为程序化防御）
   */
  retryLogin() {
    if (this.globalData.blockedPermanently) return
    if (this._loginAttemptCount >= (config.maxLoginAttemptsPerSession || 5)) return
    this.runLoginFlow(true)
  },

  /**
   * 无凭证拦截: 登录请求达到本次打开总限额 → 永久拦截（按钮置灰），否则可手动重试
   */
  blockForLogin(isManualRetry) {
    if (this._loginAttemptCount >= (config.maxLoginAttemptsPerSession || 5)) {
      this.globalData.loginBlocked = true
      this.globalData.blockedPermanently = true
      console.warn('登录请求达到本次打开限额，永久拦截')
      this._notifyPage('onLoginBlockedPermanently')
      return
    }

    this.globalData.blockedPermanently = false
    if (this.globalData.loginBlocked) return // 重复拦截: 页面状态已就绪，无需再通知

    this.globalData.loginBlocked = true
    console.warn('未获取到 token，进入拦截态')
    this._notifyPage('onLoginBlocked')
  },

  /**
   * 解除拦截态（缓存恢复 / 获取凭证成功共用）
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
   * 单次获取凭证: wx.login 拿 code → POST /api/user/login（一次请求，服务端决策 token 类型）
   * @returns {Promise} 成功 resolve（token 已存）
   */
  attemptLogin() {
    // 会话限额检查: 超限直接失败（BLOCKED_PERMANENT 判定在 blockForLogin）
    if (this._loginAttemptCount >= (config.maxLoginAttemptsPerSession || 5)) {
      return Promise.reject(new Error('登录请求达到本次打开上限'))
    }
    // 发出前计数（成功后不清零，防「成功 → 马上 401 → 再重登」循环绕过限额）
    this._loginAttemptCount++

    return new Promise((resolve, reject) => {
      wx.login({
        success: (res) => {
          const code = res.code || ''
          api.call('POST', '/api/user/login', { code: code })
            .then(data => {
              this.saveToken(data.token, data.isNew)
              resolve()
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
   * 获取凭证成功统一处理: 存 token + 上报 login（仅 user 模式）+ 解锁拦截态
   */
  saveToken(tokenStr, isNew) {
    token.saveToken(tokenStr)
    this._clearBlock()

    const identity = token.getIdentity()
    console.log('获取凭证成功: type=' + (identity ? identity.type : '未知') + ', isNew=' + isNew)

    // 上报登录日志（type=user 才上报，现行为保留: visitor 模式不产生登录日志；
    // 身份由服务端从 token 解析，客户端无需传）
    if (identity && identity.type === 'user') {
      reporter.report(0, 'login')
    }

    // 解锁拦截态页面
    this._notifyPage('onLoginReady')
  }
})
