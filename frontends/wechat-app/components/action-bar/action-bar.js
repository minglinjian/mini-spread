/**
 * action-bar 组件
 *
 * 视频右侧操作栏:
 * - 分享（button open-type="share" 调起微信分享面板，触发页面 onShareAppMessage）
 *
 * tap 回调负责分享计数上报（写 t_video_action_log，job-service 聚合）；
 * 分享归因表（t_share_log）由页面 onShareAppMessage 上报
 */
const reporter = require('../../utils/reporter')

Component({
  properties: {
    /** 视频数据 */
    video: {
      type: Object,
      value: {}
    },

    /** 当前用户ID（用于日志上报） */
    userId: {
      type: Number,
      value: null
    }
  },

  methods: {
    /**
     * 分享按钮 tap（open-type="share" 调起面板时同时触发）
     * 仅上报分享计数；share_id 生成与 t_share_log 上报在页面 onShareAppMessage
     */
    onShare() {
      reporter.report(this.properties.userId, this.properties.video.id, 'share')
    }
  }
})
