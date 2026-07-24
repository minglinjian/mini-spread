/**
 * video-card 组件
 *
 * 单个视频卡片，负责:
 * - 视频播放/暂停控制
 * - 封面显示/隐藏
 * - 进度条更新
 * - 播放/点击事件冒泡给父页面（用于日志上报）
 */
Component({
  properties: {
    /** 视频数据 */
    video: {
      type: Object,
      value: {}
    },

    /** 是否为当前活跃视频（控制播放/暂停） */
    isActive: {
      type: Boolean,
      value: false
    }
  },

  data: {
    /** 是否正在播放 */
    isPlaying: false,

    /** 是否显示封面（未播放时显示） */
    showCover: true,

    /** 播放进度 0-100 */
    progress: 0,

    /** 视频上下文（用于控制播放） */
    _videoContext: null
  },

  /**
   * 监听 isActive 变化
   * 当 swiper 切换到当前视频: 自动播放
   * 当 swiper 切走时: 暂停
   */
  observers: {
    'isActive'(val) {
      // 延迟获取 videoContext（确保组件已渲染）
      if (!this.data._videoContext) {
        this.data._videoContext = wx.createVideoContext(
          'video-' + this.properties.video.id, this
        )
      }

      if (val) {
        // 激活: 播放
        this.data._videoContext.play()
      } else {
        // 非激活: 暂停，重置状态
        this.data._videoContext.pause()
        this.setData({
          isPlaying: false,
          showCover: true,
          progress: 0
        })
      }
    }
  },

  methods: {
    /**
     * 视频开始播放
     * 隐藏封面，冒泡事件给父页面
     */
    onPlay() {
      this.setData({
        isPlaying: true,
        showCover: false
      })

      // 冒泡: 通知父页面视频开始播放（用于日志上报）
      this.triggerEvent('play', { videoId: this.properties.video.id })
    },

    /**
     * 视频暂停
     */
    onPause() {
      this.setData({ isPlaying: false })
    },

    /**
     * 播放进度更新
     * 根据 currentTime / duration 计算进度条百分比
     */
    onTimeUpdate(e) {
      const { currentTime, duration } = e.detail
      if (duration > 0) {
        this.setData({
          progress: (currentTime / duration) * 100
        })
      }
    },

    /**
     * 视频播放结束 — 循环播放
     */
    onEnded() {
      // 重置进度，重新播放
      this.setData({ progress: 0 })
      if (this.data._videoContext) {
        this.data._videoContext.play()
      }
    },

    /**
     * 视频播放出错
     */
    onError(e) {
      console.error('视频播放错误:', e.detail)
    },

    /**
     * 点击封面或暂停图标 — 切换播放/暂停
     */
    togglePlay() {
      if (!this.data._videoContext) {
        this.data._videoContext = wx.createVideoContext(
          'video-' + this.properties.video.id, this
        )
      }

      if (this.data.isPlaying) {
        this.data._videoContext.pause()
      } else {
        this.data._videoContext.play()
        // 冒泡: 通知父页面视频被点击
        this.triggerEvent('click', { videoId: this.properties.video.id })
      }
    }
  }
})
