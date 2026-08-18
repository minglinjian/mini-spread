# t_video → t_video_info 重构设计

- 状态：已实现（2026-08-18 归档标注）

## 概述

将视频主表从 `t_video` 重构为 `t_video_info`（新建表，旧表不动、后续手动删除），计数列拆分到独立统计表 `t_video_stat`，视频新增 cate（分类 id）/ keyword（关键词）/ tags（标签）三个元数据字段，上传默认 status=0（人工审核后手动发布）。

核心变更：

- 新表 `t_video_info`：11 字段，无计数列；`file_path` 命名为 `video_path`
- 新表 `t_video_stat`：计数列独立成表，job-service 回写目标随之迁移
- 管理后台：过滤/展示/编辑/上传/批量上传全部支持 cate/keyword/tags
- 推荐服务：改读 `t_video_info` + LEFT JOIN `t_video_stat`，响应字段不变
- 小程序：零改动

---

## 决策记录

| 决策点 | 结论 |
|---|---|
| 计数列去留 | 拆到独立表 `t_video_stat(id, like_count, share_count, fav_count, play_count, updated_at)` |
| C 端计数展示 | 保留，推荐服务补全时 LEFT JOIN 统计表读计数 |
| cate 形态 | 分类 id，精确匹配；离线已做好映射，后端只管存/显 id，**不建字典表、不做校验** |
| 批量上传 | CSV 扩为 6 列，入库同样 status=0 |
| 推荐接口响应 | 不携带 cate/keyword/tags，VideoVO 字段与现状一致 |
| 字段命名 | 新表视频文件列名为 `video_path`（非 file_path）；实体属性 `videoPath` |
| 数据迁移 | 不做，新表从空开始，旧 `t_video` 数据废弃 |

默认拍板项（无异议即生效）：

- `cate` 类型 VARCHAR(32)（离线 id 形态未知，字符串最灵活）
- CSV 6 列顺序：`标题,分类,关键词,标签,封面,视频`（新字段插在文件路径前）
- 上传时 cate/keyword/tags 均可选，默认空串

---

## 数据库设计（schema.sql）

### 新增 `t_video_info` — 视频管理服务写入，推荐服务只读

```sql
CREATE TABLE IF NOT EXISTS t_video_info (
    id          BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '视频ID',
    title       VARCHAR(128)    NOT NULL DEFAULT ''      COMMENT '标题',
    cover_path  VARCHAR(512)    NOT NULL DEFAULT ''      COMMENT '封面图 COS key',
    video_path  VARCHAR(512)    NOT NULL DEFAULT ''      COMMENT '视频文件 COS key',
    cate        VARCHAR(32)     NOT NULL DEFAULT ''      COMMENT '分类ID（离线映射，只存ID不做校验）',
    keyword     VARCHAR(256)    NOT NULL DEFAULT ''      COMMENT '关键词，逗号分隔',
    tags        VARCHAR(256)    NOT NULL DEFAULT ''      COMMENT '标签，逗号分隔',
    status      TINYINT         NOT NULL DEFAULT 0       COMMENT '状态: 1-已发布 0-未上架(上传默认0，人工审核后发布)',
    duration    INT             NOT NULL DEFAULT 0       COMMENT '时长(秒)',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上传时间',
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (id),
    KEY idx_status (status),
    KEY idx_cate (cate)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='视频信息表';
```

- 原 `idx_status_play (status, play_count)` 随计数列拆分而废弃，改为 `idx_status` + `idx_cate`（cate 过滤为等值查询）
- status 语义变化：`0-未上架`（涵盖新上传待审核与已下架）、`1-已发布`

### 新增 `t_video_stat` — job-service 写入，推荐服务只读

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

- `id` 即视频 ID（非自增，对应 `t_video_info.id`），无外键约束（与项目现状一致：全库无 FK）
- 无行为日志的新视频没有 stat 行，读取方用 COALESCE 兜底 0

### 旧表 `t_video` 处理

- 建表语句**保留**在 schema.sql，注释标注「已废弃（迁移至 t_video_info + t_video_stat），待手动删除」
- 不做数据迁移、不改旧表结构，由用户后续手动删除

---

## 服务改动

### video-admin-service (:8082)

| 文件 | 改动 |
|---|---|
| `entity/Video.java` | `@TableName("t_video_info")`；删除 4 个计数字段；`filePath` → `videoPath`；新增 `cate`/`keyword`/`tags` |
| `mapper/VideoMapper.java` | 两个 @Select 改表名；新增 `cate` 等值过滤参数：`AND cate = #{cate}` |
| `dto/SaveVideoRequest.java` | 新增 `cate`/`keyword`/`tags`（String，可空，默认空串） |
| `service/impl/VideoAdminServiceImpl.java` | 见下 |
| `service/VideoAdminService.java` | 接口签名同步 |
| `controller/VideoAdminController.java` | `list` 加 `cate` 参数；`update` 加 `cate`/`keyword`/`tags` 参数 |

服务层行为变化：

- `saveVideo`：入参加 cate/keyword/tags，**status 写 0**（原写 1）
- `update`：**改为表单全量覆盖** —— `title`/`cate`/`keyword`/`tags` 四个文本字段由前端表单总是发送当前值，服务端直接覆盖写入（允许清空为 ''）；`coverFile` 可选（不传则不换封面）。原「title 和 coverFile 至少传一个」校验废弃
- `listVideos`：加 `cate` 参数（精确匹配等值过滤）；records 不再含计数字段，新增 cate/keyword/tags、videoPath
- `batchUpload`（网络地址模式）：CSV 解析从 3 列扩为 **6 列：标题,分类,关键词,标签,封面URL,视频URL**；少于 6 列报格式错误；入库 status=0
- `prepareUpload`：不变（仅需要扩展名，无需新字段）
- `publish`/`offline`：不变（status 0/1 切换）

### video-recommend-service (:8083)

| 文件 | 改动 |
|---|---|
| `entity/Video.java` | `@TableName("t_video_info")`；`filePath` → `videoPath`；保留 4 个计数映射字段（JOIN 填充）；不加 cate/keyword/tags（VO 不使用） |
| `mapper/VideoMapper.java` | `selectByIdsIn` 改为 LEFT JOIN 统计表，COALESCE 计数兜底 0 |

```sql
SELECT v.*,
       COALESCE(s.like_count, 0)  AS like_count,
       COALESCE(s.share_count, 0) AS share_count,
       COALESCE(s.fav_count, 0)   AS fav_count,
       COALESCE(s.play_count, 0)  AS play_count
FROM t_video_info v
LEFT JOIN t_video_stat s ON v.id = s.id
WHERE v.status = 1 AND v.id IN (...)
```

- `VideoVO` 及响应字段**与现状完全一致**（含 4 个计数，不含 cate/keyword/tags）→ 小程序零改动
- 两步流水线其余逻辑（召回/去重/历史写入）不变

### job-service (:8085)

`CountAggregateJob.aggregate()` 两处 SQL 调整：

1. 计数回写目标 `t_video` → `t_video_stat`，改为 upsert（新视频可能无 stat 行，纯 UPDATE 会漏写）：

```sql
INSERT INTO t_video_stat (id, like_count, share_count, fav_count, play_count)
VALUES (?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
    like_count  = VALUES(like_count),
    share_count = VALUES(share_count),
    fav_count   = VALUES(fav_count),
    play_count  = VALUES(play_count)
```

> 注：MySQL 8 中 `VALUES()` 函数已标记废弃（8.0.20+ 有 warning），但功能正常，学习项目接受该告警。

2. `video:popular` 重建改为 JOIN：

```sql
SELECT v.id, COALESCE(s.play_count, 0) AS play_count
FROM t_video_info v
LEFT JOIN t_video_stat s ON v.id = s.id
WHERE v.status = 1
ORDER BY play_count DESC
LIMIT 100
```

### 不动项

- log-service、user-service：零改动（不触碰 t_video）
- 小程序：零改动（推荐响应字段不变）
- Redis key 约定：全部不变

---

## 管理后台前端改动 (video-admin-web)

| 文件 | 改动 |
|---|---|
| `types/video.ts` | 删除 4 个计数字段；`filePath` → `videoPath`；新增 `cate`/`keyword`/`tags` |
| `api/video.ts` | `listVideos` 加 `cate` 参数；`saveVideo` 加 cate/keyword/tags；`updateVideo` 改为全量表单（title/cate/keyword/tags 必发 + 可选 coverFile） |
| `pages/videos/VideoListPage.tsx` | 过滤区加「分类」输入框（精确匹配，placeholder 注明分类ID）；表格加 分类/关键词/标签 三列；状态标签 0 文案「已下架」→「未上架」 |
| `pages/videos/EditVideoModal.tsx` | 表单加 cate/keyword/tags 三个 Input，初始化为当前值；提交全量发送；删除「至少修改标题或封面」校验 |
| `pages/upload/UploadPage.tsx` | 表单加 cate/keyword/tags 三个可选 Input；成功后提示「上传成功，默认未上架，请在列表中审核后发布」 |
| `pages/upload/BatchUploadPage.tsx` | 模式 A：预览列加 3 列、save 传新字段、CSV 格式说明文案更新；模式 B：CSV 格式说明文案更新（解析在服务端） |
| `pages/upload/batchUtils.ts` | `ParsedRow` 加 cate/keyword/tags；`parseCSV` 解析 6 列 |

- cate 过滤不做下拉（无字典表，数据源不存在），使用输入框精确匹配
- 表格展示 cate 原始 id（离线映射不由前端负责）

---

## 切换顺序

1. 先执行 schema.sql 新增 DDL（`CREATE TABLE IF NOT EXISTS`，幂等，不影响旧表）
2. 再部署新代码（docker compose 整体重启；服务间无 HTTP 调用，中间态极短）
3. 旧 `t_video` 保留，由用户后续手动删除

---

## 文档同步清单

- `docs/design.md`（唯一当前设计态，实现完成后更新）：
  - 数据库设计：`t_video` 表节 → `t_video_info` + `t_video_stat` 两表 + 废弃注记
  - 管理服务 API：save 请求体、update 参数与全量语义、list 的 cate 参数与响应字段、CSV 6 列格式、status 默认 0
  - job-service 定时聚合逻辑（upsert + JOIN 重建热门）
  - 推荐服务步骤②补全 SQL（JOIN 统计表）
  - 核心数据流、服务间关系总结
- `CLAUDE.md`：
  - 服务地图共享表描述（t_video → t_video_info/t_video_stat 及读写方）
  - 业务规则：status 语义（上传默认 0 待审核）、CSV 6 列格式
  - 数据库结构图/架构大图如需提及表名处同步

---

## 边界与不做的事

- 不迁移旧数据（旧 t_video 数据废弃）
- 不建 cate 字典表、不做 cate 合法性校验（离线映射，只管存 id）
- 不做 cate 下拉选项（无字典数据源）
- VideoVO 不携带 cate/keyword/tags（留作后续分类推荐/打散策略再加）
- 不引入自动化测试（遵循项目现状）
- 不动 status 之外的历史语义：发布/下架接口、推荐 status=1 过滤保持
