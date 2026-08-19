/**
 * 登录凭证模块（只存 token —— 客户端唯一持久化身份状态）
 *
 * - Storage 只有一个 key: 'token'（JWT）；userId/visitorId 一律不持久化，
 *   按需从 token payload 解码（decodeToken，纯函数不验签，只读自己的 token）
 * - getIdentity(): 解码 + 内存缓存（token 变化时缓存失效），供 share_id 生成复用
 */
const STORAGE_KEY = 'token'

let cachedToken = null       // 内存缓存（Storage 读一次）
let cachedIdentity = null    // 解码结果缓存（token 变化时置 null）

/**
 * 保存 token（写 Storage + 刷新内存缓存；身份缓存失效）
 */
function saveToken(token) {
  cachedToken = token
  cachedIdentity = null
  wx.setStorageSync(STORAGE_KEY, token)
}

/**
 * 清除 token（Storage + 内存缓存）
 */
function clearToken() {
  cachedToken = null
  cachedIdentity = null
  wx.removeStorageSync(STORAGE_KEY)
}

/**
 * 读取当前 token；无 token 返回空串
 */
function getToken() {
  if (cachedToken === null) {
    cachedToken = wx.getStorageSync(STORAGE_KEY) || ''
  }
  return cachedToken
}

/**
 * base64url 解码为字符串（JWT payload 无 padding，先补齐；claims 均为 ASCII，无需 UTF-8 处理）
 */
function base64UrlDecode(s) {
  let str = s.replace(/-/g, '+').replace(/_/g, '/')
  while (str.length % 4 !== 0) {
    str += '='
  }
  const bytes = wx.base64ToArrayBuffer(str)
  const arr = new Uint8Array(bytes)
  let out = ''
  for (let i = 0; i < arr.length; i++) {
    out += String.fromCharCode(arr[i])
  }
  return out
}

/**
 * 解码 token payload → {sub, type}；解析失败返回 null（不抛异常）
 * 纯函数、不验签 —— 验签是服务端职责，客户端只读自己的 token
 */
function decodeToken(token) {
  if (!token || typeof token !== 'string') return null
  const parts = token.split('.')
  if (parts.length !== 3) return null
  try {
    const payload = JSON.parse(base64UrlDecode(parts[1]))
    const type = payload.type
    const sub = payload.sub
    if (type !== 'user' && type !== 'visitor') return null
    if (!sub) return null
    return { sub: sub, type: type }
  } catch (e) {
    return null
  }
}

/**
 * 解码当前 token 的身份（内存缓存；token 变化时 saveToken/clearToken 已使缓存失效）
 * @returns {{sub: string, type: 'user'|'visitor'}|null}
 */
function getIdentity() {
  if (cachedIdentity === null) {
    cachedIdentity = decodeToken(getToken())
  }
  return cachedIdentity
}

module.exports = { saveToken, clearToken, getToken, decodeToken, getIdentity }
