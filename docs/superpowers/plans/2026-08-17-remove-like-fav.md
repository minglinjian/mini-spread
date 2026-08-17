# 移除点赞/收藏功能 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 点赞/收藏从全链路移除（小程序 UI/交互/上报 → 计数存储 → job 聚合 → 推荐接口字段 → 文档），分享功能与计数不受影响。

**Architecture:** 纯删除性改动，跨 5 个模块（小程序 action-bar、schema.sql、job-service、video-recommend-service、log-service 注释）+ design.md，各模块独立无编译依赖，按模块拆任务。历史数据保留（`t_video_action_log` 历史 like/fav 行不删、废弃 `t_video` 表不动）。生产 DDL 待办由用户手动执行。

**Tech Stack:** 微信小程序原生（WXML/WXSS/JS）、Java 8 + Spring Boot 2.7.18（javax.*，无 var/records/text blocks）、Maven（各服务 `-s settings.xml`）、MySQL 8

**Spec:** [docs/superpowers/specs/2026-08-17-remove-like-fav-design.md](../specs/2026-08-17-remove-like-fav-design.md)

## Global Constraints

- 全库注释、文档、UI 文案、commit message 均为中文；commit 遵循 conventional commits。
- **历史数据保留**：不删除 `t_video_action_log` 历史 like/fav 行；不动已废弃的 `t_video` 表（含其旧计数列）。
- **share/play 计数与逻辑零改动**；log-service 无白名单，代码零改动（仅注释）。
- video-admin-service / video-admin-web 零改动（已确认无 like/fav 引用）。
- 仓库无自动化测试惯例；后端验证 = `mvn -s settings.xml -q -DskipTests compile`（本机无 Docker，无需启动容器）；小程序验证 = `node --check` + 交叉核对 + 用户开发者工具/真机（Task 7）。
- 提交纪律：任务 1~6 各自提交，Task 7 末尾合并为一个提交（合并前确认未推送）。

---

### Task 1: 小程序 action-bar 移除点赞/收藏

**Files:**
- Modify: `frontends/wechat-app/components/action-bar/action-bar.wxml`（整文件重写）
- Modify: `frontends/wechat-app/components/action-bar/action-bar.wxss`（整文件重写）
- Modify: `frontends/wechat-app/components/action-bar/action-bar.js`（整文件重写）
- Modify: `frontends/wechat-app/utils/reporter.js:5-13`（注释枚举去掉 like/fav 两行）

**Interfaces:**
- Consumes: 无（自包含）。
- Produces: action-bar 对外契约不变：props `video`（含 `shareCount`）/`userId`、事件 `bindtap="onShare"`（宿主 `pages/index/index.wxml` 继续按 `video="{{item}}" userId="{{userId}}"` 使用，无需改动）；`utils/reporter.js` 导出 `{ report }` 不变。

- [ ] **Step 1: 重写 action-bar.wxml**

用 `frontends/wechat-app/components/action-bar/action-bar.wxml` 整文件替换为：

```xml
<!--
  action-bar 组件
  视频右侧操作栏: 分享

  props:
    video  — 视频数据 { id, shareCount }
    userId — 当前用户ID
-->
<view class="action-bar">
  <!-- 分享 -->
  <view class="action-item" bindtap="onShare">
    <view class="icon-share"></view>
    <text class="count">{{video.shareCount || 0}}</text>
  </view>
</view>
```

- [ ] **Step 2: 重写 action-bar.wxss**

用 `frontends/wechat-app/components/action-bar/action-bar.wxss` 整文件替换为：

```css
/**
 * action-bar 样式
 * 抖音式: 无衬底白色描边 SVG 图标（URL 编码 data-URI 内联）
 * 定位: 悬浮画面右侧，底部与左下标题区对齐、位于进度条上方
 */
.action-bar {
  position: absolute;
  right: 16rpx;
  bottom: calc(108rpx + env(safe-area-inset-bottom));
  display: flex;
  flex-direction: column;
  align-items: center;
  z-index: 30;
}

/* 单个操作项 */
.action-item {
  display: flex;
  flex-direction: column;
  align-items: center;
}

/* 分享: 白色描边弧形箭头（无激活态，SVG data-URI 内联） */
.icon-share {
  width: 48rpx;
  height: 48rpx;
  background-repeat: no-repeat;
  background-size: 100% 100%;
  background-image: url("data:image/svg+xml,%3Csvg%20xmlns='http://www.w3.org/2000/svg'%20viewBox='0%200%2048%2048'%3E%3Cpath%20d='M12%2031%20C14%2019%2022%2013%2034%2012%20M26.27%209.93%20L34%2012%20L31.93%204.27'%20fill='none'%20stroke='%23ffffff'%20stroke-width='3'%20stroke-linecap='round'%20stroke-linejoin='round'/%3E%3C/svg%3E");
}

/* 计数文字 */
.count {
  margin-top: 8rpx;
  color: #ffffff;
  font-size: 20rpx;
  line-height: 1;
  text-shadow: 0 1rpx 2rpx rgba(0, 0, 0, 0.5);
}
```

- [ ] **Step 3: 重写 action-bar.js**

用 `frontends/wechat-app/components/action-bar/action-bar.js` 整文件替换为：

```js
/**
 * action-bar 组件
 *
 * 视频右侧操作栏:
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

  methods: {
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
```

- [ ] **Step 4: reporter.js 注释枚举去掉 like/fav**

将 [reporter.js:5-13](frontends/wechat-app/utils/reporter.js#L5-L13) 的注释块：

```js
 * action 枚举:
 *   login    — 用户登录
 *   refresh  — 下拉刷新
 *   exposure — 视频曝光（swiper 切换到该视频）
 *   play     — 视频开始播放
 *   click    — 点击视频
 *   like     — 点赞
 *   share    — 分享
 *   fav      — 收藏
```

替换为：

```js
 * action 枚举:
 *   login    — 用户登录
 *   refresh  — 下拉刷新
 *   exposure — 视频曝光（swiper 切换到该视频）
 *   play     — 视频开始播放
 *   click    — 点击视频
 *   share    — 分享
```

- [ ] **Step 5: 静态校验**

- `node --check frontends/wechat-app/components/action-bar/action-bar.js` 语法通过；
- `grep -rn "like\|fav\|Like\|Fav\|点赞\|收藏" frontends/wechat-app/` 输出为空（全小程序无残留）；
- `grep -n "icon-share"` 确认 wxml 引用类与 wxss 定义一一对应，无孤儿类。

- [ ] **Step 6: Commit**

```bash
git add frontends/wechat-app/components/action-bar/ frontends/wechat-app/utils/reporter.js
git commit -m "feat: 小程序移除点赞/收藏（action-bar 仅保留分享）"
```

---

### Task 2: schema.sql 清理 like/fav 计数列与枚举

**Files:**
- Modify: `backend/data/schema.sql:69-77`（t_video_stat 删两列）
- Modify: `backend/data/schema.sql:115`（action 注释枚举）

**Interfaces:**
- Consumes: 无。
- Produces: `t_video_stat` 仅剩 `share_count`/`play_count`（Task 3 的 INSERT 列与之对齐）；废弃 `t_video` 表保持不变。

- [ ] **Step 1: t_video_stat 删列**

将 schema.sql 第 69-77 行：

```sql
CREATE TABLE IF NOT EXISTS t_video_stat (
    id          BIGINT          NOT NULL                 COMMENT '视频ID，对应 t_video_info.id',
    like_count  INT             NOT NULL DEFAULT 0       COMMENT '点赞数(定时聚合)',
    share_count INT             NOT NULL DEFAULT 0       COMMENT '分享数(定时聚合)',
    fav_count   INT             NOT NULL DEFAULT 0       COMMENT '收藏数(定时聚合)',
    play_count  INT             NOT NULL DEFAULT 0       COMMENT '播放数(定时聚合)',
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后聚合时间',
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='视频计数表';
```

替换为：

```sql
CREATE TABLE IF NOT EXISTS t_video_stat (
    id          BIGINT          NOT NULL                 COMMENT '视频ID，对应 t_video_info.id',
    share_count INT             NOT NULL DEFAULT 0       COMMENT '分享数(定时聚合)',
    play_count  INT             NOT NULL DEFAULT 0       COMMENT '播放数(定时聚合)',
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后聚合时间',
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='视频计数表';
```

- [ ] **Step 2: action 注释枚举更新**

将第 115 行：

```sql
    action      VARCHAR(32)     NOT NULL                 COMMENT '行为: exposure/play/like/share/fav/click',
```

替换为：

```sql
    action      VARCHAR(32)     NOT NULL                 COMMENT '行为: exposure/play/share/click',
```

- [ ] **Step 3: 校验**

`grep -n "like\|fav" backend/data/schema.sql` — 输出应只剩第 30-45 行已废弃 `t_video` 表的 3 处（like_count/share_count/fav_count 列，按 spec 不动）；`t_video_stat` 与 action 注释无残留。

- [ ] **Step 4: Commit**

```bash
git add backend/data/schema.sql
git commit -m "feat: schema 移除 like/fav 计数列与动作枚举"
```

---

### Task 3: job-service 聚合去 like/fav

**Files:**
- Modify: `backend/job-service/src/main/java/com/minispread/job/schedule/CountAggregateJob.java:14-23`（类注释）
- Modify: `backend/job-service/src/main/java/com/minispread/job/schedule/CountAggregateJob.java:64-84`（聚合写入）

**Interfaces:**
- Consumes: Task 2 的 `t_video_stat` 新列结构（share_count/play_count）。
- Produces: 无（行为对齐 spec：只写 share/play，热门 ZSet 重建逻辑不变）。

- [ ] **Step 1: 类注释更新**

将第 18 行：

```java
     * 1. 从 t_video_action_log 聚合 play/like/share/fav 计数
```

替换为：

```java
     * 1. 从 t_video_action_log 聚合 play/share 计数
```

- [ ] **Step 2: 聚合写入去两列**

将第 64-84 行循环体中的取数与写入块：

```java
            // 3. upsert 写入 t_video_stat（EXISTS 门控跳过不存在于 t_video_info 的视频，避免孤儿行；新视频可能无统计行，纯 UPDATE 会漏写）
            for (Map.Entry<Long, Map<String, Integer>> entry : videoStats.entrySet()) {
                Long videoId = entry.getKey();
                Map<String, Integer> stats = entry.getValue();

                int likes = stats.getOrDefault("like", 0);
                int shares = stats.getOrDefault("share", 0);
                int favs = stats.getOrDefault("fav", 0);
                int plays = stats.getOrDefault("play", 0);

                jdbcTemplate.update(
                        "INSERT INTO t_video_stat (id, like_count, share_count, fav_count, play_count) " +
                                "SELECT ?, ?, ?, ?, ? " +
                                "WHERE EXISTS (SELECT 1 FROM t_video_info i WHERE i.id = ?) " +
                                "ON DUPLICATE KEY UPDATE " +
                                "like_count = VALUES(like_count), " +
                                "share_count = VALUES(share_count), " +
                                "fav_count = VALUES(fav_count), " +
                                "play_count = VALUES(play_count)",
                        videoId, likes, shares, favs, plays, videoId);
            }
```

替换为：

```java
            // 3. upsert 写入 t_video_stat（EXISTS 门控跳过不存在于 t_video_info 的视频，避免孤儿行；新视频可能无统计行，纯 UPDATE 会漏写）
            for (Map.Entry<Long, Map<String, Integer>> entry : videoStats.entrySet()) {
                Long videoId = entry.getKey();
                Map<String, Integer> stats = entry.getValue();

                int shares = stats.getOrDefault("share", 0);
                int plays = stats.getOrDefault("play", 0);

                jdbcTemplate.update(
                        "INSERT INTO t_video_stat (id, share_count, play_count) " +
                                "SELECT ?, ?, ? " +
                                "WHERE EXISTS (SELECT 1 FROM t_video_info i WHERE i.id = ?) " +
                                "ON DUPLICATE KEY UPDATE " +
                                "share_count = VALUES(share_count), " +
                                "play_count = VALUES(play_count)",
                        videoId, shares, plays, videoId);
            }
```

- [ ] **Step 3: 编译校验**

```bash
cd backend/job-service && mvn -s settings.xml -q -DskipTests compile
```

预期：BUILD SUCCESS，无报错。

- [ ] **Step 4: 残留检查**

`grep -rn "like\|fav" backend/job-service/src` 输出为空。

- [ ] **Step 5: Commit**

```bash
git add backend/job-service/src/main/java/com/minispread/job/schedule/CountAggregateJob.java
git commit -m "feat: job-service 聚合移除 like/fav 计数"
```

---

### Task 4: video-recommend-service 去 like/fav 字段

**Files:**
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/entity/Video.java:30-37`（删两个字段）
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/dto/VideoVO.java`（删字段 + from() 两行 + 类注释）
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/mapper/VideoMapper.java:26-28`（SELECT 去两行）

**Interfaces:**
- Consumes: 无。
- Produces: 推荐接口响应对象 `VideoVO` 字段变为 `id/title/coverUrl/videoUrl/duration/shareCount/playCount`（小程序 Task 1 后只消费 `shareCount`，无消费者破损）。

- [ ] **Step 1: Video 实体删字段**

将 [Video.java:30-31](backend/video-recommend-service/src/main/java/com/minispread/recommend/entity/Video.java#L30-L31) 的：

```java
    /** 点赞数 — JOIN t_video_stat 填充 */
    private Integer likeCount;
```

整段删除；将 [Video.java:36-37](backend/video-recommend-service/src/main/java/com/minispread/recommend/entity/Video.java#L36-L37) 的：

```java
    /** 收藏数 — JOIN t_video_stat 填充 */
    private Integer favCount;
```

整段删除（保留 `shareCount`/`playCount`）。

- [ ] **Step 2: VideoVO 删字段与转换**

删除 [VideoVO.java](backend/video-recommend-service/src/main/java/com/minispread/recommend/dto/VideoVO.java) 中：

```java
    private Integer likeCount;
```

与：

```java
    private Integer favCount;
```

两行；`from()` 中删除：

```java
                video.getLikeCount(),
```

与：

```java
                video.getFavCount(),
```

两行；类注释：

```java
 * 本地路径转为完整 URL；响应字段与旧版完全一致（含计数，不含 cate/keyword/tags）
```

替换为：

```java
 * 本地路径转为完整 URL；响应含播放/分享计数，不含 cate/keyword/tags
```

- [ ] **Step 3: VideoMapper SELECT 去两行**

将 [VideoMapper.java:25-29](backend/video-recommend-service/src/main/java/com/minispread/recommend/mapper/VideoMapper.java#L25-L29) 的：

```java
            "SELECT v.*, " +
            "  COALESCE(s.like_count, 0)  AS like_count, " +
            "  COALESCE(s.share_count, 0) AS share_count, " +
            "  COALESCE(s.fav_count, 0)   AS fav_count, " +
            "  COALESCE(s.play_count, 0)  AS play_count " +
```

替换为：

```java
            "SELECT v.*, " +
            "  COALESCE(s.share_count, 0) AS share_count, " +
            "  COALESCE(s.play_count, 0)  AS play_count " +
```

- [ ] **Step 4: 编译校验**

```bash
cd backend/video-recommend-service && mvn -s settings.xml -q -DskipTests compile
```

预期：BUILD SUCCESS（若报错说明有其它文件引用已删字段，`grep -rn "likeCount\|favCount" src` 定位并报告 BLOCKED）。

- [ ] **Step 5: 残留检查**

`grep -rn "like\|fav" backend/video-recommend-service/src` 输出为空。

- [ ] **Step 6: Commit**

```bash
git add backend/video-recommend-service/src/main/java/com/minispread/recommend/
git commit -m "feat: recommend-service 响应移除 like/fav 计数字段"
```

---

### Task 5: log-service 注释枚举更新（4 处）

**Files:**
- Modify: `backend/log-service/src/main/java/com/minispread/log/service/impl/LogServiceImpl.java:62`
- Modify: `backend/log-service/src/main/java/com/minispread/log/entity/VideoActionLog.java:13,29`
- Modify: `backend/log-service/src/main/java/com/minispread/log/dto/ActionRequest.java`（action 字段注释）
- Modify: `backend/log-service/src/main/java/com/minispread/log/controller/LogController.java`（接口文档注释）

**Interfaces:**
- Consumes: 无。
- Produces: 无代码逻辑变化（default 分支继续接收任意 action，spec §3.5）。

- [ ] **Step 1: LogServiceImpl 注释**

将第 62 行：

```java
                // 视频行为日志: exposure / play / like / share / fav / click
```

替换为：

```java
                // 视频行为日志: exposure / play / share / click
```

- [ ] **Step 2: VideoActionLog 两处注释**

将第 13 行：

```java
 * 与视频ID关联: exposure / play / like / share / fav / click
```

替换为：

```java
 * 与视频ID关联: exposure / play / share / click
```

将第 29 行：

```java
     * 行为类型: exposure / play / like / share / fav / click
```

替换为：

```java
     * 行为类型: exposure / play / share / click
```

- [ ] **Step 3: ActionRequest 注释**

将：

```java
     * - exposure/play/like/share/fav/click → t_video_action_log
```

替换为：

```java
     * - exposure/play/share/click → t_video_action_log
```

- [ ] **Step 4: LogController 注释**

将：

```java
     *   exposure — 视频曝光
     *   play     — 视频播放
     *   like     — 点赞
     *   share    — 分享
     *   fav      — 收藏
     *   click    — 点击
```

替换为：

```java
     *   exposure — 视频曝光
     *   play     — 视频播放
     *   share    — 分享
     *   click    — 点击
```

- [ ] **Step 5: 校验**

```bash
cd backend/log-service && mvn -s settings.xml -q -DskipTests compile
grep -rn "like\|fav" backend/log-service/src   # 输出为空
```

- [ ] **Step 6: Commit**

```bash
git add backend/log-service/src
git commit -m "feat: log-service 注释枚举移除 like/fav"
```

---

### Task 6: design.md 文档同步

**Files:**
- Modify: `docs/design.md` 共 8 组改动（其中第 2 组含两行删除；行号以当前文件为准，改动前先 `grep -n "like\|fav\|点赞\|收藏" docs/design.md` 核对）

**Interfaces:**
- Consumes: Task 1~5 的最终形态（与代码一致）。
- Produces: design.md 不再出现 like/fav 表述。

- [ ] **Step 1: 逐处替换**

按顺序执行以下 9 处 Edit（old_string 必须与文件逐字一致）：

1. 第 7 行：
   - old: `- **微信小程序端（wechat-app）**：用户以全屏滑动方式浏览视频流，支持播放、点赞、收藏、分享，所有行为上报日志。`
   - new: `- **微信小程序端（wechat-app）**：用户以全屏滑动方式浏览视频流，支持播放、分享，所有行为上报日志。`

2. `t_video_stat` 字段表（约 348-350 行）：删除 `like_count`、`fav_count` 两行：
   - 删除行：`| like_count | INT DEFAULT 0 | 点赞数（job-service 定时聚合） |`
   - 删除行：`| fav_count | INT DEFAULT 0 | 收藏数（job-service 定时聚合） |`

3. 第 424 行：
   - old: `| action | VARCHAR(32) | exposure / play / like / share / fav / click |`
   - new: `| action | VARCHAR(32) | exposure / play / share / click |`

4. 第 625-626 行（推荐接口响应示例 JSON）：
   - old:
     ```
           "likeCount": 100, "shareCount": 50,
           "favCount": 30, "playCount": 1000
     ```
   - new:
     ```
           "shareCount": 50, "playCount": 1000
     ```

5. 第 651-652 行（补全 SQL 示例）：
   - old:
     ```
       g. SELECT v.*, COALESCE(s.like_count,0) AS like_count, COALESCE(s.share_count,0) AS share_count,
            COALESCE(s.fav_count,0) AS fav_count, COALESCE(s.play_count,0) AS play_count
     ```
   - new:
     ```
       g. SELECT v.*, COALESCE(s.share_count,0) AS share_count, COALESCE(s.play_count,0) AS play_count
     ```

6. 第 747-749 行（job 聚合逻辑示例）：
   - old:
     ```
       2. 按 video_id 汇总 like/share/fav/play 次数
       3. INSERT INTO t_video_stat (id, like_count, share_count, fav_count, play_count)
          VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE like_count=VALUES(like_count), ...（新视频无统计行，纯 UPDATE 会漏写）
     ```
   - new:
     ```
       2. 按 video_id 汇总 share/play 次数
       3. INSERT INTO t_video_stat (id, share_count, play_count)
          VALUES (?,?,?) ON DUPLICATE KEY UPDATE share_count=VALUES(share_count), play_count=VALUES(play_count)（新视频无统计行，纯 UPDATE 会漏写）
     ```

7. 第 1225 行（组件表）：
   - old: `| \`components/action-bar\` | 点赞/收藏/分享按钮（抖音式 URL 编码 SVG data-URI 描边图标 + 激活态彩色实心 + 回弹动效）+ 上报 |`
   - new: `| \`components/action-bar\` | 分享按钮（抖音式 URL 编码 SVG data-URI 弧形箭头图标 + 计数）+ 上报 |`

8. 第 1235 行（API 映射表）：
   - old: `| 点赞/收藏/分享/播放 | \`reporter.report(userId, videoId, action)\`（visitorId 模式 userId 为空仍上报） |`
   - new: `| 分享/播放 | \`reporter.report(userId, videoId, action)\`（visitorId 模式 userId 为空仍上报） |`

- [ ] **Step 2: 残留检查**

`grep -n "like\|fav\|点赞\|收藏" docs/design.md` 输出为空。

- [ ] **Step 3: Commit**

```bash
git add docs/design.md
git commit -m "docs: design.md 移除 like/fav 表述"
```

---

### Task 7: 联调验证（用户）+ 合并提交 + 生产待办

**Files:** 无（验证与 git 操作）

**Interfaces:**
- Consumes: Task 1~6 全部产物。
- Produces: 单一合并提交 `feat: 移除点赞/收藏功能（小程序 + 后端 + 文档）`。

- [ ] **Step 1: 用户验证（需用户配合，Claude 无法执行 GUI/真机）**

将以下清单交给用户确认：

1. 后端本地联调（用户环境，需 `WECHAT_SECRET`/`COS_*`/`MINI_SPREAD_RECOMMEND_VALID_CATES` 环境变量 + 本地 MySQL/Redis，并按 spec 先对本地库执行 `ALTER TABLE t_video_stat DROP COLUMN like_count, DROP COLUMN fav_count;`）：
   - [ ] recommend 接口响应无 like/fav 字段，feed 正常返回；
   - [ ] exposure/play/share/click 上报落库正常；
   - [ ] job 聚合后 `t_video_stat` 仅 share/play 更新、`video:popular` 正常重建、job 无 SQL 报错。
2. 小程序：
   - [ ] 开发者工具编译无报错；
   - [ ] 真机预览：操作栏只剩分享图标（白描边箭头 + 计数），点击分享行为与改版前一致。

- [ ] **Step 2: 确认未推送后合并本任务提交**

```bash
git log origin/main..HEAD --oneline   # 输出应为空（本任务提交均未推送；若非空，先征询用户）
git log --oneline -10                 # 找到 Task 1 提交的父提交（应为本计划的 plan docs 提交，即 Task 1 提交的上一个）
git reset --soft <上一步找到的父提交>
git commit -m "feat: 移除点赞/收藏功能（小程序 + 后端 + 文档）

Co-Authored-By: Claude <noreply@anthropic.com>"
```

合并范围说明：本任务实现类提交（Task 1~6）合并为一个 `feat:` 提交；spec/plan 文档提交保持独立。

- [ ] **Step 3: 复核**

```bash
git log --oneline -4   # 应为: feat 合并提交、plan docs 提交、spec docs 提交、上一任务 feat 提交
git status             # 工作区干净
```

- [ ] **Step 4: 生产 CVM 待办（用户手动执行，先代码后删列）**

在最终汇报中向用户列明（由控制器在任务完成后写入 memory 待办，模式同 t_video_info 重构）：

1. 先部署新代码（job-service 停止写 `like_count`/`fav_count`）；
2. 再执行 `ALTER TABLE t_video_stat DROP COLUMN like_count, DROP COLUMN fav_count;`
