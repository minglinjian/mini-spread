/**
 * 分享图合成
 *
 * 微信分享卡片 API 无法把文字叠加到封面上（标题只能显示在卡片下方），
 * 因此「N人看过」角标通过隐藏 canvas 预合成到封面右下角:
 * 当前视频出现（首屏加载/滑动切换/卡片进入）后异步合成
 * （封面下载 + 绘制 + 导出临时文件），按 videoId 缓存，
 * 点分享时 onShareAppMessage 直接取缓存图；
 * 未就绪 / 合成失败 / playCount=0 时回退原封面，分享不受影响。
 *
 * 注意: 生产需在微信公众平台将 CDN 域名加入 downloadFile 合法域名
 * （canvas 下载封面依赖），未配置时合成失败自动回退。
 */

/** 分享图 5:4（微信分享卡片展示比例，同比例不裁切） */
const CANVAS_WIDTH = 750
const CANVAS_HEIGHT = 600

/** 角标样式（750 设计稿，白字 + 半透明黑底圆角胶囊） */
const BADGE = {
  fontSize: 26,
  color: '#ffffff',
  bgColor: 'rgba(0, 0, 0, 0.5)',
  paddingX: 24,
  paddingY: 12,
  margin: 28
}

/** 缓存上限（LRU，超出淘汰并释放临时文件） */
const MAX_CACHE = 5

/** 已合成图缓存: videoId → 临时文件路径 */
const cache = new Map()

/** 合成中的请求: videoId → Promise（并发去重） */
const pending = new Map()

/**
 * 确保当前视频的分享图已合成（异步预生成，不阻塞 UI）
 * video — 视频对象（canvas 固定位于页面 index.wxml，页面级查询即可）
 * playCount <= 0 或封面缺失时不合成（与旧「>0 才拼接」行为一致，卡片用原封面）
 * 成功返回临时文件路径，失败/跳过返回 null
 */
function ensureShareImage(video) {
  if (!video || !video.coverUrl || !(video.playCount > 0)) {
    return Promise.resolve(null)
  }

  // 已有缓存或合成中 → 直接复用
  if (cache.has(video.id)) return Promise.resolve(cache.get(video.id))
  if (pending.has(video.id)) return pending.get(video.id)

  const task = buildShareImage(video).then(path => {
    pending.delete(video.id)
    if (path) putCache(video.id, path)
    return path
  })

  pending.set(video.id, task)
  return task
}

/**
 * 取已合成的分享图；无缓存（未就绪/失败/playCount=0）返回 null，由调用方回退原封面
 */
function getShareImage(videoId) {
  return cache.get(videoId) || null
}

/**
 * 释放全部临时文件（页面卸载时兜底清理；正常由 LRU 淘汰逐条释放）
 */
function clearShareImages() {
  cache.forEach(path => unlinkQuietly(path))
  cache.clear()
}

/**
 * 合成分享图: 封面 cover 模式铺满 + 右下角「N人看过」半透明胶囊
 * 成功返回临时文件路径，失败 resolve(null)（静默回退，不阻塞分享）
 */
function buildShareImage(video) {
  return new Promise(resolve => {
    wx.createSelectorQuery()
      .select('#share-canvas')
      .fields({ node: true })
      .exec(res => {
        const canvas = res && res[0] && res[0].node
        if (!canvas) {
          console.warn('分享图合成失败: canvas 节点未找到')
          resolve(null)
          return
        }

        canvas.width = CANVAS_WIDTH
        canvas.height = CANVAS_HEIGHT
        const ctx = canvas.getContext('2d')

        const img = canvas.createImage()
        img.onload = () => {
          try {
            drawBadgeImage(ctx, img, video.playCount)
            wx.canvasToTempFilePath({
              canvas,
              fileType: 'png',
              success: r => resolve(r.tempFilePath),
              fail: err => {
                console.warn('分享图导出失败:', err)
                resolve(null)
              }
            })
          } catch (err) {
            console.warn('分享图绘制失败:', err)
            resolve(null)
          }
        }
        img.onerror = err => {
          console.warn('分享图封面下载失败:', err)
          resolve(null)
        }
        img.src = video.coverUrl
      })
  })
}

/**
 * 绘制: 封面 cover 模式铺满 + 右下角「N人看过」胶囊角标
 * cover 铺满时上下边完整保留（超宽封面左右裁切），角标位置不受封面比例影响
 */
function drawBadgeImage(ctx, img, playCount) {
  // 封面 cover 模式铺满（等比缩放取大边，居中裁切）
  const scale = Math.max(CANVAS_WIDTH / img.width, CANVAS_HEIGHT / img.height)
  const drawW = img.width * scale
  const drawH = img.height * scale
  ctx.drawImage(img, (CANVAS_WIDTH - drawW) / 2, (CANVAS_HEIGHT - drawH) / 2, drawW, drawH)

  // 右下角胶囊: 白字 + 半透明黑底圆角
  const text = playCount + '人看过'
  ctx.font = BADGE.fontSize + 'px sans-serif'
  const textWidth = ctx.measureText(text).width
  const pillW = textWidth + BADGE.paddingX * 2
  const pillH = BADGE.fontSize + BADGE.paddingY * 2
  const pillX = CANVAS_WIDTH - BADGE.margin - pillW
  const pillY = CANVAS_HEIGHT - BADGE.margin - pillH

  ctx.fillStyle = BADGE.bgColor
  roundRectPath(ctx, pillX, pillY, pillW, pillH, pillH / 2)
  ctx.fill()

  ctx.fillStyle = BADGE.color
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  ctx.fillText(text, pillX + pillW / 2, pillY + pillH / 2 + 1)
}

/**
 * 圆角矩形路径（canvas 2d 的 roundRect 在部分基础库不可用，用 arcTo 手绘）
 */
function roundRectPath(ctx, x, y, w, h, r) {
  ctx.beginPath()
  ctx.moveTo(x + r, y)
  ctx.arcTo(x + w, y, x + w, y + h, r)
  ctx.arcTo(x + w, y + h, x, y + h, r)
  ctx.arcTo(x, y + h, x, y, r)
  ctx.arcTo(x, y, x + w, y, r)
  ctx.closePath()
}

/**
 * 写入缓存；超出上限淘汰最旧条目并释放其临时文件
 */
function putCache(videoId, path) {
  if (cache.has(videoId)) {
    const old = cache.get(videoId)
    if (old && old !== path) unlinkQuietly(old)
  }
  cache.set(videoId, path)

  while (cache.size > MAX_CACHE) {
    const oldestId = cache.keys().next().value
    unlinkQuietly(cache.get(oldestId))
    cache.delete(oldestId)
  }
}

/**
 * 尽力释放临时文件（失败忽略，微信会自行回收 tmp 目录）
 */
function unlinkQuietly(path) {
  if (!path) return
  wx.getFileSystemManager().unlink({
    filePath: path,
    fail: () => {}
  })
}

module.exports = {
  ensureShareImage,
  getShareImage,
  clearShareImages
}
