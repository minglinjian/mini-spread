/**
 * action-bar 组件
 *
 * 视频右侧操作栏:
 * - 点赞（切换状态，本地计数 +-1）
 * - 收藏（切换状态）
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

  lifetimes: {
    /**
     * 组件销毁时清理动效定时器，避免对已卸载组件 setData 产生警告
     */
    detached() {
      clearTimeout(this._likePopTimer)
      clearTimeout(this._favPopTimer)
    }
  },

  data: {
    /** 是否已点赞 */
    isLiked: false,

    /** 是否已收藏 */
    isFaved: false,

    /** 展示用的点赞数（本地即时更新，不等定时聚合） */
    displayLikeCount: 0,

    /** 展示用的收藏数 */
    displayFavCount: 0,

    /** 点赞回弹动效开关（点击置 true，300ms 后复位，连续点击可重复触发） */
    likePop: false,

    /** 收藏回弹动效开关 */
    favPop: false
  },

  /**
   * 初始化显示计数
   */
  observers: {
    'video'(val) {
      if (val) {
        this.setData({
          displayLikeCount: val.likeCount || 0,
          displayFavCount: val.favCount || 0
        })
      }
    }
  },

  methods: {
    /**
     * 点赞/取消点赞
     * 本地立即更新 UI，异步上报日志
     */
    onLike() {
      const liked = !this.data.isLiked
      // 本地计数 +-1（乐观更新）
      const count = (this.properties.video.likeCount || 0) + (liked ? 1 : -1)

      this.setData({
        isLiked: liked,
        displayLikeCount: Math.max(0, count)
      })

      // 触发回弹动效：先移除再添加动画类，保证快速连点每次都能重放
      // （300ms 后复位，间隔超过 300ms 的点击同样重新触发）
      this.setData({ likePop: false }, () => {
        this.setData({ likePop: true })
      })
      clearTimeout(this._likePopTimer)
      this._likePopTimer = setTimeout(() => {
        this.setData({ likePop: false })
      }, 300)

      // 上报日志（点赞计数由推荐服务定时任务从日志表聚合）
      reporter.report(this.properties.userId, this.properties.video.id, 'like')
    },

    /**
     * 收藏/取消收藏
     */
    onFav() {
      const faved = !this.data.isFaved
      const count = (this.properties.video.favCount || 0) + (faved ? 1 : -1)

      this.setData({
        isFaved: faved,
        displayFavCount: Math.max(0, count)
      })

      // 触发回弹动效：先移除再添加动画类，保证快速连点每次都能重放
      // （300ms 后复位，间隔超过 300ms 的点击同样重新触发）
      this.setData({ favPop: false }, () => {
        this.setData({ favPop: true })
      })
      clearTimeout(this._favPopTimer)
      this._favPopTimer = setTimeout(() => {
        this.setData({ favPop: false })
      }, 300)

      reporter.report(this.properties.userId, this.properties.video.id, 'fav')
    },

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
