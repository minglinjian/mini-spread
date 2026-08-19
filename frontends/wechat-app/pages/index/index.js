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
const entryInfo = require('../../utils/entry')
const shareIdUtil = require('../../utils/shareId')
const visitor = require('../../utils/visitor')
const shareImage = require('../../utils/shareImage')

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

    // 入口识别: 分享卡片进入（query 含 share_id）→ 暂不加载推荐，等身份就绪后执行卡片流程；
    // 主动打开 → 现有流程不变（无 userId 也加载，userId 获取交给 app.js 状态机）
    const entry = entryInfo.getEntryInfo()
    if (entryInfo.classifyEntry(entry) === 'share_card') {
      this._shareEntry = {
        shareId: entry.query.share_id,
        scene: entry.scene,
        processed: false
      }

      // 时序防御: 身份已就绪（通知可能先于页面就绪）→ 立即执行卡片流程；
      // 未就绪 → 保持 loading 态，等 onLoginReady 触发
      if (app.globalData.userId || wx.getStorageSync('visitorId')) {
        this.runCardEntryFlow()
      }
    } else {
      this.loadVideos()
    }
  },

  /**
   * 热启动接管: 小程序已在运行中被分享卡片拉起时 onLoad 不重跑，在此识别并执行卡片流程
   * 冷启动时 onShow 紧随 onLoad 且入口 share_id 相同，由下方同入口守卫跳过，不会重复执行
   */
  onShow() {
    const entry = entryInfo.getEntryInfo()
    if (entryInfo.classifyEntry(entry) !== 'share_card') return

    const shareId = entry.query.share_id
    // 同一入口已由 onLoad 接管（冷启动 onShow 紧随 onLoad 即此情形）→ 不重复处理
    if (this._shareEntry && this._shareEntry.shareId === shareId) return

    // 新的卡片进入（热启动）: 作废旧 feed 的在途请求 → 重置列表 → 重新执行卡片流程
    this._requestSeq++
    this.setData({ videos: [], currentIndex: 0 })
    this._shareEntry = { shareId: shareId, scene: entry.scene, processed: false }

    // 身份就绪则立即执行；未就绪由 onLoginReady 现有分支触发（热启动时身份几乎必然已就绪）
    const app = getApp()
    if (app.globalData.userId || wx.getStorageSync('visitorId')) {
      this.runCardEntryFlow()
    }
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

    // 卡片进入: 身份就绪后执行卡片流程（拦截解锁重试与 visitorId 兜底均在此汇合）
    if (this._shareEntry && !this._shareEntry.processed) {
      this.runCardEntryFlow()
      return
    }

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
   * 卡片进入会话: 每次请求携带 share_id（备用参数，服务端仅记录回显）
   */
  buildRecommendUrl(page) {
    const app = getApp()
    const userId = app.globalData.userId || wx.getStorageSync('userId')
    this.setData({ userId })

    let url = '/api/video/recommend?page=' + page + '&size=' + this.data.size
    if (userId) {
      url += '&userId=' + userId
    }
    if (this._shareEntry && this._shareEntry.shareId) {
      url += '&shareId=' + this._shareEntry.shareId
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
      // 卡片进入的首次加载: 列表已有卡片视频，走追加去重分支（整体替换会冲掉卡片视频）
      const isCardFirstLoad = isFirstPage &&
        this._shareEntry && this.data.videos.length > 0

      let videos
      if (isFirstPage && !isCardFirstLoad) {
        videos = newVideos
      } else {
        // 追加前按 videoId 去重（防服务端并发竞态导致的边界重复；卡片视频保留首位）
        const existingIds = new Set(this.data.videos.map(v => v.id))
        videos = this.data.videos.concat(newVideos.filter(v => !existingIds.has(v.id)))
      }

      this.setData({
        videos,
        hasMore: data.hasMore !== false,
        loading: false,
        loadingMore: false
      })

      // 预合成当前视频的分享图（异步不阻塞 UI）
      this.prepareShareImage()

      // swiper 首次渲染不会触发 bindchange，首条视频曝光需手动补报
      // （卡片进入的首次加载跳过: 卡片视频曝光已由 runCardEntryFlow 补报）
      if (isFirstPage && !isCardFirstLoad) {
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

    // 预合成新当前视频的分享图（异步不阻塞 UI）
    this.prepareShareImage()

    // 距末尾还剩 2 个时预加载
    if (index >= this.data.videos.length - 2 && this.data.hasMore) {
      this.loadMore()
    }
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
  },

  /**
   * 微信分享回调（button open-type="share" 调起分享面板时触发）
   * 生成 share_id 随 path 下发；标题只保留纯标题（播放次数以「N人看过」角标
   * 合成在封面右下角）；分享图为预生成缓存，未就绪/失败/playCount=0 回退原封面；
   * 上报 t_share_log（分享次数不再统计）
   */
  onShareAppMessage() {
    const video = this.data.videos[this.data.currentIndex]
    if (!video) {
      // 极端时序（列表未就绪）: 返回默认卡片，不生成 share_id
      return { title: '视频流', path: '/pages/index/index' }
    }

    // 生成 share_id（身份: userId 优先，否则 visitorId）
    const app = getApp()
    const shareId = shareIdUtil.generateShareId({
      userId: app.globalData.userId || null,
      visitorId: visitor.getVisitorId(),
      videoId: video.id
    })

    // 上报分享表（生成失败不报: shareId 为空后端会忽略）
    if (shareId) {
      reporter.reportShare({
        userId: this.data.userId,
        videoId: video.id,
        shareId: shareId,
        entrySource: ''
      })
    }

    const path = shareId
      ? '/pages/index/index?share_id=' + shareId
      : '/pages/index/index'

    // 分享图: 合成图缓存未命中（未就绪/合成失败/playCount=0）→ 回退原封面
    return {
      title: video.title,
      path: path,
      imageUrl: shareImage.getShareImage(video.id) || video.coverUrl
    }
  },

  /**
   * 预合成当前视频的分享图（封面 + 「N人看过」角标）
   * 异步执行不阻塞 UI；结果按 videoId 缓存，onShareAppMessage 同步取用
   */
  prepareShareImage() {
    const video = this.data.videos[this.data.currentIndex]
    shareImage.ensureShareImage(video)
  },

  /**
   * 页面卸载: 释放已合成分享图的临时文件
   */
  onUnload() {
    shareImage.clearShareImages()
  },

  /**
   * 卡片进入流程（先身份 → 再卡片 → 再推荐列表）:
   * ① parseShareId 严格校验（防坏数据，不防伪造）——解析出的是分享者数据，
   *    与当前用户身份严格区分，仅用于上报
   * ② 上报点击卡片（注意: 是卡片的 video_id，解析失败为 0；share_id 原样保留）
   * ③ 按卡片 video_id 拉取视频信息 → 成功置列表首位并补报曝光，失败忽略卡片视频
   * ④ 加载推荐列表 → 追加到卡片视频后（首次加载走追加分支）
   */
  runCardEntryFlow() {
    const shareEntry = this._shareEntry
    if (!shareEntry || shareEntry.processed) return
    shareEntry.processed = true

    // 实时同步最新 userId（onLoginReady 刚拿到身份，data.userId 可能还是初值）
    const app = getApp()
    this.setData({ userId: app.globalData.userId || wx.getStorageSync('userId') })

    const shareId = shareEntry.shareId

    // ① 严格格式校验；解析出的是分享者数据，与当前用户身份严格区分，仅用于上报
    const parsed = shareIdUtil.parseShareId(shareId)

    let cardVideoId = 0
    let shareUser = 0
    let shareVisitor = ''
    if (parsed) {
      cardVideoId = parsed.videoId
      if (parsed.userFlag === 0) {
        shareUser = parsed.userId
      } else {
        shareVisitor = parsed.visitorId
      }
    }

    // ② 上报点击卡片（用卡片的 video_id；解析失败 video_id=0、分享者字段空）
    reporter.reportShareClick({
      userId: this.data.userId,
      videoId: cardVideoId,
      shareId: shareId,
      shareUser: shareUser,
      shareVisitor: shareVisitor,
      entrySource: 'share_card',
      scene: shareEntry.scene
    })

    // ③ 卡片视频信息 → 置列表首位（解析失败/接口失败跳过）
    const cardVideoReady = cardVideoId > 0
      ? api.call('GET', '/api/video/info?videoId=' + cardVideoId)
          .then(video => {
            this.setData({ videos: [video] })
            // 预合成卡片视频的分享图（异步不阻塞 UI）
            this.prepareShareImage()
            // 卡片视频为首条 → 补报曝光（swiper 首次渲染不触发 bindchange）
            reporter.report(this.data.userId, video.id, 'exposure')
            return true
          })
          .catch(err => {
            console.warn('卡片视频获取失败，忽略卡片视频:', err)
            return false
          })
      : Promise.resolve(false)

    // ④ 推荐列表追加到卡片视频后（卡片视频无论成败均加载常规推荐）
    cardVideoReady.then(() => {
      this.loadVideos()
    })
  }
})
