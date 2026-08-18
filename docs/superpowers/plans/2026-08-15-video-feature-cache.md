# 视频特征缓存与推荐过滤 实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** job-service 每 10 分钟把已发布视频特征（cate/keyword）写入 Redis，recommend-service 在召回后增加分类白名单过滤环节。

**Architecture:** 新增共享 Redis 约定 key `video:feature:{videoId}`（String JSON，TTL 7 天）。job-service 用 keyset 分页遍历 `t_video_info`（只写 status=1）全量重写；recommend-service 在召回 + 历史过滤后按 batch 分批 MGET 特征做 cate 白名单过滤（fail-closed），取 2*size 个候选进 MySQL 补全（status=1 复核），最终取前 size 个返回。不加进程内缓存。

**Tech Stack:** Java 8 + Spring Boot 2.7.18、Spring Scheduling、JdbcTemplate、StringRedisTemplate、MyBatis-Plus、Jackson（job-service 新增依赖）、Lombok。

**Spec:** `docs/superpowers/specs/2026-08-15-video-feature-cache-design.md`

## Global Constraints

- Java 8 + Spring Boot 2.7.18：只用 `javax.*`，禁用 var/records/text blocks。
- Redis 配置前缀必须 `spring.redis.*`（本计划不涉及 Redis 连接配置改动）。
- 全库注释、文档、commit message 均为中文；commit 遵循 conventional commits。
- **不自行 commit**：每任务完成后停下汇报改动内容，等用户明确指示后再提交（含本计划中的提交步骤，执行时同样先确认）。
- 本仓库无自动化测试惯例：本计划不含测试任务，验证靠本地启动 + 接口/Redis 手工验证。
- 只允许读写 `.env.example`，禁止读写 `.env`；Task 5 改完 `.env.example` 后提示用户自行同步。
- 统一响应 envelope `{code, data}`（本计划不改接口 envelope）。
- 本地环境：MySQL/Redis 为 Homebrew 服务（`mysql -h127.0.0.1 -uroot -proot` / `redis-cli`），无 Docker；后端 mvn 直跑用 `SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run`。
- 工作区有未提交改动（`VideoCache.java`、`RecommendServiceImpl.java`、小程序 `index.js`），在其基础上叠加，不要 revert。

---

### Task 1: job-service 视频特征写入任务

**Files:**
- Modify: `backend/job-service/pom.xml`（新增 jackson-databind）
- Create: `backend/job-service/src/main/java/com/minispread/job/dto/VideoFeature.java`
- Create: `backend/job-service/src/main/java/com/minispread/job/schedule/VideoFeatureJob.java`
- Create: `backend/job-service/src/main/java/com/minispread/job/config/JacksonConfig.java`
- Modify: `backend/job-service/src/main/resources/application-dev.yml`
- Modify: `backend/job-service/src/main/resources/application-prod.yml`

**Interfaces:**
- Consumes: 现有 `JdbcTemplate`、`StringRedisTemplate` Bean；`@EnableScheduling` 已在 `JobServiceApplication` 上。
- Produces: Redis key `video:feature:{videoId}` = `{"cate":"...","keyword":"..."}`，TTL 7 天 — Task 4 的推荐流水线依赖这些 key 做过滤。

- [x] **Step 1: pom.xml 新增 jackson-databind 依赖**

在 `commons-pool2` 依赖之后插入：

```xml
        <!-- Jackson (JSON 序列化视频特征) — 版本由 spring-boot-starter-parent 管理 -->
        <dependency>
            <groupId>com.fasterxml.jackson.core</groupId>
            <artifactId>jackson-databind</artifactId>
        </dependency>
```

- [x] **Step 2: 新建特征 DTO**

创建 `backend/job-service/src/main/java/com/minispread/job/dto/VideoFeature.java`：

```java
package com.minispread.job.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 视频特征缓存值 — 写入 Redis video:feature:{video_id} 的 JSON 结构
 *
 * 目前只有 cate/keyword 两个字段，后续扩展特征只需在此追加字段。
 * 注意: 不含 status —— 写入侧 SQL 已保证 status=1，冗余字段已去除。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VideoFeature {

    /** 分类 ID（离线映射，与 t_video_info.cate 一致） */
    private String cate;

    /** 关键词（逗号分隔，与 t_video_info.keyword 一致） */
    private String keyword;
}
```

- [x] **Step 3: 新建特征写入定时任务**

创建 `backend/job-service/src/main/java/com/minispread/job/schedule/VideoFeatureJob.java`：

```java
package com.minispread.job.schedule;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minispread.job.dto.VideoFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 视频特征缓存定时任务
 *
 * 每 10 分钟执行一次:
 * keyset 分页遍历 t_video_info（仅 status=1 已发布视频），
 * 将特征写入 Redis: SET video:feature:{video_id} {"cate":..,"keyword":..} EX 7天
 * 供 video-recommend-service 在召回后做分类白名单过滤（避免过滤阶段读 MySQL）
 *
 * 说明:
 * - keyset 分页（id > lastId）替代 OFFSET: 避免遍历期间数据变动导致翻页错位
 * - 只写 status=1 的视频，故 JSON 不含 status 字段
 * - 每批用 pipeline 批量 SET（单条 SET 太慢）；序列化失败的单条跳过，不拖垮整批
 * - 下架视频的陈旧 key 不主动清理: TTL 自然过期 + 推荐侧 MySQL status 复核兜底
 * - 遍历期间新上架的视频本轮可能漏写，下轮（10 分钟后）补齐，最终一致
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VideoFeatureJob {

    /** 视频特征缓存 key 前缀（与 video-recommend-service 约定的 Redis key） */
    private static final String FEATURE_KEY_PREFIX = "video:feature:";

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Value("${job.feature.batch-size}")
    private int batchSize;

    @Value("${job.feature.ttl-seconds}")
    private long ttlSeconds;

    /**
     * 每 10 分钟全量重写视频特征缓存
     */
    @Scheduled(fixedDelayString = "${job.feature.interval-ms}")
    public void refreshFeatures() {
        log.info("===== 视频特征刷新开始 =====");
        int total = 0;
        long lastId = 0L;

        try {
            while (true) {
                List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                        "SELECT id, cate, keyword FROM t_video_info " +
                                "WHERE status = 1 AND id > ? ORDER BY id LIMIT ?",
                        lastId, batchSize);
                if (rows.isEmpty()) {
                    break;
                }

                // 本批特征序列化为 JSON（失败的单条跳过，不拖垮整批）
                Map<Long, String> featureJsons = new HashMap<>();
                for (Map<String, Object> row : rows) {
                    long videoId = ((Number) row.get("id")).longValue();
                    try {
                        featureJsons.put(videoId, objectMapper.writeValueAsString(
                                new VideoFeature((String) row.get("cate"), (String) row.get("keyword"))));
                    } catch (Exception e) {
                        log.warn("视频特征序列化失败, videoId={}", videoId, e);
                    }
                }

                // pipeline 批量写入: SET video:feature:{id} json EX ttl
                redisTemplate.executePipelined((SessionCallback<Object>) operations -> {
                    for (Map.Entry<Long, String> entry : featureJsons.entrySet()) {
                        operations.opsForValue().set(
                                FEATURE_KEY_PREFIX + entry.getKey(), entry.getValue(),
                                ttlSeconds, TimeUnit.SECONDS);
                    }
                    return null;
                });

                total += rows.size();
                lastId = ((Number) rows.get(rows.size() - 1).get("id")).longValue();
                log.info("视频特征写入批次完成: {} 条, 游标 id={}", rows.size(), lastId);
            }

            log.info("视频特征刷新完成, 共写入 {} 条", total);
        } catch (Exception e) {
            log.error("视频特征刷新失败", e);
        }

        log.info("===== 视频特征刷新结束 =====");
    }
}
```

- [x] **Step 3b: 新建 JacksonConfig（ObjectMapper Bean）**

创建 `backend/job-service/src/main/java/com/minispread/job/config/JacksonConfig.java`：

```java
package com.minispread.job.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Jackson 配置 — 提供 ObjectMapper Bean 用于视频特征 JSON 序列化
 *
 * 说明: job-service 无 spring-boot-starter-web，Boot 的 Jackson 自动装配
 * 依赖 spring-web 中的 Jackson2ObjectMapperBuilder，此处不会生效，
 * 故手动声明（特征 DTO 仅 String 字段，默认配置即可）
 */
@Configuration
public class JacksonConfig {

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }
}
```

- [x] **Step 4: dev/prod 两个 yml 新增 job.feature 配置**

`application-dev.yml` 与 `application-prod.yml` 中，`job:` 段同样改为：

```yaml
job:
  aggregate:
    interval-ms: 300000
  feature:
    interval-ms: 600000      # 视频特征缓存刷新间隔（毫秒，10 分钟）
    batch-size: 500          # keyset 分页每批条数
    ttl-seconds: 604800      # 特征缓存 TTL（秒，7 天）
```

- [x] **Step 5: 编译并本地启动验证**

编译检查：

```bash
cd backend/job-service && mvn -s settings.xml compile
```

预期：BUILD SUCCESS。

启动（用环境变量把刷新间隔临时压到 30 秒，方便快速验证；默认仍是 10 分钟）：

```bash
JOB_FEATURE_INTERVAL_MS=30000 SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```

等约 35 秒，预期日志出现 `视频特征刷新完成, 共写入 N 条`。

另开终端查库与 Redis：

```bash
mysql -h127.0.0.1 -uroot -proot mini_spread -e "SELECT id, cate, status FROM t_video_info WHERE status=1;"
redis-cli GET video:feature:<上一步查到的 id>
redis-cli TTL video:feature:<上一步查到的 id>
```

预期：GET 返回 JSON（形如 `{"cate":"travel","keyword":"..."}`），TTL 在 1~604800 之间。验证完 Ctrl+C 停服务（特征 key 保留 7 天，供 Task 4 使用）。

- [x] **Step 6: 停下汇报，等用户确认后提交**

汇报改动文件清单与验证输出；commit 命令（用户确认后执行）：

```bash
git add backend/job-service/pom.xml \
  backend/job-service/src/main/java/com/minispread/job/dto/VideoFeature.java \
  backend/job-service/src/main/java/com/minispread/job/schedule/VideoFeatureJob.java \
  backend/job-service/src/main/java/com/minispread/job/config/JacksonConfig.java \
  backend/job-service/src/main/resources/application-dev.yml \
  backend/job-service/src/main/resources/application-prod.yml
git commit -m "feat: job-service 新增视频特征缓存定时任务（每 10 分钟写 video:feature:{id}）"
```

---

### Task 2: recommend-service 配置扩展

**Files:**
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/config/RecallProperties.java`
- Modify: `backend/video-recommend-service/src/main/resources/application-dev.yml`
- Modify: `backend/video-recommend-service/src/main/resources/application-prod.yml`

**Interfaces:**
- Consumes: 现有 `RecallProperties`（prefix `mini-spread.recommend`）。
- Produces: `RecallProperties.getValidCates() → List<String>`（Task 4 的 `filterByFeature` 使用）、`RecallProperties.getFeatureBatchSize() → int`（Task 3 的 `getVideoFeatures` 使用）。

- [x] **Step 1: RecallProperties 新增两个字段**

在 `historyTtlSeconds` 字段之后插入，并同步更新类 javadoc：

```java
    /**
     * 推荐分类白名单 — 空 = 拦截全部（fail-closed），生产必须配置
     * （与 t_video_info.cate 比对，cate 为离线映射的分类 ID）
     */
    private List<String> validCates = new ArrayList<>();

    /** 特征缓存 MGET 分批大小（防止单次 MGET key 过多） */
    private int featureBatchSize = 100;
```

类 javadoc 的配置说明段追加两行：

```java
 * mini-spread.recommend.valid-cates           分类白名单（数组）；空 = 拦截全部（fail-closed）
 * mini-spread.recommend.feature-batch-size    特征缓存 MGET 分批大小，默认 100
```

- [x] **Step 2: dev yml 新增配置**

`application-dev.yml` 的 `mini-spread.recommend:` 段，在 `history-ttl-seconds` 之后插入（与 prod 完全一致，均无默认值）：

```yaml
    valid-cates: ${MINI_SPREAD_RECOMMEND_VALID_CATES:}  # 推荐分类白名单(逗号分隔): 空 = 拦截全部（fail-closed），本地直跑需在 shell 导出
    feature-batch-size: 100   # 特征缓存 MGET 分批大小
```

- [x] **Step 3: prod yml 新增配置**

`application-prod.yml` 的 `mini-spread.recommend:` 段，在 `history-ttl-seconds` 之后插入：

```yaml
    valid-cates: ${MINI_SPREAD_RECOMMEND_VALID_CATES:}  # 与 dev 同机制: 环境变量注入；未配置 = 空 = 拦截全部（fail-closed）
    feature-batch-size: 100   # 特征缓存 MGET 分批大小
```

- [x] **Step 4: 编译 + 启动验证**

```bash
cd backend/video-recommend-service && mvn -s settings.xml compile
MINI_SPREAD_RECOMMEND_VALID_CATES=travel SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```

预期：BUILD SUCCESS；服务正常启动无配置绑定报错。验证完 Ctrl+C 停服务。

说明：`MINI_SPREAD_RECOMMEND_VALID_CATES` 是 dev 直跑必填环境变量（与 WECHAT_SECRET 同模式），不导出则绑定为空 → 推荐接口返回空列表（fail-closed，属预期行为）。

- [x] **Step 5: 停下汇报，等用户确认后提交**

```bash
git add backend/video-recommend-service/src/main/java/com/minispread/recommend/config/RecallProperties.java \
  backend/video-recommend-service/src/main/resources/application-dev.yml \
  backend/video-recommend-service/src/main/resources/application-prod.yml
git commit -m "feat: recommend-service 配置新增 valid-cates 分类白名单与 feature-batch-size"
```

---

### Task 3: recommend-service 特征缓存读取（VideoCache）

**Files:**
- Create: `backend/video-recommend-service/src/main/java/com/minispread/recommend/cache/VideoFeature.java`
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/cache/VideoCache.java`

**Interfaces:**
- Consumes: Task 2 的 `props.getFeatureBatchSize()`；Spring 自动装配的 `ObjectMapper` Bean（web starter 自带 Jackson）。
- Produces: `VideoCache.getVideoFeatures(List<Long> ids) → Map<Long, VideoFeature>` — Task 4 的 `filterByFeature` 使用；Map 只含成功读取且解析成功的 id。

- [x] **Step 1: 新建特征 DTO**

创建 `backend/video-recommend-service/src/main/java/com/minispread/recommend/cache/VideoFeature.java`：

```java
package com.minispread.recommend.cache;

import lombok.Data;

/**
 * 视频特征缓存值 — 读取 Redis video:feature:{video_id} 的 JSON 结构
 * 由 job-service 每 10 分钟写入，本服务只读（只做过滤，不回显给前端）
 */
@Data
public class VideoFeature {

    /** 分类 ID（与 t_video_info.cate 一致） */
    private String cate;

    /** 关键词（逗号分隔，与 t_video_info.keyword 一致） */
    private String keyword;
}
```

- [x] **Step 2: VideoCache 注入 ObjectMapper 并新增常量**

`VideoCache.java` 顶部修改：

1. 新增 import：

```java
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.Map;
```

（现有 `java.util.*` 的逐项 import 保持不动，追加这两行即可。）

2. 在 `VISITOR_EXPOSURE_PREFIX` 常量后新增：

```java
    /** 视频特征缓存 key 前缀（job-service 写入，约定 key） */
    private static final String VIDEO_FEATURE_PREFIX = "video:feature:";
```

3. 在 `props` 字段后新增：

```java
    private final ObjectMapper objectMapper;
```

4. 类 javadoc 追加说明：

```java
 * 视频特征（job-service 写入，本服务只读）:
 *   video:feature:{videoId} — String(JSON: cate/keyword)，TTL 7 天
 *   推荐时按 mini-spread.recommend.feature-batch-size 分批 MGET，做分类白名单过滤
```

- [x] **Step 3: VideoCache 新增 getVideoFeatures 方法**

在「写入」段落之前（`// ==================== 写入 ====================` 上方）插入：

```java
    /**
     * 批量读取视频特征（job-service 写入的 video:feature:{id}）
     *
     * 按 feature-batch-size 分批 MGET；
     * key 缺失 / JSON 解析失败 / Redis 读失败 → 该 id 不进入返回 Map（调用方视为淘汰）
     *
     * @param ids 候选视频 ID
     * @return videoId → 特征（只包含成功读取且解析成功的）
     */
    public Map<Long, VideoFeature> getVideoFeatures(List<Long> ids) {
        Map<Long, VideoFeature> features = new HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return features;
        }

        int batch = Math.max(props.getFeatureBatchSize(), 1);
        try {
            for (int from = 0; from < ids.size(); from += batch) {
                int to = Math.min(from + batch, ids.size());
                List<Long> batchIds = ids.subList(from, to);
                List<String> keys = batchIds.stream()
                        .map(id -> VIDEO_FEATURE_PREFIX + id)
                        .collect(Collectors.toList());

                List<String> values = redisTemplate.opsForValue().multiGet(keys);
                if (values == null) {
                    continue;
                }
                for (int i = 0; i < batchIds.size(); i++) {
                    String json = values.get(i);
                    if (json == null) {
                        continue; // key 不存在 → 淘汰
                    }
                    try {
                        features.put(batchIds.get(i), objectMapper.readValue(json, VideoFeature.class));
                    } catch (Exception e) {
                        log.warn("视频特征 JSON 解析失败, videoId={}, json={}", batchIds.get(i), json);
                    }
                }
            }
        } catch (Exception e) {
            // 降级: 读失败按全部淘汰处理（与 valid-cates fail-closed 语义一致）
            log.warn("Redis 批量读取视频特征失败, 降级为空", e);
            return Collections.emptyMap();
        }
        return features;
    }
```

- [x] **Step 4: 编译验证**

```bash
cd backend/video-recommend-service && mvn -s settings.xml compile
```

预期：BUILD SUCCESS。（功能验证在 Task 4 的流水线接口验证中一并覆盖。）

- [x] **Step 5: 停下汇报，等用户确认后提交**

```bash
git add backend/video-recommend-service/src/main/java/com/minispread/recommend/cache/VideoFeature.java \
  backend/video-recommend-service/src/main/java/com/minispread/recommend/cache/VideoCache.java
git commit -m "feat: VideoCache 新增视频特征分批 MGET 读取（video:feature:{id}）"
```

---

### Task 4: recommend-service 流水线接入特征过滤

**Files:**
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/service/impl/RecommendServiceImpl.java`

**Interfaces:**
- Consumes: Task 2 的 `RecallProperties`（`validCates`）、Task 3 的 `VideoCache.getVideoFeatures`、现有 `videoMapper.selectByIdsIn`（含 status=1 + JOIN 计数）。
- Produces: `GET /api/video/recommend` 行为变化 — 返回列表仅含 cate ∈ valid-cates 的视频；`hasMore` 新口径（本页填满 size 且 eligible > size）。

- [x] **Step 1: 改写 RecommendServiceImpl（完整替换文件内容）**

将 `RecommendServiceImpl.java` 整体替换为以下内容（保留未提交工作区中的「下发记录同步写入」改动）：

```java
package com.minispread.recommend.service.impl;

import com.minispread.recommend.cache.VideoCache;
import com.minispread.recommend.cache.VideoFeature;
import com.minispread.recommend.config.RecallProperties;
import com.minispread.recommend.dto.VideoVO;
import com.minispread.recommend.entity.Video;
import com.minispread.recommend.mapper.VideoMapper;
import com.minispread.recommend.recall.RecallManager;
import com.minispread.recommend.service.RecommendService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * 视频推荐服务实现
 *
 * 三步流水线:
 * 步骤①   召回（只读 Redis）: 召回策略 → 合并去重 → 并发读取 4 份去重数据
 *          （user/visitor × exposure/history）过滤
 * 步骤①.5 特征过滤（只读 Redis）: 分批 MGET video:feature:{id}，
 *          cate ∈ valid-cates 白名单过滤（fail-closed），取前 2*size 个
 * 步骤②   补全（读 MySQL）: 按 ID 查 t_video_info（JOIN t_video_stat 取计数，
 *          status=1 复核）→ 按召回顺序重排 → 取前 size → 拼 CDN URL
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecommendServiceImpl implements RecommendService {

    private final VideoMapper videoMapper;
    private final VideoCache videoCache;
    private final RecallManager recallManager;
    private final RecallProperties props;

    @Value("${mini-spread.cdn-domain}")
    private String cdnDomain;

    /**
     * 获取个性化推荐
     */
    @Override
    public Map<String, Object> getRecommend(Long userId, int page, int size, String visitorId) {
        // ============ 步骤① 召回：只读 Redis ============
        // 1. 召回策略获取候选 ID（去重保序）
        List<Long> candidateIds = recallManager.recall();

        // 2. 并发读取 4 份去重数据（user/visitor × exposure/history），合并去重后过滤
        Set<Long> seenIds = buildHistory(userId, visitorId);
        List<Long> freshIds = candidateIds.stream()
                .filter(id -> !seenIds.contains(id))
                .collect(Collectors.toList());

        // ============ 步骤①.5 特征过滤：只读 Redis ============
        // 3. cate 白名单过滤（valid-cates 为空 = fail-closed 拦截全部）
        List<Long> eligibleIds = filterByFeature(freshIds);

        // 4. 取前 2*size 个（余量: 特征缓存最迟 10 分钟陈旧，刚下架的视频
        //    会被步骤②的 MySQL status=1 拦截，多取一倍保证尽量填满 size）
        int fetchCount = Math.min(2 * size, eligibleIds.size());
        List<Long> fetchIds = new ArrayList<>(eligibleIds.subList(0, fetchCount));

        // ============ 步骤② 补全：读 MySQL ============
        // 5. 按 ID 查询视频信息，按召回顺序重排（SQL IN 不保序）
        Map<Long, Video> videoMap = fetchIds.isEmpty()
                ? Collections.emptyMap()
                : videoMapper.selectByIdsIn(fetchIds).stream()
                        .collect(Collectors.toMap(Video::getId, v -> v));
        List<VideoVO> voList = fetchIds.stream()
                .map(videoMap::get)
                .filter(Objects::nonNull)   // MySQL 中不存在/已下架的丢弃（status 复核）
                .limit(size)                // 从剩余的视频中选取 size 个
                .map(v -> VideoVO.from(v, cdnDomain))
                .collect(Collectors.toList());

        // 6. 下发记录只写最终下发的 id（被特征/MySQL 过滤掉的不能记入，
        //    否则用户会错过仍可推荐的候选）
        List<Long> servedIds = voList.stream()
                .map(VideoVO::getId)
                .collect(Collectors.toList());
        if (!servedIds.isEmpty()) {
            addHistory(userId, visitorId, servedIds);
        }

        // 7. hasMore: 本页填满 size 且特征过滤后仍有剩余才算有更多。
        //    前置条件防死循环: 当 MySQL 大量拦截导致本页未填满时，
        //    剩余 eligible 大概率同样被拦，返回 false 让客户端停止翻页
        boolean hasMore = voList.size() == size && eligibleIds.size() > size;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("list", voList);
        result.put("page", page);
        result.put("size", size);
        result.put("hasMore", hasMore);

        log.info("推荐视频: userId={}, visitorId={}, page={}, 候选 {} 条, 去重 {} 条, 特征过滤后 {} 条, 返回 {} 条",
                userId, visitorId, page, candidateIds.size(), seenIds.size(), eligibleIds.size(), voList.size());
        return result;
    }

    /**
     * 特征过滤（只读 Redis）: 分批 MGET video:feature:{id}，
     * 保留 cate ∈ valid-cates 的候选；key 缺失/解析失败/Redis 故障一律淘汰。
     * valid-cates 为空 = fail-closed 拦截全部（配置必填）。
     */
    private List<Long> filterByFeature(List<Long> freshIds) {
        if (freshIds.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> validCates = props.getValidCates() == null
                ? Collections.emptySet()
                : new HashSet<>(props.getValidCates());

        Map<Long, VideoFeature> features = videoCache.getVideoFeatures(freshIds);
        return freshIds.stream()
                .filter(id -> {
                    VideoFeature feature = features.get(id);
                    return feature != null && validCates.contains(feature.getCate());
                })
                .collect(Collectors.toList());
    }

    /**
     * 并发读取 4 份去重数据:
     * user/visitor × exposure ZSet/history ZSet → 合并去重
     * 每份读取内部降级为空集，任一失败不影响整体
     */
    private Set<Long> buildHistory(Long userId, String visitorId) {
        List<CompletableFuture<Set<Long>>> futures = new ArrayList<>();

        if (userId != null && userId > 0) {
            futures.add(CompletableFuture.supplyAsync(() -> videoCache.getExposedVideoIds(userId)));
            futures.add(CompletableFuture.supplyAsync(() -> videoCache.getSeenVideoIds(userId)));
        }
        if (visitorId != null && !visitorId.isEmpty()) {
            futures.add(CompletableFuture.supplyAsync(() -> videoCache.getExposedVideoIdsByVisitor(visitorId)));
            futures.add(CompletableFuture.supplyAsync(() -> videoCache.getSeenVideoIdsByVisitor(visitorId)));
        }
        if (futures.isEmpty()) {
            return Collections.emptySet();
        }

        Set<Long> history = new HashSet<>();
        for (CompletableFuture<Set<Long>> future : futures) {
            try {
                history.addAll(future.join());
            } catch (Exception e) {
                log.warn("读取去重数据失败", e);
            }
        }
        return history;
    }

    /**
     * 写入下发记录到 Redis
     * 保持同步执行是有意为之：响应返回前下发记录必须已落 Redis，
     * 否则并发请求可能读到未记录的下发数据而重复下发。
     * 注意：不能加 @Async —— Spring 代理不拦截 this 自调用，加了也不生效。
     */
    void addHistory(Long userId, String visitorId, List<Long> videoIds) {
        videoCache.addSeenVideoIds(userId, visitorId, videoIds);
    }
}
```

- [x] **Step 2: 编译 + 启动 + 正向接口验证**

前置条件：Task 1 验证已执行（Redis 有 `video:feature:{id}` key）。

```bash
cd backend/video-recommend-service && mvn -s settings.xml compile
MINI_SPREAD_RECOMMEND_VALID_CATES=travel SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```

另开终端（每次验证用新的 visitorId，避免下发记录去重干扰）：

```bash
curl "http://localhost:8083/api/video/recommend?page=1&size=4&visitorId=verify-feature-$(date +%s)"
```

预期：`code=200`，`list` 非空且只含 cate=travel 的视频（当前 dev 库仅 1 条已发布）；日志出现 `特征过滤后 N 条`。

注意：若 `video:popular` 为空导致召回为空，先确认本地 Redis 有该 ZSet（`redis-cli ZCARD video:popular`）；没有则等 job-service 聚合一次，或手工补一条再验证：`redis-cli ZADD video:popular 100 <已发布视频id>`。

- [x] **Step 3: fail-closed 反向验证**

停服务，用环境变量覆盖 valid-cates 重启：

```bash
MINI_SPREAD_RECOMMEND_VALID_CATES=not-exist SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```

```bash
curl "http://localhost:8083/api/video/recommend?page=1&size=4&visitorId=verify-failclosed-$(date +%s)"
```

预期：`code=200`，`list=[]`，`hasMore=false`（分类白名单拦截生效）。验证完 Ctrl+C 停服务。

说明：hasMore 正向多页场景需要 eligible > size 的候选池，当前 dev 库数据不足，以代码走查 + 上述两路径验证为准。

- [x] **Step 4: 停下汇报，等用户确认后提交**

```bash
git add backend/video-recommend-service/src/main/java/com/minispread/recommend/service/impl/RecommendServiceImpl.java
git commit -m "feat: 推荐流水线新增特征过滤环节（cate 白名单 + 2*size 余量 + hasMore 新口径）"
```

---

### Task 5: 文档与编排更新

**Files:**
- Modify: `docs/design.md`（约定 key 表、流水线、job-service 章节、服务职责）
- Modify: `CLAUDE.md`（key 表、C 端数据流）
- Modify: `docker-compose.yml`（video-recommend-service 环境变量透传）
- Modify: `.env.example`（新增推荐配置段；改完提示用户同步 .env）

- [x] **Step 1: design.md — 架构大图 job-service 内部块**

将：

```
job-service 内部:
  @Scheduled 定时任务 ──► 聚合 t_video_action_log
                       ──► 更新 t_video_stat 计数
                       ──► 写入 Redis video:popular
```

改为：

```
job-service 内部:
  @Scheduled 定时任务 ──► 聚合 t_video_action_log
                       ──► 更新 t_video_stat 计数
                       ──► 写入 Redis video:popular
                       ──► 写入 Redis video:feature:{id}（每 10 分钟，只写 status=1）
```

- [x] **Step 2: design.md — 各服务职责表两行**

| 原 | 新 |
|---|---|
| **视频推荐服务** \| 8083 \| 个性化推荐（召回只读 Redis + ID 补全读 MySQL）、曝光/下发 ZSet 双通道去重过滤 | **视频推荐服务** \| 8083 \| 个性化推荐（召回只读 Redis + 特征过滤读 Redis + ID 补全读 MySQL）、曝光/下发 ZSet 双通道去重过滤 |
| **定时任务服务** \| 8085 \| 定时聚合 t_video_action_log → upsert t_video_stat 计数 → 写 Redis 热门 ZSet | **定时任务服务** \| 8085 \| 定时聚合 t_video_action_log → upsert t_video_stat 计数 → 写 Redis 热门 ZSet；定时写视频特征缓存 video:feature:{id} |

- [x] **Step 3: design.md — 数据库设计新增「视频特征缓存」小节**

在「推荐去重数据」小节的「**推荐过滤**」段落之后、「### 用户登录日志表」之前插入：

```markdown
### 视频特征缓存（Redis String）— job-service 写入，推荐服务只读

| Key | 类型 | TTL | 说明 |
|------|------|------|------|
| `video:feature:{videoId}` | String (JSON) | 604800s (7d) | 视频特征 `{"cate":"..","keyword":".."}`（只写 status=1，JSON 不含 status） |

- job-service `VideoFeatureJob` 每 10 分钟 keyset 分页全量重写（间隔 `job.feature.interval-ms`、每批 `job.feature.batch-size`、TTL `job.feature.ttl-seconds` 均可配）
- 下架视频的陈旧 key 不主动清理：TTL 自然过期 + 推荐侧 MySQL status 复核兜底
- 推荐服务按 `mini-spread.recommend.feature-batch-size` 分批 MGET 做分类白名单过滤；key 缺失/解析失败/读失败一律淘汰（fail-closed）

```

- [x] **Step 4: design.md — 推荐接口「两步流水线」改「三步流水线」**

将「#### 9. 获取推荐视频列表」中的「**两步流水线：**」代码块整体替换为：

```markdown
**三步流水线：**

```
步骤① 召回（只读 Redis，禁止读 MySQL）
  a. 召回策略依次召回 → 合并去重            → 候选 video_id
  b. 并发读取 4 份去重数据（CompletableFuture）:
       user:exposure / visitor:exposure（ZSet）
       user:history / visitor:history（ZSet）
     → 合并去重为 history 集合
  c. 用 history 过滤候选（曝光过/下发过的不再出）

步骤①.5 特征过滤（只读 Redis）
  d. 剩余 video_id 按 feature-batch-size 分批 MGET video:feature:{id}
  e. 保留 cate ∈ valid-cates 的候选；key 缺失/JSON 解析失败/读失败 → 淘汰
     valid-cates 为空 = 拦截全部（fail-closed，配置必填）
  f. 取前 2*size 个（余量: 特征缓存最迟 10 分钟陈旧，下架视频靠步骤② MySQL status=1 拦截）

步骤② 补全（读 MySQL）
  g. SELECT v.*, COALESCE(s.like_count,0) AS like_count, COALESCE(s.share_count,0) AS share_count,
       COALESCE(s.fav_count,0) AS fav_count, COALESCE(s.play_count,0) AS play_count
     FROM t_video_info v LEFT JOIN t_video_stat s ON v.id = s.id
     WHERE v.status=1 AND v.id IN (2*size 个候选)
  h. Java 侧按召回顺序重排（SQL IN 不保序），取前 size 个
  i. 拼 CDN URL → VideoVO 返回
  j. 同步 ZADD user:history:{userId}（无 userId 用 visitor:history:{visitorId}，只写一个 key）
     —— 只写最终下发的 id；容量裁剪 200 + EXPIRE（TTL 1800s，均可配置）

hasMore = 本页填满 size 且特征过滤后剩余数 > size
  （按 eligible 数而非 history 过滤后数计算；未填满时返回 false 防客户端死循环翻页）
```
```

- [x] **Step 5: design.md — 推荐接口配置 yaml 块**

将「**配置（application.yml）：**」代码块替换为：

```yaml
mini-spread:
  recommend:
    history-max-size: 200      # 下发记录 ZSet 最大容量（可配置）
    history-ttl-seconds: 1800  # 下发记录 ZSet TTL 秒（30 分钟，可配置）
    valid-cates: ${MINI_SPREAD_RECOMMEND_VALID_CATES:}  # 分类白名单: dev/prod 写法一致（均无默认值）；空 = 拦截全部（fail-closed），取值由环境变量注入
    feature-batch-size: 100    # 特征缓存 MGET 分批大小（可配置）
    recall:
      strategies:
        - name: popular        # 策略名 = RecallStrategy.name()
          size: 100            # 该策略召回数量
```

- [x] **Step 6: design.md — job-service 章节（五、定时任务服务）**

1. 目录结构代码块：`schedule/` 下追加两行：

```
    └── schedule/
        ├── CountAggregateJob.java  # 每 5 分钟聚合 + 写热门 ZSet
        └── VideoFeatureJob.java    # 每 10 分钟写视频特征缓存
```

以及 `config/RedisConfig.java` 行后追加 `├── dto/VideoFeature.java   # 特征缓存 JSON 结构`。

2. 「#### 定时聚合逻辑」标题改为「#### 定时任务逻辑」，在其代码块后追加：

```markdown
#### 视频特征刷新逻辑

```
@Scheduled(fixedDelay=10min)
VideoFeatureJob.refreshFeatures()
  1. SELECT id, cate, keyword FROM t_video_info WHERE status = 1 AND id > ? ORDER BY id LIMIT ?
     （keyset 分页替代 OFFSET，避免遍历期间数据变动翻页错位）
  2. 每批逐条: SET video:feature:{id} {"cate":..,"keyword":..} EX 604800
     （只写 status=1，JSON 不含 status；下架视频陈旧 key 靠 TTL 过期 + 推荐侧 MySQL 复核兜底）
```
```

3. 依赖表新增一行：

```markdown
| Jackson (`jackson-databind`) | 视频特征 JSON 序列化 |
```

4. 配置 yaml 代码块追加：

```yaml
job:
  aggregate:
    interval-ms: 300000  # 5 分钟
  feature:
    interval-ms: 600000  # 10 分钟
    batch-size: 500      # keyset 分页每批条数
    ttl-seconds: 604800  # 7 天
```

- [x] **Step 7: design.md — 各服务详细设计「3. 视频推荐服务」代码块**

将：

```
      步骤① 召回（只读 Redis）:
        → recallManager.recall() → 召回策略合并去重（视频 ID）
        → 并发读取 4 份去重 ZSet（user/visitor × exposure/history）→ 合并去重
        → 过滤已曝光/已下发 → 取前 size 个（feed 语义）
      步骤② 补全（读 MySQL）:
        → videoMapper.selectByIdsIn(pageIds) → 按召回顺序重排
        → 拼接 CDN 域名 → VideoVO
        → 异步 ZADD 下发记录（user 优先，无 user 用 visitor，只写一个 key）
```

替换为：

```
      步骤① 召回（只读 Redis）:
        → recallManager.recall() → 召回策略合并去重（视频 ID）
        → 并发读取 4 份去重 ZSet（user/visitor × exposure/history）→ 合并去重
        → 过滤已曝光/已下发（feed 语义）
      步骤①.5 特征过滤（只读 Redis）:
        → videoCache.getVideoFeatures(freshIds) 分批 MGET video:feature:{id}
        → cate ∈ valid-cates 白名单过滤（fail-closed）→ 取前 2*size 个
      步骤② 补全（读 MySQL）:
        → videoMapper.selectByIdsIn(2*size 个候选) → 按召回顺序重排 → 取前 size
        → 拼接 CDN 域名 → VideoVO
        → 同步 ZADD 下发记录（只写最终下发的 id；user 优先，无 user 用 visitor，只写一个 key）
```

- [x] **Step 8: CLAUDE.md — key 表与数据流**

1. 服务间协调 key 表，`video:popular` 行后新增：

```markdown
| `video:feature:{video_id}` | job-service | recommend | 视频特征 String(JSON: cate/keyword)，只写 status=1，每 10 分钟重写，TTL 7 天 |
```

2. C 端数据流一行，「召回**只读 Redis**（`video:popular`），MySQL 只做补全」改为「召回**只读 Redis**（`video:popular`），特征过滤读 `video:feature:{id}`（cate 白名单 `valid-cates`，fail-closed），MySQL 只做补全」。

3. 「常用命令」后端段「dev profile 下仍无默认值的配置（默认空串），需在 shell 中先导出」一行，在 `COS_CDN_DOMAIN`（video-admin-service 上传必需）之后追加：`MINI_SPREAD_RECOMMEND_VALID_CATES`（video-recommend-service 推荐必需，空 = 拦截全部返回空列表）。

- [x] **Step 9: docker-compose.yml 环境变量透传**

`video-recommend-service` 的 `environment:` 段，`COS_CDN_DOMAIN` 行后新增：

```yaml
      MINI_SPREAD_RECOMMEND_VALID_CATES: ${MINI_SPREAD_RECOMMEND_VALID_CATES:-}
```

- [x] **Step 10: .env.example 新增推荐配置段**

文件末尾追加：

```
# ============ 推荐配置 ============
# 推荐分类白名单（逗号分隔，与 t_video_info.cate 比对）:
# 为空 = 拦截全部（fail-closed），推荐接口将返回空列表，生产必填
MINI_SPREAD_RECOMMEND_VALID_CATES=travel
```

**注意：本项目禁止读写 `.env`。改完后在汇报中提示用户：将 `MINI_SPREAD_RECOMMEND_VALID_CATES` 同步到自己本地的 `.env`（本地联调）与 CVM 生产 `.env`。**

- [x] **Step 11: 全链路回归**

顺序启动两个服务（dev profile，job 用短间隔覆盖加速）：

```bash
cd backend/job-service && JOB_FEATURE_INTERVAL_MS=30000 SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
cd backend/video-recommend-service && MINI_SPREAD_RECOMMEND_VALID_CATES=travel SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```

```bash
curl "http://localhost:8083/api/video/recommend?page=1&size=4&visitorId=regression-$(date +%s)"
```

预期：返回 travel 分类视频；`redis-cli GET video:feature:<id>` 与 `TTL` 正常。两服务日志无 ERROR。验证完停服务。

- [x] **Step 12: 停下汇报，等用户确认后提交**

```bash
git add docs/design.md CLAUDE.md docker-compose.yml .env.example
git commit -m "docs: 更新设计文档与编排配置（视频特征缓存 video:feature 约定 key 与三步流水线）"
```

---

## Self-Review 记录

- **Spec 覆盖**：§4.1/4.2 → Task 1；§5.1 → Task 2 + Task 5 Step 9/10；§5.2/5.3 → Task 3 + Task 4；§7 文档更新 → Task 5；§6 边界降级 → Task 3（读失败降级）、Task 4（fail-closed 验证）。
- **类型一致性**：`RecallProperties.getValidCates()`/`getFeatureBatchSize()`（Task 2 定义）在 Task 3/4 中同名使用；`VideoCache.getVideoFeatures(List<Long>) → Map<Long, VideoFeature>`（Task 3 定义）在 Task 4 中同名使用；Redis key `video:feature:` 前缀两服务一致。
- **已确认决策**：10 分钟间隔（Task 1 Step 4 默认 600000）、JSON 只含 cate/keyword（Task 1 Step 2/3）、特征写入用 pipeline 批量 SET（Task 1 Step 3）、valid-cates dev/prod 写法完全一致均无默认值 `${MINI_SPREAD_RECOMMEND_VALID_CATES:}`（Task 2 Step 2/3）、不加内存缓存、valid-cates 空 = 拦截全部（Task 4 Step 3 反向验证）、key 缺失淘汰（Task 3 实现）。
