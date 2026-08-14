/**
 * 微信小程序入口
 *
 * 启动流程:
 * 1. wx.login 获取 code
 * 2. 调用户服务登录 → 后端用 code 换真实 openId → 获取 userId
 * 3. 存储 userId 到 globalData 和 Storage
 * 4. 登录失败按 config.loginRetryCount 重试
 *    （微信 code 是一次性的，每次重试前必须重新 wx.login 取新 code）
 */
const config = require('./config')
const api = require('./utils/api')
const reporter = require('./utils/reporter')
const uuid = require('./utils/uuid')

App({
  globalData: {
    userId: null,
    baseUrl: null  // 各服务地址见 config.js
  },

  onLaunch() {
    // 确保设备 UUID 存在（首次生成，之后复用），后端日志用其标识设备
    uuid.ensureUuid()

    // 先从本地缓存获取 userId（避免重复登录）
    const cachedUserId = wx.getStorageSync('userId')
    if (cachedUserId) {
      this.globalData.userId = cachedUserId
      console.log('从缓存恢复 userId:', cachedUserId)
      return
    }

    this.startLogin()
  },

  /**
   * 发起登录: wx.login 拿 code → 用户服务换 userId
   * 失败后按配置重试
   */
  startLogin(retryLeft) {
    const maxRetry = config.loginRetryCount || 0
    const left = retryLeft === undefined ? maxRetry : retryLeft

    wx.login({
      success: (res) => {
        if (res.code) {
          this.doLogin(res.code, left)
        } else {
          console.error('wx.login 未返回 code:', res.errMsg)
          this.handleLoginFail(left)
        }
      },
      fail: (err) => {
        console.error('wx.login 调用失败:', err)
        this.handleLoginFail(left)
      }
    })
  },

  /**
   * 登录失败处理: 还有重试次数则重新走 wx.login，否则提示用户
   */
  handleLoginFail(retryLeft) {
    if (retryLeft > 0) {
      this.startLogin(retryLeft - 1)
      return
    }

    wx.showToast({ title: '登录失败，请重试', icon: 'none' })
  },

  /**
   * 调用用户服务登录
   * POST /api/user/login
   */
  doLogin(code, retryLeft) {
    api.call('POST', '/api/user/login', { code })
      .then(data => {
        this.globalData.userId = data.userId
        wx.setStorageSync('userId', data.userId)
        console.log('登录成功: userId=' + data.userId + ', isNew=' + data.isNew)

        // 上报登录日志（t_login_log）
        reporter.report(data.userId, null, 'login')
      })
      .catch(err => {
        console.error('登录失败:', err)
        this.handleLoginFail(retryLeft)
      })
  }
})
