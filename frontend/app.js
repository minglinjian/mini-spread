/**
 * 微信小程序入口
 *
 * 启动流程:
 * 1. wx.login 获取 code
 * 2. 调用户服务登录 → 获取 userId
 * 3. 存储 userId 到 globalData 和 Storage
 */
const config = require('./config')
const api = require('./utils/api')

App({
  globalData: {
    userId: null,
    baseUrl: null  // 各服务地址见 config.js
  },

  onLaunch() {
    // 先从本地缓存获取 userId（避免重复登录）
    const cachedUserId = wx.getStorageSync('userId')
    if (cachedUserId) {
      this.globalData.userId = cachedUserId
      console.log('从缓存恢复 userId:', cachedUserId)
      return
    }

    // 调微信登录
    wx.login({
      success: (res) => {
        if (res.code) {
          this.doLogin(res.code)
        } else {
          console.error('wx.login 失败:', res.errMsg)
        }
      },
      fail: (err) => {
        console.error('wx.login 调用失败:', err)
      }
    })
  },

  /**
   * 调用用户服务登录
   * POST /api/user/login
   */
  doLogin(code) {
    api.callUser('POST', '/api/user/login', { code })
      .then(data => {
        this.globalData.userId = data.userId
        wx.setStorageSync('userId', data.userId)
        console.log('登录成功: userId=' + data.userId + ', isNew=' + data.isNew)
      })
      .catch(err => {
        console.error('登录失败:', err)
      })
  }
})
