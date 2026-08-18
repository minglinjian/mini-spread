/**
 * 入口场景模块
 *
 * 识别小程序入口来源（需求: 区分分享卡片进入 / 主动打开，预留外部广告引流扩展）:
 * - share_card  — 分享卡片进入（启动参数 query 含 share_id）
 * - manual_open — 主动打开（其余场景）
 * - ad_traffic  — 预留: 外部广告/引流（后续按 scene/query 特征扩展归类）
 */
const ENTRY_SHARE_CARD = 'share_card'
const ENTRY_MANUAL_OPEN = 'manual_open'

/**
 * 读取入口参数（冷启动为主，热启动被卡片拉起时以 enterOptions 为准）
 * @returns {{scene: number|undefined, query: object}} 微信场景值 + 启动参数
 */
function getEntryInfo() {
  // 冷启动参数
  const launch = wx.getLaunchOptionsSync ? wx.getLaunchOptionsSync() : {}
  // 热启动参数（已在运行中被分享卡片拉起）
  const enter = wx.getEnterOptionsSync ? wx.getEnterOptionsSync() : {}

  // 热启动参数含 share_id 时优先采用（以最近一次进入为准），否则用冷启动参数
  const enterQuery = (enter && enter.query) || {}
  if (enterQuery.share_id) {
    return { scene: enter.scene, query: enterQuery }
  }
  const launchQuery = (launch && launch.query) || {}
  return { scene: launch.scene, query: launchQuery }
}

/**
 * 入口归类（纯函数，便于验证与扩展）
 * @param {{scene: number|undefined, query: object}} entry
 * @returns {string} 'share_card' | 'manual_open'
 */
function classifyEntry(entry) {
  const query = (entry && entry.query) || {}
  if (query.share_id) {
    return ENTRY_SHARE_CARD
  }
  return ENTRY_MANUAL_OPEN
}

module.exports = { getEntryInfo, classifyEntry }
