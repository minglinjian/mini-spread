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

## 部署

### 本地开发（mvn 直跑）

前置：本地 MySQL 8 / Redis 7（dev profile 默认 localhost root/root 无密码）、已导入 [backend/data/schema.sql](../data/schema.sql)、已构建 minispread-common 进本地 Maven 仓库（见 [backend/minispread-common/README.md](../minispread-common/README.md)）。

```bash
cd backend/job-service
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run   # 无端口
```

### Docker 部署（prod）

单机部署（与其他单元同机）与多机部署（独占一台 CVM）**共用本节步骤**，差异只在第 4 步 `.env` 的 IP 填法。整体部署顺序与前置环境见 [docs/design.md](../../docs/design.md) 第 2 章。

```bash
# 1. 装 Docker + 安全组（仅 22 运维 IP；本服务无 HTTP 端口，不需放行任何业务端口）
# 2. clone 仓库
git clone <仓库地址> /opt/mini-spread
# 3. 准备公共 jar（二选一，见 backend/minispread-common/README.md）
#    a. 本机构建: cd /opt/mini-spread && bash scripts/sync-common.sh
#    b. 开发机 scp（开发机先跑过 sync-common.sh 才有 lib/）:
#       scp backend/job-service/lib/minispread-common-* \
#           <本机>:/opt/mini-spread/backend/job-service/lib/
# 4. 填 .env（见下方说明）
cd /opt/mini-spread/backend/job-service
cp .env.example .env && vi .env
# 5. 启动
docker compose -p mini-spread-job up -d --build
```

第 4 步 `.env` 关键项（本服务无鉴权/业务密钥）：

| 变量 | 单机部署 | 多机部署 |
|---|---|---|
| `MYSQL_HOST` / `REDIS_HOST` | 均填**本机内网 IP**（容器内 127.0.0.1 指向容器自己，够不到宿主机） | 分别填 MySQL 机 / Redis 机内网 IP |

本单元不发布任何端口，Nginx 也不反代它；验证方式是看容器日志里的定时任务执行记录。

### 更新重启

```bash
cd /opt/mini-spread && git pull                      # 拉代码
bash scripts/sync-common.sh                          # 重跑（幂等；lib/ 不进 git，不会随 pull 更新）
cd backend/job-service
docker compose -p mini-spread-job up -d --build      # 重建镜像并重启
docker compose -p mini-spread-job restart            # 仅重启（不动镜像）
```

### 日志/状态

```bash
docker compose -p mini-spread-job ps                 # 容器状态
docker compose -p mini-spread-job logs -f            # 跟随日志（含定时任务执行记录）
docker logs mini-spread-job --tail 100               # 最近 100 行
```
