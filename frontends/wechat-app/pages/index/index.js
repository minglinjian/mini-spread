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

Page({
  data: {
    /** 视频列表 */
    videos: [],

    /** 当前播放的视频索引 */
    currentIndex: 0,

    /** 分页参数 */
    page: 1,
    size: 10,

    /** 是否还有更多 */
    hasMore: true,

    /** 加载状态 */
    loading: true,
    loadingMore: false,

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
   */
  waitForLogin() {
    const app = getApp()
    let retries = 0
    const timer = setInterval(() => {
      const userId = app.globalData.userId || wx.getStorageSync('userId')
      if (userId) {
        clearInterval(timer)
        this.setData({ userId })
        this.loadVideos()
      }
      if (++retries > 60) {
        clearInterval(timer)
        console.error('登录超时')
        this.setData({ loading: false })
        wx.showToast({ title: '登录超时，请下拉刷新重试', icon: 'none' })
      }
    }, 500)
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

      this.setData({
        videos: page === 1 ? newVideos : this.data.videos.concat(newVideos),
        hasMore: data.hasMore !== false,
        loading: false,
        loadingMore: false
      })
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
   */
  onPullDownRefresh() {
    // 上报下拉刷新
    reporter.report(this.data.userId, null, 'refresh')

    this.setData({
      page: 1,
      videos: [],
      hasMore: true,
      currentIndex: 0
    })

    // 加载完成后停止刷新动画
    api.call('GET',
      '/api/video/recommend?userId=' + this.data.userId + '&page=1&size=' + this.data.size
    ).then(data => {
      this.setData({
        videos: data.list || [],
        hasMore: data.hasMore !== false
      })
      wx.stopPullDownRefresh()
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
