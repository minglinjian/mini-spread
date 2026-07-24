/**
 * HTTP 请求封装
 * 支持 4 个后端服务的调用
 *
 * 用法:
 *   api.callUser('POST', '/api/user/login', {code})
 *   api.callRecommend('GET', '/api/video/recommend?userId=1&page=1')
 *   api.callLog('POST', '/api/log/action', {userId, videoId, action})
 */
const config = require('../config')

/**
 * 通用请求方法
 * @param {string} service 服务标识: user | admin | recommend | log
 * @param {string} method  HTTP 方法: GET | POST | PUT
 * @param {string} path    接口路径
 * @param {object} data    请求参数（GET 时拼在 path 上更合适，也可传 data）
 * @returns {Promise}
 */
function call(service, method, path, data) {
  const baseUrl = config[service + 'ServiceUrl']

  return new Promise((resolve, reject) => {
    wx.request({
      url: baseUrl + path,
      method: method,
      data: method === 'GET' ? undefined : data,
      header: {
        'Content-Type': 'application/json'
      },
      success: (res) => {
        if (res.statusCode === 200 && res.data.code === 200) {
          resolve(res.data.data)
        } else {
          console.error('API error:', service, path, res)
          reject(res.data)
        }
      },
      fail: (err) => {
        console.error('Request failed:', service, path, err)
        reject(err)
      }
    })
  })
}

module.exports = {
  /** 调用户服务 (:8081) */
  callUser:      (method, path, data) => call('user',      method, path, data),

  /** 调视频管理服务 (:8082) */
  callAdmin:     (method, path, data) => call('admin',     method, path, data),

  /** 调视频推荐服务 (:8083) */
  callRecommend: (method, path, data) => call('recommend', method, path, data),

  /** 调日志服务 (:8084) */
  callLog:       (method, path, data) => call('log',       method, path, data)
}
