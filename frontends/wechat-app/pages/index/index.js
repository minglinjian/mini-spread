/**
 * 首页 — 视频流
 *
 * 核心功能:
 * - 纵向 swiper 滑动切换视频
 * - 下拉刷新（重新加载第一页）
 * - 触底加载更多
 * - 滑动曝光上报
 * - 播放/点击事件上报
 */
const api = require('../../utils/api')
const reporter = require('../../utils/reporter')
const config = require('../../config')

Page({
  data: {
    /** 视频列表 */
    videos: [],

    /** 当前播放的视频索引 */
    currentIndex: 0,

    /** 分页参数（每页条数从 config.feedSize 读取） */
    page: 1,
    size: config.feedSize,

    /** 是否还有更多 */
    hasMore: true,

    /** 加载状态 */
    loading: true,
    loadingMore: false,

    /** 登录失败状态（等待登录超时后置 true，显示重试入口） */
    loginFailed: false,

    /** 用户ID（从全局获取） */
    userId: null
  },

  onLoad() {
    // 获取 userId
    const app = getApp()
    const userId = app.globalData.userId || wx.getStorageSync('userId')

    if (userId) {
      this.setData({ userId })
      this.loadVideos()
    } else {
      // 等待登录完成后再加载
      this.waitForLogin()
    }
  },

  /**
   * 等待登录完成
   * 因为 wx.login 是异步的，可能需要等 onLaunch 完成
   * 登录带重试（最坏 3 次请求 × 10s 超时），等待上限 30s
   * 超时后进入登录失败状态，展示"重新登录"入口
   */
  waitForLogin() {
    const app = getApp()
    let retries = 0
    const timer = setInterval(() => {
      const userId = app.globalData.userId || wx.getStorageSync('userId')
      if (userId) {
        clearInterval(timer)
        this.setData({ userId, loginFailed: false })
        this.loadVideos()
      }
      if (++retries > 60) {
        clearInterval(timer)
        console.error('登录超时')
        this.setData({ loading: false, loginFailed: true })
      }
    }, 500)
  },

  /**
   * 点击"重新登录" — 触发 app 重新走登录流程并继续等待
   */
  onRetryLogin() {
    this.setData({ loading: true, loginFailed: false })

    getApp().retryLogin()
    this.waitForLogin()
  },

  /**
   * 加载视频列表
   * GET /api/video/recommend
   */
  loadVideos() {
    const { userId, page, size } = this.data

    if (!userId) return

    api.call('GET',
      '/api/video/recommend?userId=' + userId + '&page=' + page + '&size=' + size
    ).then(data => {
      const newVideos = data.list || []
      const isFirstPage = page === 1

      this.setData({
        videos: isFirstPage ? newVideos : this.data.videos.concat(newVideos),
        hasMore: data.hasMore !== false,
        loading: false,
        loadingMore: false
      })

      // swiper 首次渲染不会触发 bindchange，首条视频曝光需手动补报
      if (isFirstPage) {
        this.reportFirstVideoExposure(newVideos)
      }
    }).catch(err => {
      console.error('加载视频失败:', err)
      this.setData({ loading: false, loadingMore: false })
      wx.showToast({ title: '加载失败', icon: 'none' })
    })
  },

  /**
   * 加载更多（下一页）
   */
  loadMore() {
    if (!this.data.hasMore || this.data.loadingMore) return

    this.setData({
      page: this.data.page + 1,
      loadingMore: true
    })
    this.loadVideos()
  },

  /**
   * swiper 切换事件
   * 滑动到新视频时: 上报 exposure，预加载下一页
   */
  onSwiperChange(e) {
    const index = e.detail.current
    const prevIndex = this.data.currentIndex

    this.setData({ currentIndex: index })

    // 上报曝光（仅当切换到不同视频时）
    if (index !== prevIndex) {
      const video = this.data.videos[index]
      if (video) {
        reporter.report(this.data.userId, video.id, 'exposure')
      }
    }

    // 距末尾还剩 2 个时预加载
    if (index >= this.data.videos.length - 2 && this.data.hasMore) {
      this.loadMore()
    }

    // 到达最后一条且无更多时，弹一次 toast（每轮加载周期只弹一次）
    if (index === this.data.videos.length - 1 && !this.data.hasMore) {
      this.showNoMoreOnce()
    }
  },

  /**
   * 触底"没有更多"提示（每轮加载周期内只弹一次 toast）
   */
  showNoMoreOnce() {
    if (this._noMoreToastShown) return

    this._noMoreToastShown = true
    wx.showToast({ title: '没有更多视频了', icon: 'none' })
  },

  /**
   * 首页首条视频曝光补报
   * swiper 首次渲染/current 重置不会触发 bindchange，需手动补报
   */
  reportFirstVideoExposure(videos) {
    if (videos && videos.length > 0) {
      reporter.report(this.data.userId, videos[0].id, 'exposure')
    }
  },

  /**
   * swiper 过渡动画中 — 可用于更精确的曝光判断
   */
  onSwiperTransition(e) {
    // 预留，暂不处理
  },

  /**
   * 下拉刷新
   * 重置到第一页，重新加载
   * 未登录（登录失败状态）时，下拉刷新改为重新登录
   */
  onPullDownRefresh() {
    if (!this.data.userId) {
      wx.stopPullDownRefresh()
      this.onRetryLogin()
      return
    }

    // 上报下拉刷新
    reporter.report(this.data.userId, null, 'refresh')

    this.setData({
      page: 1,
      videos: [],
      hasMore: true,
      currentIndex: 0
    })

    // 新一轮加载周期，重置"没有更多"提示标记
    this._noMoreToastShown = false

    // 加载完成后停止刷新动画
    api.call('GET',
      '/api/video/recommend?userId=' + this.data.userId + '&page=1&size=' + this.data.size
    ).then(data => {
      const newVideos = data.list || []

      this.setData({
        videos: newVideos,
        hasMore: data.hasMore !== false
      })
      wx.stopPullDownRefresh()

      // 刷新后 swiper current 重置不触发 bindchange，首条视频曝光补报
      this.reportFirstVideoExposure(newVideos)
    }).catch(err => {
      console.error('刷新失败:', err)
      wx.stopPullDownRefresh()
    })
  },

  /**
   * 视频开始播放（从 video-card 组件冒泡）
   */
  onVideoPlay(e) {
    const { videoId } = e.detail
    reporter.report(this.data.userId, videoId, 'play')
  },

  /**
   * 点击视频（从 video-card 组件冒泡）
   */
  onVideoClick(e) {
    const { videoId } = e.detail
    reporter.report(this.data.userId, videoId, 'click')
  }
})
