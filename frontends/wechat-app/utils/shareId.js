/**
 * 分享ID模块
 *
 * share_id 格式（8 段，生成全小写，按位生成/解析）:
 *   version(1) + user_flag(1) + user_len(1) + user(变长) + video_len(1) + video(变长) + ts_len(1) + ts(变长)
 *
 * - version: 生成值来自 config.shareIdVersion；解析按该字段分发（当前仅实现 0，未知版本报错）
 * - user_flag: 0 = user_id，1 = visitor_id（仅 0/1 已定义）
 * - user 段: flag=0 为 user_id 的 hex（[0-9a-fA-F]）；flag=1 为 visitor_id 原样（BASE62 [0-9A-Za-z]）
 * - 生成侧身份段取自当前 token 解码（type=user → flag=0 + userId；type=visitor → flag=1 + visitorId），
 *   不再接收外部传入的 userId/visitorId 参数；解析侧按 user_flag 分发
 * - video 段: video_id 的 hex；ts 段: 10 位十进制秒级时间戳的 hex（实际 8-9 位）
 * - 长度位均为 1 位 hex（段长 1-15）；有任何不符合要求 → 报错返回空（不抛异常）
 */
const config = require('../config')
const token = require('./token')

// 解析侧字符集: hex 大小写不敏感，BASE62 大小写敏感
const HEX_RE = /^[0-9a-f]+$/i
const BASE62_RE = /^[0-9A-Za-z]+$/

// JS 安全整数上限（2^53-1，hex ≤ 14 位）: id 超过会产生 hex 转换精度丢失
const MAX_SAFE = Number.MAX_SAFE_INTEGER

// 单段长度上限（长度位为 1 位 hex，最大 f = 15）
const MAX_SEG_LEN = 15

// 已实现的格式版本（解析按 version 字段分发，历史版本持续支持）
const SUPPORTED_VERSIONS = [0]

/**
 * 校验 id 可用于生成: 正整数且不超过 JS 安全整数
 */
function isValidId(id) {
  return typeof id === 'number' && Number.isInteger(id) && id > 0 && id <= MAX_SAFE
}

/**
 * 校验 ts 为 10 位十进制秒级时间戳（1e9 ≤ ts < 1e10，2001-09 ~ 2286-11）
 */
function isValidTs(ts) {
  return typeof ts === 'number' && Number.isInteger(ts) && ts >= 1e9 && ts < 1e10
}

/**
 * 生成 share_id
 * @param {object} params  { videoId, ts? }
 *   身份从当前 token 解码（type=user → user_flag=0 + userId；type=visitor → user_flag=1 + visitorId）
 * @returns {string} 成功返回 share_id；失败返回 '' 并 console.error（不抛异常）
 */
function generateShareId({ videoId, ts } = {}) {
  // version（仅生成时使用 config.shareIdVersion，须 0-15 整数）
  const version = config.shareIdVersion
  if (!Number.isInteger(version) || version < 0 || version > 15) {
    console.error('生成 share_id 失败: config.shareIdVersion 非法:', version)
    return ''
  }

  // 身份段: 从当前 token 解码（只存 token，身份按需解码）
  const identity = token.getIdentity()
  let userFlag
  let userPart
  if (identity && identity.type === 'user') {
    userFlag = 0
    const userId = Number(identity.sub)
    if (!isValidId(userId)) {
      console.error('生成 share_id 失败: token 内 userId 非法:', identity.sub)
      return ''
    }
    userPart = userId.toString(16)
  } else if (identity && identity.type === 'visitor') {
    userFlag = 1
    if (!BASE62_RE.test(identity.sub)) {
      console.error('生成 share_id 失败: token 内 visitorId 非 BASE62 串:', identity.sub)
      return ''
    }
    userPart = identity.sub
  } else {
    console.error('生成 share_id 失败: 无有效身份（token 缺失或解码失败）')
    return ''
  }

  // 视频段
  if (!isValidId(videoId)) {
    console.error('生成 share_id 失败: videoId 非法:', videoId)
    return ''
  }
  const videoPart = videoId.toString(16)

  // 时间戳段（默认当前秒级时间戳）
  const tsValue = ts === undefined ? Math.floor(Date.now() / 1000) : ts
  if (!isValidTs(tsValue)) {
    console.error('生成 share_id 失败: ts 非 10 位十进制秒级时间戳:', tsValue)
    return ''
  }
  const tsPart = tsValue.toString(16)

  // 段长必须 1 位 hex 可表示（1-15）: id 已限 ≤ 2^53-1（hex ≤ 14 位），此处防御性兜底
  if (userPart.length > MAX_SEG_LEN || videoPart.length > MAX_SEG_LEN || tsPart.length > MAX_SEG_LEN) {
    console.error('生成 share_id 失败: 段长度超过 1 位 hex 上限(' + MAX_SEG_LEN + ')')
    return ''
  }

  // 拼接: version + user_flag + user_len + user + video_len + video + ts_len + ts
  return (
    version.toString(16) +
    userFlag.toString(16) +
    userPart.length.toString(16) +
    userPart +
    videoPart.length.toString(16) +
    videoPart +
    tsPart.length.toString(16) +
    tsPart
  )
}

/**
 * 读取 1 位 hex 字符为数值（0-15）；非 hex 字符返回 null
 */
function readHexChar(str, pos) {
  const ch = str.charAt(pos)
  return /[0-9a-f]/i.test(ch) ? parseInt(ch, 16) : null
}

/**
 * 从 pos 起读取一个变长段: 1 位长度（hex，0 非法）→ 按长度切内容
 * @returns {{value: string, end: number}|null} 长度位非法 / 段长为 0 / 剩余不足 → null
 */
function readSegment(str, pos) {
  const len = readHexChar(str, pos)
  if (len === null || len === 0) return null
  const end = pos + 1 + len
  if (end > str.length) return null
  return { value: str.slice(pos + 1, end), end }
}

/**
 * 校验 hex 段内容并还原数值: 字符集合法、无前导 0（数值 > 0 蕴含其中）；非法返回 null
 */
function parseHexSegment(value) {
  if (!HEX_RE.test(value) || value.charAt(0) === '0') return null
  return parseInt(value, 16)
}

/**
 * 解析 share_id（严格模式: 有任何不符合要求即失败）
 * @param {string} shareId
 * @returns {object|null} 成功返回 { version, userFlag, userId, visitorId, videoId, ts }；
 *   flag=0 时 userId 有值、visitorId 为 null，flag=1 反之；
 *   失败返回 null 并 console.error（不抛异常）
 */
function parseShareId(shareId) {
  // 非字符串 / 总长不足 8（8 段各至少 1 位）→ 失败
  if (typeof shareId !== 'string' || shareId.length < 8) {
    console.error('解析 share_id 失败: 非字符串或长度不足 8:', shareId)
    return null
  }

  // version: 按字段分发解析逻辑，未实现的格式版本 → 失败（不比较 config，历史版本向后兼容）
  const version = readHexChar(shareId, 0)
  if (version === null || SUPPORTED_VERSIONS.indexOf(version) === -1) {
    console.error('解析 share_id 失败: version 未实现或非法:', shareId)
    return null
  }

  // user_flag: 仅 0/1 已定义，2-f → 失败
  const userFlag = readHexChar(shareId, 1)
  if (userFlag === null || userFlag > 1) {
    console.error('解析 share_id 失败: user_flag 非法:', shareId)
    return null
  }

  // 按位读取三个变长段（len 位 + 内容），任一步失败 → 报错
  const user = readSegment(shareId, 2)
  if (!user) {
    console.error('解析 share_id 失败: user 段读取失败:', shareId)
    return null
  }
  const video = readSegment(shareId, user.end)
  if (!video) {
    console.error('解析 share_id 失败: video 段读取失败:', shareId)
    return null
  }
  const tsSeg = readSegment(shareId, video.end)
  if (!tsSeg) {
    console.error('解析 share_id 失败: ts 段读取失败:', shareId)
    return null
  }

  // 必须恰好消费完整串: 尾部多字符 → 失败
  if (tsSeg.end !== shareId.length) {
    console.error('解析 share_id 失败: 尾部存在多余字符:', shareId)
    return null
  }

  // 各段内容校验 + 数值还原
  let userId = null
  let visitorId = null
  if (userFlag === 0) {
    // hex 段（大小写不敏感）: 无前导 0，数值 > 0
    userId = parseHexSegment(user.value)
    if (userId === null) {
      console.error('解析 share_id 失败: user 段非合法 hex:', shareId)
      return null
    }
  } else {
    // BASE62 段（大小写敏感）: visitor_id 原样
    if (!BASE62_RE.test(user.value)) {
      console.error('解析 share_id 失败: user 段非 BASE62:', shareId)
      return null
    }
    visitorId = user.value
  }

  const videoId = parseHexSegment(video.value)
  if (videoId === null) {
    console.error('解析 share_id 失败: video 段非合法 hex:', shareId)
    return null
  }

  const ts = parseHexSegment(tsSeg.value)
  if (ts === null || !isValidTs(ts)) {
    console.error('解析 share_id 失败: ts 段非 10 位十进制秒级时间戳:', shareId)
    return null
  }

  return { version, userFlag, userId, visitorId, videoId, ts }
}

module.exports = { generateShareId, parseShareId }
