/**
 * 后端服务地址配置
 *
 * 开发环境: 本地 Docker — http://localhost (Nginx 反向代理)
 * 生产环境: CVM Nginx — https://api.example.com
 *
 * 微信小程序需将 baseUrl 添加到后台 request 合法域名列表。
 */
module.exports = {
  // 统一入口（Nginx 反向代理后不再区分端口）
  // 必须用 https：nginx 80 端口 301 跳 https，POST 请求跟随后会被降级成 GET
  baseUrl: 'https://api.flowyflix.com',

  // wx.request 请求超时（毫秒）
  requestTimeout: 10000,

  // 登录失败自动重试次数（每次重试前重新 wx.login 获取新 code）
  loginRetryCount: 2,

  // userId 轮询间隔（毫秒）— 快速获取失败后，前台每 30s 单次尝试获取
  pollIntervalMs: 30000,

  // 推荐接口每页请求条数（feed 流分页 size）
  feedSize: 4,

  // 访客ID长度（BASE62 字符数，12 位 ≈ 71bit 熵）
  visitorIdLength: 12
}
