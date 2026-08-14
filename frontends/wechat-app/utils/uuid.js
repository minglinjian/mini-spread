/**
 * 设备 UUID 模块
 *
 * 小程序端唯一设备标识:
 * - 首次启动时生成并存储到本地 Storage（先判断已有，没有再生成）
 * - 之后每次读取已有值，同一设备保持稳定
 * - 所有后端请求由 api.js 自动携带: GET 拼 URL 参数，POST 进 body
 */
const STORAGE_KEY = 'deviceUuid'

/**
 * 读取已存储的 UUID，不存在返回空串
 */
function getUuid() {
  return wx.getStorageSync(STORAGE_KEY) || ''
}

/**
 * 确保存在 UUID: 已有直接返回，没有则生成并存储
 */
function ensureUuid() {
  let uuid = getUuid()
  if (!uuid) {
    uuid = generate()
    wx.setStorageSync(STORAGE_KEY, uuid)
    console.log('生成设备 UUID:', uuid)
  }
  return uuid
}

/**
 * 生成 UUID（v4 风格: 时间无关，随机数填充）
 */
function generate() {
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, c => {
    const r = (Math.random() * 16) | 0
    const v = c === 'x' ? r : (r & 0x3) | 0x8
    return v.toString(16)
  })
}

module.exports = { getUuid, ensureUuid }
