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

  // 拿取 userId 总尝试次数（每次失败重试前重新 wx.login 获取新 code）
  loginAttempts: 2,

  // 拦截态手动重试轮数上限（超过后本次打开永久拦截，下次打开重置）
  manualRetryLimit: 2,

  // 推荐接口每页请求条数（feed 流分页 size）
  feedSize: 4,

  // 访客ID长度（BASE62 字符数，12 位 ≈ 71bit 熵）
  visitorIdLength: 12,

  // share_id 版本号（0-f 单字符 hex；仅生成时使用，格式演进时递增；
  // 解析按 share_id 内 version 字段分发，旧版本持续支持，未知版本报错）
  shareIdVersion: 0
}
