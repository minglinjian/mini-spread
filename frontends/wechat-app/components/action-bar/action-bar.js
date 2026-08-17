/**
 * action-bar 组件
 *
 * 视频右侧操作栏:
 * - 分享（调微信分享面板）
 *
 * 每次操作同时通过 reporter 上报日志到日志服务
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
     * 分享
     * 调用微信小程序分享 API
     */
    onShare() {
      // 调微信分享面板（需要页面定义 onShareAppMessage）
      wx.showShareMenu({
        withShareTicket: true,
        menus: ['shareAppMessage', 'shareTimeline']
      })

      // 也可以直接触发分享（通过 button 组件的 open-type="share"）
      // 这里通过 wx.shareAppMessage 需要在 Page 中定义 onShareAppMessage
      // 简单处理: 触发自定义事件给父页面
      this.triggerEvent('share', { videoId: this.properties.video.id })

      reporter.report(this.properties.userId, this.properties.video.id, 'share')
    }
  }
})
