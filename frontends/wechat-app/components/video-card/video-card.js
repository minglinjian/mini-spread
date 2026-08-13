/**
 * video-card 组件
 *
 * 单个视频卡片，负责:
 * - 视频播放/暂停控制
 * - 封面显示/隐藏
 * - 进度条更新
 * - 错误处理与重试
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
    },

    /** 是否在预加载窗口内（当前 ±1，只渲染不播放） */
    isPreload: {
      type: Boolean,
      value: false
    }
  },

  data: {
    /** 是否正在播放 */
    isPlaying: false,

    /** 是否显示封面（未播放或出错时显示） */
    showCover: true,

    /** 播放进度 0-100 */
    progress: 0,

    /** 是否显示错误状态 */
    showError: false,

    /** 错误信息 */
    errorMsg: '',

    /** 封面图是否加载失败 */
    coverFailed: false,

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
      if (val) {
        // 激活: 视频元素可能刚由 wx:if 渲染出来，
        // 等下一帧渲染完成后再创建新的 context 并播放
        wx.nextTick(() => {
          this.data._videoContext = wx.createVideoContext(
            'video-' + this.properties.video.id, this
          )
          this.setData({ showError: false, errorMsg: '' })
          this.data._videoContext.play()
        })
      } else {
        // 非激活: 暂停（元素在预加载窗口内仍存在），重置状态
        if (this.data._videoContext) {
          this.data._videoContext.pause()
        }
        this.setData({
          isPlaying: false,
          showCover: true,
          progress: 0,
          showError: false,
          errorMsg: ''
        })
      }
    }
  },

  methods: {
    /**
     * 视频开始播放
     * 隐藏封面和错误，冒泡事件给父页面
     */
    onPlay() {
      this.setData({
        isPlaying: true,
        showCover: false,
        showError: false,
        errorMsg: ''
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
     * 显示错误状态，隐藏封面让用户看到重试按钮
     */
    onError(e) {
      console.error('视频播放错误:', e.detail)

      // 提取错误信息
      let errorMsg = '视频加载失败'
      if (e.detail && e.detail.errMsg) {
        errorMsg = e.detail.errMsg
      }

      this.setData({
        isPlaying: false,
        showCover: false,   // 隐藏封面，露出错误提示和重试按钮
        showError: true,
        errorMsg: errorMsg
      })
    },

    /**
     * 封面图加载失败
     * 标记封面失败，回退到原生 poster 属性
     */
    onCoverError() {
      console.warn('封面图加载失败:', this.properties.video.coverUrl)
      this.setData({ coverFailed: true })
    },

    /**
     * 重试加载视频
     */
    retry() {
      if (!this.data._videoContext) {
        this.data._videoContext = wx.createVideoContext(
          'video-' + this.properties.video.id, this
        )
      }

      this.setData({
        showError: false,
        errorMsg: '',
        showCover: false
      })

      this.data._videoContext.play()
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

      // 如果处于错误状态，走重试逻辑
      if (this.data.showError) {
        this.retry()
        return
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
