# feed 操作栏（点赞/收藏/分享）抖音化改版方案

- 日期：2026-08-17
- 状态：已与用户确认，待实现
- 范围：小程序 `components/action-bar`（wxml/wxss/js）、`docs/design.md` 一行描述更新

## 1. 背景与目标

小程序 feed 页右侧操作栏（点赞/收藏/分享）观感差：图标为 Unicode 字符（♥/⭐/↗），跨机型渲染不一致（emoji/文本两种形态，与早期 `▶` 在 iOS 上渲染成灰方块同类问题）；圆形半透明衬底不是抖音风格；无点击反馈动效。

目标：参考抖音，把操作栏改为「无衬底、白色描边 SVG 图标 + 激活态彩色实心 + 放大回弹动效」，纯前端视觉改版。

## 2. 现状

- `action-bar.wxml`：三个 `<text class="icon">` 承载字符图标（♥/⭐/↗），外层 80rpx 圆形 `rgba(0,0,0,0.4)` 衬底。
- `action-bar.wxss`：`position: absolute; right: 20rpx; bottom: 200rpx`；激活态为红色/黄色衬底 + 变色字符。
- `action-bar.js`：点赞/收藏乐观计数 + `reporter.report`；分享 `onShare` 调 `wx.showShareMenu` + `triggerEvent('share')`（**本次不改行为**）。
- 仓库无任何图片资源；小程序无 npm 构建；无自动化测试（验证靠开发者工具 + 真机预览）。

## 3. 总体方案

图标以 **base64 SVG data-URI** 内联在 WXSS `background-image` 中（纯文本可 review、任意分辨率清晰、零二进制资源、零新依赖）。共 5 个状态图，统一 viewBox 48×48、描边约 3px：

| 图标 | 常态 | 激活态 |
|---|---|---|
| 点赞（心形） | 白色描边心形 | `#fe2c55` 红色实心心形 |
| 收藏（星形） | 白色描边星形 | `#ffc832` 金黄色实心星形 |
| 分享（弧形箭头） | 白色描边弧形箭头 | 无激活态 |

视觉规格（对比现状）：

| 元素 | 现状 | 改后 |
|---|---|---|
| 图标载体 | 80rpx 圆形半透明衬底 + 字符 | 无衬底，48rpx SVG 直接叠在画面上 |
| 计数文字 | 22rpx 白字 + 阴影 | 20rpx 白字 + `text-shadow`（不变更语义，仅微调） |
| 栏位置 | `right: 20rpx; bottom: 200rpx` | `right: 16rpx; bottom: calc(108rpx + env(safe-area-inset-bottom))`，与左下标题区底部对齐、悬浮于进度条上方 |
| 元素间距 | icon→计数 8rpx，item 间 40rpx | icon→计数 8rpx，item 间 32rpx |

## 4. 具体改动

### 4.1 `action-bar.wxml`

- `<text class="icon">♥</text>` 替换为 `<view class="icon-heart {{isLiked ? 'liked' : ''}} {{likePop ? 'pop' : ''}}"></view>`；收藏（`icon-star`）、分享（`icon-share`）同理。
- 事件绑定不变：`bindtap="onLike" / "onFav" / "onShare"`。
- 计数 `<text class="count">` 保留。

### 4.2 `action-bar.wxss` 重写

- 移除 `.icon-wrapper` 衬底与字符样式；新增 `.icon-heart / .icon-star / .icon-share`，各含常态与激活态两条 base64 SVG data-URI。
- 新增 `@keyframes pop`（`scale 1 → 1.3 → 0.92 → 1`，250ms ease-out），作用于 `.pop` 态图标。
- 栏定位、间距按上表调整。

### 4.3 `action-bar.js` 小改

- data 新增 `likePop` / `favPop` 两个布尔位；点击时置 true，300ms 后 setTimeout 复位（保证连续点击可重复触发动画）。
- **业务逻辑零改动**：乐观计数、`reporter.report`、`onShare` 全部保持原样。

### 4.4 `docs/design.md`

- 仅更新 `components/action-bar` 一行描述（图标实现方式：字符 → base64 SVG data-URI）。

## 5. 不做的事（明确排除）

- **分享点击行为不修复**（现状不弹分享面板，已确认本次不动）。
- 底部信息区不新增元素（`@作者`/音乐行等），仅确认与操作栏无重叠；[video-card.wxss](video-card.wxss) 预留的 `right: 160rpx` 足够，预计零改动。
- 不新增头像占位、不新增评论入口。
- 无后端改动、无数据模型改动。

## 6. 风险与回退

- **SVG data-URI 兼容性**：极老 Android webview 对 CSS `background-image` 的 SVG data-URI 有历史怪癖。计划中安排微信开发者工具 + iOS/Android 真机各验证一次；若真机渲染异常，回退方案为 PNG 图片资源（本次不做，届时另起方案）。

## 7. 验证方式

仓库无自动化测试惯例，验证方式：

1. 微信开发者工具编译通过、无 WXSS 报错；
2. 真机预览截图对比：白心/红心（已赞）、白星/黄星（已藏）、分享箭头各态正常渲染；
3. 回弹动效在连续快速点击时可重复触发；
4. 计数与日志上报行为与改版前一致（点赞/收藏切换计数 ±1，`reporter` 照常）。
