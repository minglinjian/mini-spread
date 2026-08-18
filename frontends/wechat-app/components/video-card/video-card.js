/**
 * video-card 组件
 *
 * 单个视频卡片，负责:
 * - 视频播放/暂停控制:
 *   · 滑动切换时自动播放/暂停（isActive observer）
 *   · 暂停时居中显示 ▶（含初始封面状态），点击播放
 *   · 播放中点击视频画面任意处暂停
 * - 封面显示/隐藏
 * - 进度条: 播放进度 + 拖拽定位（seek）+ 时间显示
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

    /** 视频总时长（秒，来自 timeupdate，用于时间显示与拖拽定位） */
    duration: 0,

    /** 显示用时间文本 */
    currentTimeText: '00:00',
    durationText: '00:00',

    /** 是否正在拖拽进度条 */
    isDragging: false,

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
          // 重置错误与封面失败状态: 封面图重新尝试加载（瞬时网络失败可恢复）
          this.setData({ showError: false, errorMsg: '', coverFailed: false })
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
          errorMsg: '',
          coverFailed: false,
          isDragging: false
        })
        this._dragging = false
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
     * 根据 currentTime / duration 计算进度条百分比与时间文本
     * 拖拽中不覆盖进度，由拖拽逻辑控制
     */
    onTimeUpdate(e) {
      const { currentTime, duration } = e.detail
      if (duration > 0) {
        this.setData({
          duration,
          durationText: this.formatTime(duration)
        })

        if (!this._dragging) {
          this.setData({
            currentTimeText: this.formatTime(currentTime),
            progress: (currentTime / duration) * 100
          })
        }
      }
    },

    /**
     * 秒数格式化为 mm:ss
     */
    formatTime(sec) {
      if (!sec || sec < 0 || !isFinite(sec)) return '00:00'
      const m = Math.floor(sec / 60)
      const s = Math.floor(sec % 60)
      return (m < 10 ? '0' + m : m) + ':' + (s < 10 ? '0' + s : s)
    },

    /**
     * 进度条按下 — 开始拖拽定位
     * 仅当前激活视频且时长已知（元数据已加载）时响应
     */
    onBarTouchStart(e) {
      if (!this.properties.isActive || !this.data.duration) return

      this._dragging = true
      this._barRect = null
      this._lastClientX = e.touches[0].clientX
      this.setData({ isDragging: true })
      this.updateDragProgress(e.touches[0].clientX)
    },

    /**
     * 进度条拖动中
     */
    onBarTouchMove(e) {
      if (!this._dragging) return
      this._lastClientX = e.touches[0].clientX
      this.updateDragProgress(e.touches[0].clientX)
    },

    /**
     * 进度条松手 — 跳转到目标位置
     */
    onBarTouchEnd() {
      if (!this._dragging) return

      this._dragging = false
      this.setData({ isDragging: false })

      if (!this.data._videoContext) return

      if (this._seekTo != null) {
        this.data._videoContext.seek(this._seekTo)
        return
      }

      // 快速点按: 矩形查询尚未返回就松手了，补偿一次 seek
      wx.createSelectorQuery().in(this)
        .select('.progress-line')
        .boundingClientRect(rect => {
          if (!rect || !rect.width) return
          const ratio = Math.min(1, Math.max(0, (this._lastClientX - rect.left) / rect.width))
          const seekTo = ratio * this.data.duration
          this.data._videoContext.seek(seekTo)
          this.setData({
            progress: ratio * 100,
            currentTimeText: this.formatTime(seekTo)
          })
        })
        .exec()
    },

    /**
     * 拦截 tap 冒泡，避免点进度条时触发容器的播放/暂停切换
     * （定位行为由 touchstart/touchend 完成）
     */
    onBarTap() {},

    /**
     * 根据触点横坐标更新拖拽进度与显示时间
     */
    updateDragProgress(clientX) {
      // 缓存进度条横坐标范围，避免拖动过程中反复查询
      if (!this._barRect) {
        wx.createSelectorQuery().in(this)
          .select('.progress-line')
          .boundingClientRect(rect => {
            this._barRect = rect
            if (rect && this._dragging) {
              this.applyDragProgress(clientX, rect)
            }
          })
          .exec()
        return
      }

      this.applyDragProgress(clientX, this._barRect)
    },

    /**
     * 计算触点比例并更新界面
     */
    applyDragProgress(clientX, rect) {
      if (!rect || !rect.width) return

      const ratio = Math.min(1, Math.max(0, (clientX - rect.left) / rect.width))
      const seekTo = ratio * this.data.duration
      this._seekTo = seekTo

      this.setData({
        progress: ratio * 100,
        currentTimeText: this.formatTime(seekTo)
      })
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
     * 点击封面/图标/视频画面 — 切换播放/暂停
     * 仅当前激活视频响应，避免点中相邻预加载卡片导致后台播放
     */
    togglePlay() {
      if (!this.properties.isActive) return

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
