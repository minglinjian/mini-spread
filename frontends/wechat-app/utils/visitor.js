/**
 * 访客ID模块
 *
 * 小程序端唯一访客标识:
 * - BASE62 字符集（0-9A-Za-z），长度由 config.visitorIdLength 配置（默认 12）
 * - 随机源优先 wx.getRandomValues（加密安全，基础库 2.20.1+），失败降级 Math.random
 * - 首次启动生成并存储到本地 Storage（先判断已有，没有再生成）
 * - 所有后端请求由 api.js 自动携带: GET 拼 URL 参数，POST 进 body
 */
const config = require('../config')

const STORAGE_KEY = 'visitorId'
const BASE62 = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz'

/**
 * 读取已存储的访客ID，不存在返回空串
 */
function getVisitorId() {
  return wx.getStorageSync(STORAGE_KEY) || ''
}

/**
 * 确保访客ID存在: 已有直接返回，没有则生成并存储
 * @returns {Promise<string>} 访客ID
 */
function ensureVisitorId() {
  const existing = getVisitorId()
  if (existing) return Promise.resolve(existing)

  const length = config.visitorIdLength || 12

  return generate(length).then(id => {
    wx.setStorageSync(STORAGE_KEY, id)
    // 清理旧版 deviceUuid key（v4 UUID 时代遗留）
    wx.removeStorageSync('deviceUuid')
    console.log('生成访客ID:', id)
    return id
  })
}

/**
 * 生成 BASE62 随机串
 * 优先 wx.getRandomValues（加密安全随机源），失败降级 Math.random
 */
function generate(length) {
  return new Promise((resolve) => {
    wx.getRandomValues({
      // 申请 2 倍长度字节: 拒绝采样会丢弃 ≥248 的字节（约占 3%），2 倍余量充足
      length: length * 2,
      success: (res) => {
        const bytes = new Uint8Array(res.randomValues)
        let id = ''

        // 拒绝采样消除模偏差: 256 = 4×62 + 8，≥248 的字节直接丢弃
        for (let i = 0; i < bytes.length && id.length < length; i++) {
          if (bytes[i] < 248) {
            id += BASE62[bytes[i] % 62]
          }
        }

        // 极端兜底: 拒绝采样后仍不足（概率可忽略），取模补齐
        if (id.length < length) {
          for (let i = 0; i < bytes.length && id.length < length; i++) {
            id += BASE62[bytes[i] % 62]
          }
        }

        resolve(id)
      },
      fail: (err) => {
        // 基础库过旧等异常场景: 降级 Math.random（非加密安全，仅兜底）
        console.warn('wx.getRandomValues 失败，降级 Math.random:', err)
        resolve(fallbackGenerate(length))
      }
    })
  })
}

/**
 * Math.random 兜底生成（非加密安全，仅在 getRandomValues 不可用时使用）
 */
function fallbackGenerate(length) {
  let id = ''
  for (let i = 0; i < length; i++) {
    id += BASE62[Math.floor(Math.random() * 62)]
  }
  return id
}

module.exports = { getVisitorId, ensureVisitorId }
