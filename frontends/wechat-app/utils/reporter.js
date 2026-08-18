/**
 * 日志上报模块
 * 所有用户行为统一通过此模块上报到日志服务
 *
 * POST /api/log/action 的 action 枚举:
 *   login    — 用户登录
 *   exposure — 视频曝光（swiper 切换到该视频）
 *   play     — 视频开始播放
 *   click    — 点击视频
 *   share    — 分享（写 t_video_action_log，job-service 聚合分享计数）
 *
 * 分享归因独立端点:
 *   reportShare      — 写 t_share_log（分享表）
 *   reportShareClick — 写 t_share_click_log（点击卡片表）
 */
const api = require('./api')

/**
 * 上报用户行为日志
 * @param {number} userId  用户ID（visitorId 模式下可为空，仍上报）
 * @param {number} videoId 视频ID（login 时传 null 或 0）
 * @param {string} action  行为类型
 */
function report(userId, videoId, action) {
  // userId 可为空（visitorId 模式）: 所有行为均上报，visitorId 由 api.js 自动携带
  api.call('POST', '/api/log/action', {
    userId: userId || 0,
    videoId: videoId || 0,
    action: action
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

/**
 * 上报分享（写 t_share_log；分享计数仍走 action=share 双上报）
 * @param {object} params { userId, videoId, shareId, entrySource }
 */
function reportShare({ userId, videoId, shareId, entrySource }) {
  api.call('POST', '/api/log/share', {
    userId: userId || 0,
    videoId: videoId || 0,
    shareId: shareId || '',
    entrySource: entrySource || ''
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

/**
 * 上报点击分享卡片（写 t_share_click_log）
 * @param {object} params { userId, videoId, shareId, shareUser, shareVisitor, entrySource, scene }
 *   videoId/shareUser/shareVisitor 为卡片（分享者）侧数据，解析失败时分别为 0/0/''
 */
function reportShareClick({ userId, videoId, shareId, shareUser, shareVisitor, entrySource, scene }) {
  api.call('POST', '/api/log/share-click', {
    userId: userId || 0,
    videoId: videoId || 0,
    shareId: shareId || '',
    shareUser: shareUser || 0,
    shareVisitor: shareVisitor || '',
    entrySource: entrySource || '',
    scene: scene
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

module.exports = { report, reportShare, reportShareClick }
