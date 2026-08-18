/**
 * 首页 — 视频流
 *
 * 核心功能:
 * - 纵向 swiper 滑动切换视频
 * - 触底加载更多
 * - 滑动曝光上报
 * - 播放/点击事件上报
 *
 * userId 获取由 app.js 状态机负责（每次打开走一遍: 缓存恢复 / 尝试获取 /
 * visitorId 兜底 / 拦截 + 手动重试），页面不参与: 无 userId 也加载推荐（仅
 * visitorId 去重），每次加载实时读最新 userId，迟到获取不打扰当前列表。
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

    /** 无身份拦截态（userId 与 visitorId 皆无时由 app 通知进入） */
    loginBlocked: false,

    /** 永久拦截态（手动重试耗尽，按钮置灰） */
    blockedPermanently: false,

    /** 用户ID（每次加载时实时同步，visitorId 模式下为 null） */
    userId: null
  },

  onLoad() {
    // 请求代次：用于丢弃过期响应（拦截解锁后的补偿重载会使在途请求失效）
    this._requestSeq = 0

    // 同步 app 侧拦截状态（极端时序下通知可能先于页面就绪）
    const app = getApp()
    this.setData({
      loginBlocked: app.globalData.loginBlocked,
      blockedPermanently: app.globalData.blockedPermanently
    })

    // 无 userId 也加载（visitorId 模式），userId 获取交给 app.js 状态机
    this.loadVideos()
  },

  /**
   * app 通知: 进入无身份拦截态（userId 与 visitorId 都没有）
   */
  onLoginBlocked() {
    this.setData({ loginBlocked: true, blockedPermanently: false })
  },

  /**
   * app 通知: 手动重试次数耗尽，本次打开永久拦截（按钮置灰）
   */
  onLoginBlockedPermanently() {
    this.setData({ blockedPermanently: true })
  },

  /**
   * app 通知: 获取 userId 成功或回落 visitorId 模式，解锁拦截态
   */
  onLoginReady() {
    this.setData({ loginBlocked: false, blockedPermanently: false })
    if (!this.data.videos.length) {
      this.loadVideos()
    }
  },

  /**
   * 拦截态点击"再试一次" — 交给 app 重走完整登录链路（手动重试计数在 app 侧）
   */
  onRetryLogin() {
    getApp().retryLogin()
  },

  /**
   * 拼推荐接口 URL: 实时读最新 userId（迟到登录后加载更多自然带上）
   * 无 userId 不传该参数，仅靠 visitorId 去重
   */
  buildRecommendUrl(page) {
    const app = getApp()
    const userId = app.globalData.userId || wx.getStorageSync('userId')
    this.setData({ userId })

    let url = '/api/video/recommend?page=' + page + '&size=' + this.data.size
    if (userId) {
      url += '&userId=' + userId
    }
    return url
  },

  /**
   * 加载视频列表
   * GET /api/video/recommend
   */
  loadVideos() {
    const page = this.data.page
    const url = this.buildRecommendUrl(page)

    // 请求代次：响应回来时若期间已有更新的请求（如拦截解锁后的补偿重载），丢弃本次响应
    const seq = ++this._requestSeq

    api.call('GET', url).then(data => {
      // 过期响应：期间发生过拦截解锁后的补偿重载等更新请求，直接丢弃
      if (seq !== this._requestSeq) {
        this.setData({ loadingMore: false })
        return
      }

      const newVideos = data.list || []
      const isFirstPage = page === 1

      let videos
      if (isFirstPage) {
        videos = newVideos
      } else {
        // 追加前按 videoId 去重（防服务端并发竞态导致的边界重复）
        const existingIds = new Set(this.data.videos.map(v => v.id))
        videos = this.data.videos.concat(newVideos.filter(v => !existingIds.has(v.id)))
      }

      this.setData({
        videos,
        hasMore: data.hasMore !== false,
        loading: false,
        loadingMore: false
      })

      // swiper 首次渲染不会触发 bindchange，首条视频曝光需手动补报
      if (isFirstPage) {
        this.reportFirstVideoExposure(newVideos)
      }
    }).catch(err => {
      if (seq !== this._requestSeq) return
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
