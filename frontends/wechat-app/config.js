/**
 * 后端服务地址配置
 *
 * 开发环境: 本地 localhost
 * 生产环境: 替换为实际部署地址
 */
module.exports = {
  // 用户服务 — 登录/注册
  userServiceUrl: 'http://localhost:8081',

  // 视频管理服务 — 上传/修改/下架/静态文件
  adminServiceUrl: 'http://localhost:8082',

  // 视频推荐服务 — 推荐列表/热门视频
  recommendServiceUrl: 'http://localhost:8083',

  // 日志服务 — 行为上报
  logServiceUrl: 'http://localhost:8084'
}
