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

}
