# 视频特征缓存与推荐过滤方案

- 日期：2026-08-15
- 状态：已实现（2026-08-18 归档标注）
- 范围：job-service、video-recommend-service

## 1. 背景与目标

当前推荐流水线在召回 + 历史去重后直接按 ID 进 MySQL 补全，没有「分类白名单」过滤能力；候选筛选逻辑（cate/status）只能落在 MySQL 补全环节，与「召回阶段只读 Redis」的架构原则相悖。

目标：

1. job-service 新增定时任务，把已发布视频的特征（`cate`、`keyword`）定期写入 Redis 特征缓存；
2. video-recommend-service 在召回 + 历史过滤之后、MySQL 补全之前，增加特征过滤环节，实现分类白名单控制。

## 2. 现状

- 推荐流水线（`RecommendServiceImpl.getRecommend`）：
  召回（Redis `video:popular`，≤100 条）→ 历史/曝光过滤（Redis 4 份 ZSet）→ 取前 size → MySQL `selectByIdsIn`（JOIN `t_video_stat`，`WHERE status=1`）→ 写下发记录 → 拼 CDN URL 返回。
- `t_video_info`：`cate VARCHAR(32)`、`status TINYINT`（1=已发布），有 `idx_status`、`idx_cate`。
- job-service：`CountAggregateJob` 每 5 分钟聚合计数 + 重建 `video:popular`；目前**没有 Jackson 依赖**。
- 本地 dev 数据现状：cate 取值仅 `travel`（2 条，其中 1 条已发布）。

## 3. 总体方案

新增共享 Redis 约定 key：

| Key | 类型 | TTL | 说明 |
|---|---|---|---|
| `video:feature:{videoId}` | String（JSON） | 604800s（7 天） | 视频特征 `{"cate":"...","keyword":"..."}` |

- **写入方**：job-service 新增 `VideoFeatureJob`，每 **10 分钟** keyset 分页全量重写（只写 `status=1`）。
- **读取方**：recommend-service 特征过滤环节分批 MGET；key 缺失 / 解析失败 / Redis 读失败一律淘汰该候选（fail-closed）。
- **不加进程内缓存**：Redis 特征缓存即缓存层，推荐服务保持无状态。

## 4. 任务 1：job-service 特征写入任务

### 4.1 VideoFeatureJob

- `@Scheduled(fixedDelayString = "${job.feature.interval-ms}")`，默认 **600000**（10 分钟）。
- keyset 分页遍历（替代 OFFSET，避免数据变动翻页错位）：

  ```sql
  SELECT id, cate, keyword FROM t_video_info
  WHERE status = 1 AND id > ? ORDER BY id LIMIT ?
  ```

- 每批 **pipeline 批量写入**：`SET video:feature:{id} {"cate":..,"keyword":..} EX ttl`（`executePipelined` + `SessionCallback`，单条 SET 太慢）；JSON 序列化失败的单条跳过，不拖垮整批。
- **JSON 不含 status 字段**：写入侧 SQL 已保证 `status=1`，冗余字段已去除（已确认决策）。
- 新增依赖 `jackson-databind`（版本由 `spring-boot-starter-parent` 管理；Boot 自动装配 `ObjectMapper` Bean）。
- DTO：`com.minispread.job.dto.VideoFeature`（`cate`/`keyword` 两字段），后续扩展特征只改该 DTO。
- 下架视频的陈旧 key 不主动清理：TTL 自然过期 + 推荐侧 MySQL `status=1` 复核兜底（见 §5.2 第 4 步）。
- 遍历期间新上架/改分类的视频本轮可能漏写，下轮（10 分钟后）补齐，最终一致。

### 4.2 配置

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `job.feature.interval-ms` | 600000 | 刷新间隔（10 分钟） |
| `job.feature.batch-size` | 500 | keyset 分页每批条数 |
| `job.feature.ttl-seconds` | 604800 | 特征缓存 TTL（7 天） |

dev/prod yml 使用相同默认值。

## 5. 任务 2：recommend-service 特征过滤

### 5.1 配置

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `mini-spread.recommend.valid-cates` | 空列表 | 分类白名单；**空 = 拦截全部（fail-closed，已确认决策）** |
| `mini-spread.recommend.feature-batch-size` | 100 | 特征缓存 MGET 分批大小 |

- valid-cates 是必填配置。**dev 与 prod 完全一致的配置写法**（均无默认值，避免配置漂移）：两份 yml 都写 `valid-cates: ${MINI_SPREAD_RECOMMEND_VALID_CATES:}`（逗号分隔绑定 List）；未配置 = 空 = 拦截全部（fail-closed）。取值注入方式与现有必填环境变量同模式：dev 本地直跑在 shell 导出 `MINI_SPREAD_RECOMMEND_VALID_CATES=travel`（当前 dev 数据只有该分类），prod 由 docker-compose 从 `.env` 透传。
- `.env.example` 新增 `MINI_SPREAD_RECOMMEND_VALID_CATES` 示例，修改后提示用户自行同步 `.env`（项目规则：禁止改 `.env`）。

### 5.2 新流水线

```
步骤① 召回（只读 Redis，不变）
  a. 召回策略召回 → 合并去重 → 候选 video_id
  b. 并发读 4 份去重数据合并为 history → 过滤候选

步骤①.5 特征过滤（只读 Redis，新增）
  c. 剩余 id 按 feature-batch-size 分批 MGET video:feature:{id}
  d. 保留 cate ∈ valid-cates 的候选；key 缺失 / JSON 解析失败 / Redis 读失败 → 淘汰（fail-closed）
  e. 取前 2*size 个（余量说明见下）

步骤② 补全（读 MySQL，复用现有查询）
  f. selectByIdsIn（JOIN t_video_stat，WHERE status=1），按召回顺序重排
  g. 取前 size 个 → 拼 CDN URL → VideoVO
  h. 下发记录只写最终下发的 size 个 id（同步写入，现工作区已是同步实现）
```

**2*size 余量的作用**：特征缓存最迟 10 分钟陈旧，刚下架的视频仍持有旧特征 key（无 status 字段，cate 过滤拦不住），只能靠步骤 f 的 MySQL `status=1` 拦截。多取一倍候选，保证 MySQL 拦截后仍能尽量填满 size。

**hasMore 口径**（行为变化）：

```java
boolean hasMore = voList.size() == size && eligibleIds.size() > size;
```

- 按「特征过滤后的 eligible 数」而非「历史过滤后的 fresh 数」计算：被 cate 过滤掉的视频永远不会下发，按 fresh 算会误报 hasMore。
- 前置条件 `voList.size() == size` 防客户端死循环：当 MySQL 大量拦截导致本页未填满时，剩余 eligible 大概率同样被拦，返回 false 让客户端停止翻页。

**下发记录**只写最终下发的 id：被特征/MySQL 过滤掉的候选不能记入 history，否则用户会错过仍可推荐的视频；被 MySQL 丢弃的下架视频不再召回也无妨。

### 5.3 实现位置

| 文件 | 改动 |
|---|---|
| `config/RecallProperties.java` | 新增 `validCates`（`List<String>`，默认空）、`featureBatchSize`（默认 100） |
| `cache/VideoFeature.java` | 新建：特征 JSON 对应的小 DTO（`cate`/`keyword`，只读） |
| `cache/VideoCache.java` | 新增 `getVideoFeatures(List<Long>) → Map<Long, VideoFeature>`：分批 MGET、注入 `ObjectMapper` 解析、异常降级返回空 map |
| `service/impl/RecommendServiceImpl.java` | 新增 `filterByFeature`；改写 `getRecommend` 步骤②；hasMore 新口径；下发记录只写已下发 id |

## 6. 边界与降级

| 场景 | 行为 |
|---|---|
| 特征缓存延迟（新发布/改分类） | 最迟 10 分钟进入推荐；下架由 MySQL 复核兜底 |
| valid-cates 未配置/为空 | 返回空列表（fail-closed，配置为必填项） |
| 特征 key 缺失 / 解析失败 / Redis 故障 | 该候选淘汰；Redis 整体读失败时特征过滤降级为空 → 返回空列表 |
| 特征缓存陈旧率 >50% | 当次返回不足 size，hasMore 引导翻页 |
| Redis 热门 ZSet 为空 | 召回为空 → 全流程空返回（现状不变） |

## 7. 影响面与文档更新

- 不涉及数据库结构变更（`t_video_info`、`t_video_stat` 无改动）。
- 不涉及接口签名变更；`hasMore` 语义微调（更保守）。
- 文档更新（实现时一并完成）：
  - `docs/design.md`：Redis 约定 key 表新增 `video:feature:{videoId}`；推荐接口「两步流水线」改为「三步流水线」；job-service 目录/依赖/配置/定时逻辑描述同步。
  - `CLAUDE.md`：服务间协调 key 表新增一行；C 端数据流描述同步。
  - `docker-compose.yml`：video-recommend-service 环境变量透传 `MINI_SPREAD_RECOMMEND_VALID_CATES`。
  - `.env.example`：新增该变量示例（提示用户同步 `.env`）。

## 8. 已确认决策记录

1. 特征任务间隔：**10 分钟**（初版 20 分钟，用户调整为 10）。
2. 特征 JSON 字段：**`cate` + `keyword`**，不含 status（写入时已保证 status=1）。
3. 不加进程内缓存：Redis 即缓存层。
4. valid-cates 为空：**拦截全部**（fail-closed），配置必填。
5. 特征 key 缺失：直接淘汰该候选，不做 MySQL 兜底。
6. 特征写入用 pipeline 批量 SET（单条 SET 太慢）。
7. valid-cates 的 dev/prod 配置写法完全一致（`${MINI_SPREAD_RECOMMEND_VALID_CATES:}` 均无默认值，未配置 = fail-closed），取值按现有必填环境变量模式注入。
