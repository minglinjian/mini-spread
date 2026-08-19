/**
 * 后端服务地址配置
 *
 * baseUrl 统一为生产域名（Nginx 反向代理后不再区分端口）；
 * 本地联调需 hosts 指向 + 自签证书（见 CLAUDE.md「本地开发部署」）。
 *
 * 微信小程序需将 baseUrl 添加到后台 request 合法域名列表。
 */
module.exports = {
  // 统一入口（Nginx 反向代理后不再区分端口）
  // 必须用 https：nginx 80 端口 301 跳 https，POST 请求跟随后会被降级成 GET
  baseUrl: 'https://api.flowyflix.com',

  // wx.request 请求超时（毫秒）
  requestTimeout: 10000,

  // 启动自动流程获取凭证的轮数上限（每轮失败重试前重新 wx.login 取新 code）
  loginAttempts: 2,

  // 每次打开小程序的登录请求总硬上限（启动 + 401 重登 + 手动重试共用计数器；
  // 达到后本次打开永久拦截不再发登录请求，下次打开重置）
  maxLoginAttemptsPerSession: 5,

  // 推荐接口每页请求条数（feed 流分页 size）
  feedSize: 4,

  // share_id 版本号（0-f 单字符 hex；仅生成时使用，格式演进时递增；
  // 解析按 share_id 内 version 字段分发，旧版本持续支持，未知版本报错）
  shareIdVersion: 0
}
