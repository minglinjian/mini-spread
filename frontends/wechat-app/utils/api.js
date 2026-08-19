/**
 * HTTP 请求封装
 * 所有请求统一走 Nginx 反向代理，不再区分服务端口
 *
 * 用法:
 *   api.call('POST', '/api/user/login', {code})
 *   api.call('GET', '/api/video/recommend?page=1&size=4')
 *   api.call('POST', '/api/log/action', {videoId, action})
 *
 * 鉴权:
 * - 自动附 Authorization: Bearer <token>（实时读 utils/token.js）
 * - 401 → 若被拒的仍是当前 token 则清除 → 走 app.runLoginFlow 静默重登
 *   （防抖: 并发 401 共享同一重登 Promise）→ 重登成功后原请求自动重试一次；失败原样 reject
 * - /api/user/login 自身的 401 不触发自动重登（重试由状态机 loginAttempts 控制，避免重入）
 */
const config = require('../config')
const token = require('./token')

/** 并发 401 共享的重登 Promise（null = 无进行中的重登） */
let reloginPromise = null

/**
 * 静默重登（防抖）: 并发 401 复用同一个 Promise
 * @returns {Promise<boolean>} 重登后是否拿到了新 token
 */
function relogin() {
  if (!reloginPromise) {
    reloginPromise = new Promise((resolve) => {
      const app = getApp()
      if (!app || typeof app.runLoginFlow !== 'function') {
        resolve(false)
        return
      }
      // runLoginFlow 内部兜底永不 reject；以「是否拿到新 token」作为成功判定
      app.runLoginFlow(false).then(() => {
        resolve(!!token.getToken())
      }).catch(() => resolve(false))
    }).then(ok => {
      reloginPromise = null // 完成后释放，下一次 401 新建
      return ok
    })
  }
  return reloginPromise
}

/**
 * 通用请求方法
 * 自动携带 Authorization: Bearer <token>
 * @param {string} method  HTTP 方法: GET | POST | PUT
 * @param {string} path    接口路径（含 /api/ 前缀）
 * @param {object} data    请求参数
 * @returns {Promise}
 */
function call(method, path, data) {
  return new Promise((resolve, reject) => {
    const currentToken = token.getToken()

    const header = {
      'Content-Type': 'application/json'
    }
    if (currentToken) {
      header.Authorization = 'Bearer ' + currentToken
    }

    wx.request({
      url: config.baseUrl + path,
      method: method,
      data: method === 'GET' ? undefined : data,
      timeout: config.requestTimeout || 10000,
      header: header,
      success: (res) => {
        if (res.statusCode === 200 && res.data && res.data.code === 200) {
          resolve(res.data.data)
          return
        }

        // 401: 静默重登后原请求重试一次（登录接口自身除外）
        if (res.statusCode === 401 && path !== '/api/user/login') {
          // 仅当被拒的仍是当前 token 才清除——并发的迟到 401（带着旧 token 在途）
          // 不能清掉别的请求刚重登换好的新 token，否则触发多余重登并白烧会话限额
          if (token.getToken() === currentToken) {
            token.clearToken()
          }
          relogin().then(ok => {
            if (!ok) {
              console.error('401 重登失败:', path, res.data)
              reject(res.data)
              return
            }
            call(method, path, data).then(resolve).catch(reject)
          })
          return
        }

        console.error('API error:', path, res)
        reject(res.data)
      },
      fail: (err) => {
        console.error('Request failed:', path, err)
        reject(err)
      }
    })
  })
}

module.exports = { call }
