/**
 * 日志上报模块
 * 所有用户行为统一通过此模块上报到日志服务 (:8084)
 *
 * action 枚举:
 *   login    — 用户登录
 *   refresh  — 下拉刷新
 *   exposure — 视频曝光（swiper 切换到该视频）
 *   play     — 视频开始播放
 *   click    — 点击视频
 *   like     — 点赞
 *   share    — 分享
 *   fav      — 收藏
 */
const api = require('./api')

/**
 * 上报用户行为日志
 *
 * @param {number} userId  用户ID
 * @param {number} videoId 视频ID（login/refresh 时传 null 或 0）
 * @param {string} action  行为类型
 */
function report(userId, videoId, action) {
  if (!userId) {
    console.warn('reporter: userId 为空，跳过上报')
    return
  }

  api.callLog('POST', '/api/log/action', {
    userId: userId,
    videoId: videoId || 0,
    action: action
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

module.exports = { report }
