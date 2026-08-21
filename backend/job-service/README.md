# job-service — 定时任务服务 (:8085)

纯后台定时服务：**无 HTTP 接口**（`web-application-type: none`，不启动 Tomcat、不发布端口），定时聚合行为日志 → 更新计数 → 重建热门缓存与特征缓存。

## 定时任务

### CountAggregateJob（每 5 分钟，`job.aggregate.interval-ms`）

```
1. SELECT video_id, COUNT(*) FROM t_video_action_log WHERE action='play' GROUP BY video_id
2. 汇总播放数（share 已归因 t_share_log，不参与计数）
3. INSERT INTO t_video_stat (id, play_count) ... ON DUPLICATE KEY UPDATE play_count=VALUES(...)
   （新视频无统计行，纯 UPDATE 会漏写）
4. SELECT v.id, COALESCE(s.play_count,0) FROM t_video_info v
   LEFT JOIN t_video_stat s ON v.id=s.id WHERE v.status=1 ORDER BY play_count DESC LIMIT 100
5. Redis: DEL video:popular 后批量 ZADD（top100 热门池）
```

### VideoFeatureJob（每 10 分钟，`job.feature.interval-ms`）

```
1. SELECT id, cate, keyword FROM t_video_info WHERE status=1 AND id > ? ORDER BY id LIMIT ?
   （keyset 分页替代 OFFSET，避免遍历期间数据变动翻页错位；每批 job.feature.batch-size）
2. 每批 pipeline: SET video:feature:{id} {"cate":..,"keyword":..} EX 604800（TTL 7 天）
   （只写 status=1，JSON 不含 status；下架视频陈旧 key 靠 TTL 过期 + 推荐侧 MySQL status 复核兜底）
```

## 写出的 Redis Key（消费方）

| Key | 消费方 | 说明 |
|---|---|---|
| `video:popular` | video-recommend-service | 热门 top100 ZSet，score=播放数 |
| `video:feature:{videoId}` | video-recommend-service | 视频特征 String(JSON)，TTL 7 天 |

## 数据

- 读：`t_video_action_log`、`t_video_info`（`t_video_info` 由 video-admin-service 管理，本服务只读）
- 写：`t_video_stat`（本服务独占管理）：id（=video_id，非自增）/ play_count / updated_at

## 结构

```
JobServiceApplication   # @EnableScheduling，无 @RestController
config/JacksonConfig    # ObjectMapper Bean（无 web 依赖，需手动声明）
config/RedisConfig      # 来自 minispread-common
dto/VideoFeature        # 特征缓存 JSON 结构
schedule/CountAggregateJob / VideoFeatureJob
```

## 环境变量（.env，模板见 .env.example）

`MYSQL_*`（共享 MySQL）、`REDIS_*`（共享 Redis）。无鉴权/业务密钥。

## 运行

```bash
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run   # 本地直跑（无端口）
```
