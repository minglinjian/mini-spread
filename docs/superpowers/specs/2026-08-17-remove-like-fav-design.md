# 移除点赞/收藏功能方案

- 日期：2026-08-17
- 状态：已实现（2026-08-18 归档标注）
- 范围：小程序 action-bar + reporter 注释、schema.sql、job-service、video-recommend-service、log-service 注释、docs/design.md、生产 CVM DDL 待办

## 1. 背景与目标

点赞/收藏功能没有服务端持久化（无「我的点赞/收藏」记录与页面），按钮只是本地状态切换 + 日志上报，计数由 job-service 从日志聚合——对学习项目而言是纯展示性功能。用户决定将其从全链路移除。

目标：

1. 小程序操作栏只保留分享；
2. 后端计数存储（`t_video_stat`）、聚合（job-service）、接口字段（recommend）同步清理 like/fav；
3. **分享功能与计数不受影响**；
4. **历史数据保留**：`t_video_action_log` 历史 like/fav 行不删除；已废弃的 `t_video` 表不动（待手动删除）。

## 2. 现状（like/fav 全链路引用点）

| 位置 | 引用 |
|---|---|
| `components/action-bar`（wxml/wxss/js） | 点赞/收藏按钮、心形/星形 SVG、`isLiked/isFaved/displayLikeCount/displayFavCount/likePop/favPop`、`onLike/onFav`、`lifetimes`、上报调用 |
| `utils/reporter.js` | 注释枚举含 like/fav（无代码逻辑） |
| `schema.sql` `t_video_stat` | `like_count`/`fav_count` 两列 |
| `schema.sql` `t_video_action_log.action` | 注释枚举 `exposure/play/like/share/fav/click`（VARCHAR，无约束） |
| job-service `CountAggregateJob` | 聚合 like/fav → upsert 两列 |
| recommend `VideoVO`/`Video` | `likeCount`/`favCount` 字段及 `from()` 转换 |
| recommend `VideoMapper.selectByIdsIn` | SELECT `like_count`/`fav_count` |
| log-service | 无白名单逻辑（default 分支接收任意 action），仅 4 处注释枚举 |
| video-admin-service / video-admin-web | 无引用（已 grep 确认，零改动） |

## 3. 总体方案

### 3.1 小程序

- `action-bar.wxml`：删除点赞、收藏两个 `action-item`，只留分享。
- `action-bar.wxss`：删除心形（常态/激活）与星形（常态/激活）4 条 data-URI、`@keyframes pop`、`.icon-heart/.icon-star/.liked/.faved/.pop` 规则；保留 `.icon-share`、`.count`、`.action-bar` 定位与间距。
- `action-bar.js`：删除 `isLiked/isFaved/displayLikeCount/displayFavCount/likePop/favPop`、`onLike/onFav`、`lifetimes`、`video` observer 中的计数初始化；保留 `onShare`、`userId` 属性。
- `utils/reporter.js`：注释枚举去掉 `like`/`fav` 两行。

### 3.2 schema.sql

- `t_video_stat`：删除 `like_count`、`fav_count` 两列（保留 `share_count`、`play_count`）。
- `t_video_action_log.action` 注释：`exposure/play/like/share/fav/click` → `exposure/play/share/click`。
- 已废弃的 `t_video` 表（含旧计数列）不动。

### 3.3 job-service `CountAggregateJob`

- 聚合结果只取 `play`/`share`；INSERT 与 `ON DUPLICATE KEY UPDATE` 去掉 `like_count`/`fav_count` 两列；类注释同步。
- 热门 ZSet 重建逻辑（按 `play_count`）不变。

### 3.4 video-recommend-service

- `VideoVO`：删除 `likeCount`/`favCount` 字段与 `from()` 中对应两行；类注释由「响应字段与旧版完全一致（含计数，不含 cate/keyword/tags）」改为「本地路径转为完整 URL；响应含播放/分享计数，不含 cate/keyword/tags」。
- `Video` 实体：删除 `likeCount`/`favCount` 字段。
- `VideoMapper.selectByIdsIn`：SELECT 去掉 `like_count`/`fav_count` 两行（`share_count`/`play_count` 保留）。

### 3.5 log-service

- 无代码逻辑改动（default 分支继续接收任意 action）；更新 4 处注释枚举：`LogServiceImpl`、`VideoActionLog`（类/字段）、`ActionRequest`、`LogController` 文档。

### 3.6 docs/design.md

- 业务规则动作枚举、`t_video_stat` 字段表、action-bar 组件描述、核心交互 API 映射表（点赞/收藏行）、数据流描述中的 like/fav 表述同步移除。

## 4. 生产部署（CVM 待办，用户手动执行）

1. **先部署新代码**（job-service 停止写 `like_count`/`fav_count`）；
2. **再删列**：`ALTER TABLE t_video_stat DROP COLUMN like_count, DROP COLUMN fav_count;`（先代码后删列，避免旧代码 INSERT 报错；模式同 2026-08-15 t_video_info 重构的生产待办）；
3. 生产库 action 列注释不做 ALTER（纯注释，可选）。

## 5. 不做的事（明确排除）

- 不删除 `t_video_action_log` 历史 like/fav 行；
- 不动已废弃的 `t_video` 表；
- 不动 `share`/`play` 计数与相关逻辑；
- log-service 不新增 action 白名单校验；
- video-admin-service / video-admin-web 零改动。

## 6. 验证方式（仓库无自动化测试惯例）

1. 本地 mvn 直跑（dev）：recommend 接口响应无 like/fav 字段且 feed 正常返回；`exposure/play/share/click` 上报正常落库；job 聚合后 `t_video_stat` 仅 share/play 更新、`video:popular` 正常重建。
2. 小程序：开发者工具编译无报错；真机预览操作栏只剩分享图标（白描边箭头 + 计数），点击分享行为与改版前一致。
3. 生产：部署后执行 DDL，确认 job-service 无 SQL 报错。
