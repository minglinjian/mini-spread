/**
 * HTTP 请求封装
 * 所有请求统一走 Nginx 反向代理，不再区分服务端口
 *
 * 用法:
 *   api.call('POST', '/api/user/login', {code})
 *   api.call('GET', '/api/video/recommend?userId=1&page=1')
 *   api.call('POST', '/api/log/action', {userId, videoId, action})
 */
const config = require('../config')
const visitor = require('./visitor')

/**
 * 通用请求方法
 * 自动携带访客ID: GET 拼到 URL 参数，POST 放进 body
 * @param {string} method  HTTP 方法: GET | POST | PUT
 * @param {string} path    接口路径（含 /api/ 前缀）
 * @param {object} data    请求参数
 * @returns {Promise}
 */
function call(method, path, data) {
  return new Promise((resolve, reject) => {
    const visitorId = visitor.getVisitorId()

    let url = config.baseUrl + path
    let body = data

    if (visitorId) {
      if (method === 'GET') {
        url += (path.indexOf('?') >= 0 ? '&' : '?') + 'visitorId=' + visitorId
      } else {
        body = Object.assign({}, data, { visitorId: visitorId })
      }
    }

    wx.request({
      url: url,
      method: method,
      data: method === 'GET' ? undefined : body,
      timeout: config.requestTimeout || 10000,
      header: {
        'Content-Type': 'application/json'
      },
      success: (res) => {
        if (res.statusCode === 200 && res.data.code === 200) {
          resolve(res.data.data)
        } else {
          console.error('API error:', path, res)
          reject(res.data)
        }
      },
      fail: (err) => {
        console.error('Request failed:', path, err)
        reject(err)
      }
    })
  })
}

module.exports = { call }
