/**
 * 日志上报模块
 * 所有用户行为统一通过此模块上报到日志服务
 * 身份（userId/visitorId）由服务端从 Authorization token payload 解析，客户端不传
 *
 * POST /api/log/action 的 action 枚举:
 *   login    — 用户登录
 *   exposure — 视频曝光（swiper 切换到该视频）
 *   play     — 视频开始播放
 *   click    — 点击视频
 *
 * 分享归因独立端点（分享次数不再统计）:
 *   reportShare      — 写 t_share_log（分享表）
 *   reportShareClick — 写 t_share_click_log（点击卡片表）
 */
const api = require('./api')

/**
 * 上报用户行为日志
 * @param {number} videoId 视频ID（login 时传 0）
 * @param {string} action  行为类型
 */
function report(videoId, action) {
  api.call('POST', '/api/log/action', {
    videoId: videoId || 0,
    action: action
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

/**
 * 上报分享（只写 t_share_log；分享次数不再统计）
 * @param {object} params { videoId, shareId, entrySource }
 */
function reportShare({ videoId, shareId, entrySource }) {
  api.call('POST', '/api/log/share', {
    videoId: videoId || 0,
    shareId: shareId || '',
    entrySource: entrySource || ''
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

/**
 * 上报点击分享卡片（写 t_share_click_log）
 * @param {object} params { videoId, shareId, shareUser, shareVisitor, entrySource, scene }
 *   videoId/shareUser/shareVisitor 为卡片（分享者）侧数据，解析失败时分别为 0/0/''
 */
function reportShareClick({ videoId, shareId, shareUser, shareVisitor, entrySource, scene }) {
  api.call('POST', '/api/log/share-click', {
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
