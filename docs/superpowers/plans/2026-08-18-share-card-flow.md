# 小程序分享与点击卡片进入 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 打通小程序分享完整链路：分享时生成 share_id 并落分享表（卡片标题含播放次数），好友点击卡片进入后经登录状态机 → 解析校验 → 上报点击表 → 卡片视频置首播放 → 推荐列表追加其后，并预留入口场景字段。

**Architecture:** 后端两处扩展：log-service 新增 `POST /api/log/share`、`POST /api/log/share-click` 两个独立端点分别写新表 `t_share_log` / `t_share_click_log`（旧 `/api/log/action` 与分享计数链路完全不动）；video-recommend-service 的 recommend 接口增加 shareId 备用参数（仅记录回显），新增 `GET /api/video/info` 按 video_id 返回与推荐列表一致的 VideoVO。小程序侧：新增 `utils/entry.js` 识别入口场景，`reporter.js` 扩展两个上报，action-bar 分享按钮改为 `button open-type="share"` 真实调起分享面板，index.js 新增 `onShareAppMessage` 与卡片进入流程（先身份 → 再卡片 → 再推荐列表）。

**Tech Stack:** 后端 Java 8 + Spring Boot 2.7.18（javax.*，无 var/records/text blocks）+ MyBatis-Plus；微信小程序原生 JS（CommonJS，无 npm 构建）；验证走 curl 冒烟 + 临时 node 脚本（不提交）+ 微信开发者工具人工确认（仓库无自动化测试惯例）。

**Spec:** `docs/superpowers/specs/2026-08-18-share-card-flow-design.md`

## Global Constraints

- 仓库无自动化测试惯例（新增测试需先与用户确认）：全部验证走临时脚本 `/tmp/*.js`（不提交）+ curl 冒烟 + 微信开发者工具人工确认
- Java 8 + Spring Boot 2.7.18：只能用 `javax.*`（非 `jakarta.*`），不可用 var/records/text blocks
- 本机无 Docker：MySQL/Redis 为 Homebrew 服务，联调用 `mysql -h127.0.0.1 -uroot -proot` / `redis-cli`，勿用 docker 命令
- 后端本地验证：`cd backend/<service> && SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run`（后台运行，验证完停止）
- 统一响应 envelope `{code, data}`：业务错误 HTTP 200 + 非 200 code
- 注释、文档、commit message 均为中文；conventional commits
- 提交纪律：每任务 checkpoint commit；全部完成后合并该任务所有提交为一个（合并前确认未推送）；与任务无关的既有改动不并入任务提交
- job-service、user-service、video-admin-service 零改动；`/api/log/action` 与 t_video_action_log 分享计数链路不动
- design.md 是唯一「当前设计态」，Task 9 统一同步
- spec 已含的既有决策（仅前端格式校验、不传卡片 video_id、标题拼接播放数、双上报保底计数等）不重复论证，按 spec 执行

---

### Task 1: 建表（schema.sql 两张新表）

**Files:**
- Modify: `backend/data/schema.sql`（文件末尾追加）

**Interfaces:**
- Consumes: 无（首个任务）
- Produces: 表 `t_share_log`、`t_share_click_log`（Task 2 写入）

- [ ] **Step 1: 记录任务基准 commit（供 Task 10 合并用）**

```bash
git rev-parse HEAD > /tmp/share-card-base
cat /tmp/share-card-base
```

- [ ] **Step 2: schema.sql 末尾追加两张新表**

在 [schema.sql](backend/data/schema.sql) 文件末尾（`t_video_action_log` 建表语句之后）追加：

```sql
CREATE TABLE IF NOT EXISTS t_share_log (
    id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '日志ID',
    user_id      BIGINT       NOT NULL DEFAULT 0      COMMENT '分享者用户ID（visitorId 模式为 0）',
    visitor_id   VARCHAR(64)  NOT NULL DEFAULT ''     COMMENT '分享者访客ID（BASE62随机串，长度可配）',
    video_id     BIGINT       NOT NULL                COMMENT '被分享的视频ID',
    share_id     VARCHAR(64)  NOT NULL                COMMENT '分享ID（share_id 协议串）',
    entry_source VARCHAR(32)  NOT NULL DEFAULT ''     COMMENT '业务入口归类（预留）: share_card/manual_open/ad_traffic',
    scene        INT          NULL                    COMMENT '微信原始场景值（预留，如 1007 单聊/1008 群聊/1044 朋友圈）',
    ip           VARCHAR(64)  NOT NULL DEFAULT ''     COMMENT '客户端IP（服务端解析）',
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上报时间',
    PRIMARY KEY (id),
    KEY idx_share_video_time (video_id, created_at),
    KEY idx_share_share_id (share_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户分享表';

CREATE TABLE IF NOT EXISTS t_share_click_log (
    id            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '日志ID',
    user_id       BIGINT      NOT NULL DEFAULT 0      COMMENT '点击者用户ID（visitorId 模式为 0）',
    visitor_id    VARCHAR(64) NOT NULL DEFAULT ''     COMMENT '点击者访客ID',
    share_user    BIGINT      NOT NULL DEFAULT 0      COMMENT '分享者用户ID（share_id 解析出；flag=0 时有值，flag=1 或解析失败为 0）',
    share_visitor VARCHAR(64) NOT NULL DEFAULT ''     COMMENT '分享者访客ID（share_id 解析出；flag=1 时有值，flag=0 或解析失败为空串）',
    video_id      BIGINT      NOT NULL DEFAULT 0      COMMENT '卡片视频ID（解析失败为 0）',
    share_id      VARCHAR(64) NOT NULL                COMMENT '卡片携带的 share_id 原始串（解析失败也原样保留）',
    entry_source  VARCHAR(32) NOT NULL DEFAULT ''     COMMENT '业务入口归类（预留）: share_card/manual_open/ad_traffic',
    scene         INT         NULL                    COMMENT '微信原始场景值（1007 单聊/1008 群聊/1044 朋友圈等）',
    ip            VARCHAR(64) NOT NULL DEFAULT ''     COMMENT '客户端IP（服务端解析）',
    created_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上报时间',
    PRIMARY KEY (id),
    KEY idx_click_share_id (share_id),
    KEY idx_click_video_time (video_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户点击卡片表';
```

- [ ] **Step 3: 导入本地 MySQL（Homebrew 服务）**

Run: `mysql -h127.0.0.1 -uroot -proot mini_spread < backend/data/schema.sql`
Expected: 无输出，退出码 0（全部 IF NOT EXISTS，幂等）。

- [ ] **Step 4: 验证两张表结构**

Run: `mysql -h127.0.0.1 -uroot -proot mini_spread -e "SHOW CREATE TABLE t_share_log\G SHOW CREATE TABLE t_share_click_log\G"`
Expected: 两表均存在，字段、默认值、注释、索引与 Step 2 DDL 完全一致。

- [ ] **Step 5: Commit**

```bash
git add backend/data/schema.sql
git commit -m "feat: 新增分享表 t_share_log 与点击卡片表 t_share_click_log

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 2: log-service 新增两个上报端点

**Files:**
- Create: `backend/log-service/src/main/java/com/minispread/log/dto/ShareLogRequest.java`
- Create: `backend/log-service/src/main/java/com/minispread/log/dto/ShareClickLogRequest.java`
- Create: `backend/log-service/src/main/java/com/minispread/log/entity/ShareLog.java`
- Create: `backend/log-service/src/main/java/com/minispread/log/entity/ShareClickLog.java`
- Create: `backend/log-service/src/main/java/com/minispread/log/mapper/ShareLogMapper.java`
- Create: `backend/log-service/src/main/java/com/minispread/log/mapper/ShareClickLogMapper.java`
- Modify: `backend/log-service/src/main/java/com/minispread/log/service/LogService.java`
- Modify: `backend/log-service/src/main/java/com/minispread/log/service/impl/LogServiceImpl.java`
- Modify: `backend/log-service/src/main/java/com/minispread/log/controller/LogController.java`

**Interfaces:**
- Consumes: 表 `t_share_log` / `t_share_click_log`（Task 1）
- Produces:
  - `POST /api/log/share`（body: `{userId, videoId, shareId, visitorId, entrySource?, scene?}`）→ 写 t_share_log；shareId 为空 → 忽略不入库；响应 `{code:200, data:null}`
  - `POST /api/log/share-click`（body: `{userId, videoId, shareId, shareUser, shareVisitor, visitorId, entrySource?, scene?}`）→ 写 t_share_click_log；shareId 为空 → 忽略不入库；响应 `{code:200, data:null}`

- [ ] **Step 1: 创建 ShareLogRequest DTO**

```java
package com.minispread.log.dto;

import lombok.Data;

/**
 * 分享上报请求
 */
@Data
public class ShareLogRequest {

    /** 分享者用户ID（visitorId 模式为 0） */
    private Long userId;

    /** 被分享的视频ID */
    private Long videoId;

    /** 分享ID（share_id 协议串） */
    private String shareId;

    /** 访客ID（小程序 api.js 自动附带） */
    private String visitorId;

    /** 业务入口归类（预留）: share_card/manual_open/ad_traffic */
    private String entrySource;

    /** 微信原始场景值（预留，现在分享时不传） */
    private Integer scene;
}
```

- [ ] **Step 2: 创建 ShareClickLogRequest DTO**

```java
package com.minispread.log.dto;

import lombok.Data;

/**
 * 点击分享卡片上报请求
 */
@Data
public class ShareClickLogRequest {

    /** 点击者用户ID（visitorId 模式为 0） */
    private Long userId;

    /** 卡片视频ID（解析失败为 0） */
    private Long videoId;

    /** 卡片携带的 share_id 原始串（解析失败也原样保留） */
    private String shareId;

    /** 分享者用户ID（share_id 解析出；flag=0 有值，flag=1 或解析失败为 0） */
    private Long shareUser;

    /** 分享者访客ID（share_id 解析出；flag=1 有值，flag=0 或解析失败为空串） */
    private String shareVisitor;

    /** 访客ID（小程序 api.js 自动附带） */
    private String visitorId;

    /** 业务入口归类（预留）: share_card/manual_open/ad_traffic */
    private String entrySource;

    /** 微信原始场景值（1007 单聊/1008 群聊/1044 朋友圈等） */
    private Integer scene;
}
```

- [ ] **Step 3: 创建 ShareLog 实体**

```java
package com.minispread.log.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户分享日志 — 映射 t_share_log
 */
@Data
@NoArgsConstructor
@TableName("t_share_log")
public class ShareLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 分享者用户ID（visitorId 模式为 0） */
    private Long userId;

    /** 分享者访客ID（BASE62 随机串） */
    private String visitorId;

    /** 被分享的视频ID */
    private Long videoId;

    /** 分享ID（share_id 协议串） */
    private String shareId;

    /** 业务入口归类（预留） */
    private String entrySource;

    /** 微信原始场景值（预留） */
    private Integer scene;

    /** 客户端IP（服务端从请求头解析） */
    private String ip;

    private LocalDateTime createdAt;

    public ShareLog(Long userId, String visitorId, Long videoId, String shareId,
                    String entrySource, Integer scene, String ip) {
        this.userId = userId;
        this.visitorId = visitorId;
        this.videoId = videoId;
        this.shareId = shareId;
        this.entrySource = entrySource;
        this.scene = scene;
        this.ip = ip;
    }
}
```

- [ ] **Step 4: 创建 ShareClickLog 实体**

```java
package com.minispread.log.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户点击分享卡片日志 — 映射 t_share_click_log
 */
@Data
@NoArgsConstructor
@TableName("t_share_click_log")
public class ShareClickLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 点击者用户ID（visitorId 模式为 0） */
    private Long userId;

    /** 点击者访客ID */
    private String visitorId;

    /** 分享者用户ID（share_id 解析出；flag=0 有值，flag=1 或解析失败为 0） */
    private Long shareUser;

    /** 分享者访客ID（share_id 解析出；flag=1 有值，flag=0 或解析失败为空串） */
    private String shareVisitor;

    /** 卡片视频ID（解析失败为 0） */
    private Long videoId;

    /** 卡片携带的 share_id 原始串（解析失败也原样保留） */
    private String shareId;

    /** 业务入口归类（预留） */
    private String entrySource;

    /** 微信原始场景值 */
    private Integer scene;

    /** 客户端IP（服务端从请求头解析） */
    private String ip;

    private LocalDateTime createdAt;

    public ShareClickLog(Long userId, String visitorId, Long shareUser, String shareVisitor,
                         Long videoId, String shareId, String entrySource, Integer scene, String ip) {
        this.userId = userId;
        this.visitorId = visitorId;
        this.shareUser = shareUser;
        this.shareVisitor = shareVisitor;
        this.videoId = videoId;
        this.shareId = shareId;
        this.entrySource = entrySource;
        this.scene = scene;
        this.ip = ip;
    }
}
```

- [ ] **Step 5: 创建两个 Mapper**

```java
package com.minispread.log.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.log.entity.ShareLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户分享日志 Mapper
 */
@Mapper
public interface ShareLogMapper extends BaseMapper<ShareLog> {
}
```

```java
package com.minispread.log.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.log.entity.ShareClickLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户点击分享卡片日志 Mapper
 */
@Mapper
public interface ShareClickLogMapper extends BaseMapper<ShareClickLog> {
}
```

- [ ] **Step 6: LogService 接口新增两个方法**

在 [LogService.java](backend/log-service/src/main/java/com/minispread/log/service/LogService.java) 的 import 区（`package` 行后）加：

```java
import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;
```

在 `process` 方法之后追加：

```java
    /**
     * 处理分享上报（写 t_share_log）
     * 分享计数仍走旧 action=share 链路（t_video_action_log），本方法只写归因表
     *
     * @param request 分享请求（shareId 为空时忽略）
     * @param ip      客户端IP（服务端从请求头解析）
     */
    void processShare(ShareLogRequest request, String ip);

    /**
     * 处理点击分享卡片上报（写 t_share_click_log）
     *
     * @param request 点击请求（shareId 为空时忽略）
     * @param ip      客户端IP（服务端从请求头解析）
     */
    void processShareClick(ShareClickLogRequest request, String ip);
```

- [ ] **Step 7: LogServiceImpl 实现两个方法**

[LogServiceImpl.java](backend/log-service/src/main/java/com/minispread/log/service/impl/LogServiceImpl.java) 三处修改：

① import 区（`package` 行后）加：

```java
import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;
import com.minispread.log.entity.ShareClickLog;
import com.minispread.log.entity.ShareLog;
import com.minispread.log.mapper.ShareClickLogMapper;
import com.minispread.log.mapper.ShareLogMapper;
```

② 字段区（`private final ExposureRedis exposureRedis;` 之后）加：

```java
    private final ShareLogMapper shareLogMapper;
    private final ShareClickLogMapper shareClickLogMapper;
```

③ 文件末尾（`process` 方法之后、类结束 `}` 之前）追加：

```java
    /**
     * 异步处理分享上报: 只写 t_share_log
     * shareId 为空 → 忽略（脏数据不入库）
     */
    @Override
    @Async
    public void processShare(ShareLogRequest request, String ip) {
        if (request == null || isBlank(request.getShareId())) {
            log.warn("分享上报 shareId 为空, 忽略");
            return;
        }
        shareLogMapper.insert(new ShareLog(
                idOrZero(request.getUserId()),
                strOrEmpty(request.getVisitorId()),
                idOrZero(request.getVideoId()),
                request.getShareId(),
                strOrEmpty(request.getEntrySource()),
                request.getScene(),
                ip));
        log.debug("分享日志已写入: userId={}, videoId={}, shareId={}",
                request.getUserId(), request.getVideoId(), request.getShareId());
    }

    /**
     * 异步处理点击分享卡片上报: 只写 t_share_click_log
     * shareId 为空 → 忽略（脏数据不入库）
     */
    @Override
    @Async
    public void processShareClick(ShareClickLogRequest request, String ip) {
        if (request == null || isBlank(request.getShareId())) {
            log.warn("点击卡片上报 shareId 为空, 忽略");
            return;
        }
        shareClickLogMapper.insert(new ShareClickLog(
                idOrZero(request.getUserId()),
                strOrEmpty(request.getVisitorId()),
                idOrZero(request.getShareUser()),
                strOrEmpty(request.getShareVisitor()),
                idOrZero(request.getVideoId()),
                request.getShareId(),
                strOrEmpty(request.getEntrySource()),
                request.getScene(),
                ip));
        log.debug("点击卡片日志已写入: userId={}, videoId={}, shareId={}, scene={}",
                request.getUserId(), request.getVideoId(), request.getShareId(), request.getScene());
    }

    /** null → 0L 兜底 */
    private static Long idOrZero(Long id) {
        return id == null ? 0L : id;
    }

    /** null → 空串兜底 */
    private static String strOrEmpty(String s) {
        return s == null ? "" : s;
    }

    /** 空串/空白串判断 */
    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
```

- [ ] **Step 8: LogController 新增两个端点**

[LogController.java](backend/log-service/src/main/java/com/minispread/log/controller/LogController.java) 两处修改：

① import 区（`package` 行后）加：

```java
import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;
```

② 类注释与 `report` 方法之间追加（即 `report` 方法之前）：

```java
    /**
     * 上报分享（写 t_share_log）
     * POST /api/log/share
     * 分享计数仍走 POST /api/log/action 的 action=share（双上报保底）
     */
    @PostMapping("/share")
    public ResponseEntity<Map<String, Object>> reportShare(@RequestBody ShareLogRequest request,
                                                           HttpServletRequest httpRequest) {
        // 解析客户端真实 IP（nginx 已配置 X-Forwarded-For / X-Real-IP 透传）
        String ip = resolveClientIp(httpRequest);

        // 异步写入，立即返回
        logService.processShare(request, ip);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", null);
        return ResponseEntity.ok(result);
    }

    /**
     * 上报点击分享卡片（写 t_share_click_log）
     * POST /api/log/share-click
     */
    @PostMapping("/share-click")
    public ResponseEntity<Map<String, Object>> reportShareClick(@RequestBody ShareClickLogRequest request,
                                                                HttpServletRequest httpRequest) {
        // 解析客户端真实 IP（nginx 已配置 X-Forwarded-For / X-Real-IP 透传）
        String ip = resolveClientIp(httpRequest);

        // 异步写入，立即返回
        logService.processShareClick(request, ip);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", null);
        return ResponseEntity.ok(result);
    }
```

- [ ] **Step 9: 编译检查**

Run: `cd backend/log-service && mvn -s settings.xml compile -q`
Expected: BUILD SUCCESS，无编译错误。

- [ ] **Step 10: 后台启动 log-service 并冒烟**

```bash
cd backend/log-service
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```
（后台运行；等待日志出现 `Started LogServiceApplication` 后执行 Step 11。前置：Homebrew MySQL/Redis 已启动。）

- [ ] **Step 11: curl 冒烟验证**

```bash
# ① 分享上报 → code 200
curl -s -X POST 'http://localhost:8084/api/log/share' -H 'Content-Type: application/json' \
  -d '{"userId":1,"videoId":2,"shareId":"0022a17","visitorId":"Ab3dEf9Gh2Jk","entrySource":""}'
# Expected: {"code":200,"data":null}

# ② 点击卡片上报（含分享者字段 + scene）→ code 200
curl -s -X POST 'http://localhost:8084/api/log/share-click' -H 'Content-Type: application/json' \
  -d '{"userId":3,"videoId":2,"shareId":"0022a17","shareUser":1,"shareVisitor":"","visitorId":"Xy9ZqW8Vr4Tk","entrySource":"share_card","scene":1007}'
# Expected: {"code":200,"data":null}

# ③ 点击卡片上报（解析失败场景: video_id=0、分享者字段空）→ code 200
curl -s -X POST 'http://localhost:8084/api/log/share-click' -H 'Content-Type: application/json' \
  -d '{"userId":3,"videoId":0,"shareId":"broken-id","shareUser":0,"shareVisitor":"","visitorId":"Xy9ZqW8Vr4Tk","entrySource":"share_card","scene":1008}'
# Expected: {"code":200,"data":null}

# ④ 空 shareId → code 200 但忽略不入库
curl -s -X POST 'http://localhost:8084/api/log/share' -H 'Content-Type: application/json' \
  -d '{"userId":1,"videoId":2,"shareId":"","visitorId":"Ab3dEf9Gh2Jk"}'
# Expected: {"code":200,"data":null}，日志出现 "分享上报 shareId 为空, 忽略"
```

- [ ] **Step 12: 查库验证落行**

Run: `mysql -h127.0.0.1 -uroot -proot mini_spread -e "SELECT id,user_id,visitor_id,video_id,share_id,entry_source,scene,ip,created_at FROM t_share_log ORDER BY id DESC LIMIT 3; SELECT id,user_id,visitor_id,share_user,share_visitor,video_id,share_id,entry_source,scene,ip FROM t_share_click_log ORDER BY id DESC LIMIT 3;"`
Expected:
- t_share_log 恰 1 行（① 的数据；④ 未入库）：user_id=1、visitor_id=Ab3dEf9Gh2Jk、video_id=2、share_id=0022a17、entry_source=''、scene=NULL、ip=127.0.0.1
- t_share_click_log 恰 2 行（②③）：② user_id=3、share_user=1、share_visitor=''、video_id=2、scene=1007；③ video_id=0、share_user=0、scene=1008；ip=127.0.0.1

- [ ] **Step 13: 停止 log-service 进程**

停止 Step 10 启动的后台进程（Ctrl+C 或 kill）。

- [ ] **Step 14: Commit**

```bash
git add backend/log-service/src/main/java
git commit -m "feat: log-service 新增分享/点击卡片上报端点（t_share_log / t_share_click_log）

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 3: recommend 接口增加 shareId 备用参数

**Files:**
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/controller/RecommendController.java`
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/service/RecommendService.java`
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/service/impl/RecommendServiceImpl.java`

**Interfaces:**
- Consumes: 无（独立改动）
- Produces: `GET /api/video/recommend` 可选参数 `shareId`；非空时响应 `data` 回显 `shareId`

- [ ] **Step 1: RecommendController 增加参数并透传**

[RecommendController.java](backend/video-recommend-service/src/main/java/com/minispread/recommend/controller/RecommendController.java) 的 `recommend` 方法签名改为（并同步透传调用）：

```java
    /**
     * 获取个性化推荐视频列表
     * GET /api/video/recommend?userId=1&page=1&size=4&visitorId=xxx&shareId=xxx
     *
     * 召回只读 Redis，按 ID 补全读 MySQL，过滤曝光/下发去重数据（user/visitor 双维度）
     * userId 可为空（visitorId 模式）: 未登录访客仅靠 visitorId 去重
     * shareId 可选（分享归因备用）: 仅记录与回显，不参与任何召回/过滤逻辑
     */
    @GetMapping("/recommend")
    public ResponseEntity<Map<String, Object>> recommend(
            @RequestParam(required = false) Long userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "4") int size,
            // 访客ID（可为空）: 参与曝光/下发去重数据的合并过滤
            @RequestParam(required = false) String visitorId,
            // 分享ID（备用）: 仅记录与回显，为后续内容打散/多样性策略预留
            @RequestParam(required = false) String shareId) {

        Map<String, Object> data = recommendService.getRecommend(userId, page, size, visitorId, shareId);
```

- [ ] **Step 2: RecommendService 接口签名更新**

[RecommendService.java](backend/video-recommend-service/src/main/java/com/minispread/recommend/service/RecommendService.java) 的 `getRecommend` 声明改为：

```java
    /**
     * 获取个性化推荐视频列表
     *
     * 两步流水线:
     * ① 召回（只读 Redis）: 召回策略 → 过滤去重数据（user/visitor × exposure/history 并发读取合并）→ 分页
     * ② 补全（读 MySQL）:   按 ID 查询视频信息
     *
     * @param userId    用户ID
     * @param page      页码
     * @param size      每页数量
     * @param visitorId 访客ID（可为空，参与去重数据合并）
     * @param shareId   分享ID（备用，可为空）: 仅记录与回显
     * @return { list: VideoVO[], page, size, hasMore, shareId? }
     */
    Map<String, Object> getRecommend(Long userId, int page, int size, String visitorId, String shareId);
```

- [ ] **Step 3: RecommendServiceImpl 实现透传 + 回显**

[RecommendServiceImpl.java](backend/video-recommend-service/src/main/java/com/minispread/recommend/service/impl/RecommendServiceImpl.java) 三处修改：

① 方法签名：

```java
    @Override
    public Map<String, Object> getRecommend(Long userId, int page, int size, String visitorId, String shareId) {
```

② `log.info` 行改为（追加 shareId）：

```java
        log.info("推荐视频: userId={}, visitorId={}, shareId={}, page={}, 候选 {} 条, 去重 {} 条, 特征过滤后 {} 条, 返回 {} 条",
                userId, visitorId, shareId, page, candidateIds.size(), seenIds.size(), eligibleIds.size(), voList.size());
```

③ `result.put("hasMore", hasMore);` 之后追加：

```java
        // shareId 备用参数: 仅回显（非空时），不参与任何过滤/切片
        if (shareId != null && !shareId.isEmpty()) {
            result.put("shareId", shareId);
        }
```

- [ ] **Step 4: 编译检查**

Run: `cd backend/video-recommend-service && mvn -s settings.xml compile -q`
Expected: BUILD SUCCESS。

- [ ] **Step 5: 后台启动 recommend-service 并冒烟**

```bash
cd backend/video-recommend-service
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```
（后台运行；等待 `Started RecommendServiceApplication`。注意：未设置 `MINI_SPREAD_RECOMMEND_VALID_CATES` 时列表为空属正常（fail-closed），不影响 shareId 回显验证。）

- [ ] **Step 6: curl 冒烟验证**

```bash
# 带 shareId → data 回显 shareId
curl -s 'http://localhost:8083/api/video/recommend?page=1&size=4&shareId=testshare01'
# Expected: {"code":200,"data":{...,"shareId":"testshare01"}}（list 可能为空，属正常）

# 不带 shareId → data 无 shareId 字段（行为与旧版一致）
curl -s 'http://localhost:8083/api/video/recommend?page=1&size=4'
# Expected: {"code":200,"data":{...}}（无 shareId 字段）
```

- [ ] **Step 7: 停止 recommend-service 进程**

停止 Step 5 启动的后台进程。

- [ ] **Step 8: Commit**

```bash
git add backend/video-recommend-service/src/main/java
git commit -m "feat: 推荐接口增加 shareId 备用参数（仅记录与回显）

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 4: 新增 GET /api/video/info 按 video_id 获取视频信息

**Files:**
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/controller/RecommendController.java`
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/service/RecommendService.java`
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/service/impl/RecommendServiceImpl.java`

**Interfaces:**
- Consumes: `VideoMapper.selectByIdsIn(List<Long>)`（已存在，自带 status=1 过滤）、`VideoVO.from(Video, String)`（已存在）
- Produces: `GET /api/video/info?videoId=1` → 上架视频返回 `{code:200, data: VideoVO}`（与推荐列表数据一致）；videoId 缺失/非正整数 → `{code:400, message}`；查无或下架 → `{code:404, message}`；业务错误均为 HTTP 200 + 非 200 code

- [ ] **Step 1: RecommendService 接口新增 getVideoInfo**

[RecommendService.java](backend/video-recommend-service/src/main/java/com/minispread/recommend/service/RecommendService.java) 追加 import 与接口方法：

```java
import com.minispread.recommend.dto.VideoVO;
```

```java
    /**
     * 按 video_id 获取单个上架视频信息（与推荐列表数据一致）
     *
     * @param videoId 视频ID（正整数）
     * @return 视频 VO；不存在或已下架返回 null
     */
    VideoVO getVideoInfo(Long videoId);
```

- [ ] **Step 2: RecommendServiceImpl 实现**

[RecommendServiceImpl.java](backend/video-recommend-service/src/main/java/com/minispread/recommend/service/impl/RecommendServiceImpl.java) 的 `addHistory` 方法之后追加：

```java
    /**
     * 按 ID 获取单个上架视频信息
     * 复用步骤②补全查询（自带 WHERE status=1，下架/不存在均查不到）
     *
     * @return 视频 VO；不存在或已下架返回 null
     */
    @Override
    public VideoVO getVideoInfo(Long videoId) {
        List<Video> videos = videoMapper.selectByIdsIn(Collections.singletonList(videoId));
        if (videos.isEmpty()) {
            return null;
        }
        return VideoVO.from(videos.get(0), cdnDomain);
    }
```

- [ ] **Step 3: RecommendController 新增 /info 端点**

[RecommendController.java](backend/video-recommend-service/src/main/java/com/minispread/recommend/controller/RecommendController.java) 的 `recommend` 方法之后追加：

```java
    /**
     * 按 video_id 获取单个视频信息（与推荐列表数据一致）
     * GET /api/video/info?videoId=1
     *
     * 供分享卡片进入时获取卡片视频；仅返回 status=1 的上架视频
     */
    @GetMapping("/info")
    public ResponseEntity<Map<String, Object>> info(
            @RequestParam(required = false) Long videoId) {

        Map<String, Object> result = new HashMap<>();

        // videoId 必填且为正整数
        if (videoId == null || videoId <= 0) {
            result.put("code", 400);
            result.put("message", "参数错误: videoId 必须为正整数");
            return ResponseEntity.ok(result);
        }

        VideoVO video = recommendService.getVideoInfo(videoId);
        if (video == null) {
            result.put("code", 404);
            result.put("message", "视频不存在或已下架");
            return ResponseEntity.ok(result);
        }

        result.put("code", 200);
        result.put("data", video);
        return ResponseEntity.ok(result);
    }
```

并补充 import：

```java
import com.minispread.recommend.dto.VideoVO;
```

- [ ] **Step 4: 编译检查**

Run: `cd backend/video-recommend-service && mvn -s settings.xml compile -q`
Expected: BUILD SUCCESS。

- [ ] **Step 5: 后台启动 recommend-service 并冒烟**

```bash
cd backend/video-recommend-service
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
```
（后台运行；等待 `Started RecommendServiceApplication`。）

- [ ] **Step 6: curl 冒烟验证**

```bash
# ① 查一个上架视频 ID 备用
mysql -h127.0.0.1 -uroot -proot mini_spread -e "SELECT id FROM t_video_info WHERE status=1 LIMIT 1"
# 记下该 ID 替换下面 <上架id>

# ② 上架视频 → code 200 + VideoVO 全字段（含 playCount/shareCount）
curl -s 'http://localhost:8083/api/video/info?videoId=<上架id>'
# Expected: {"code":200,"data":{"id":..,"title":..,"coverUrl":..,"videoUrl":..,"duration":..,"shareCount":..,"playCount":..}}

# ③ 非法参数 → code 400（HTTP 200）
curl -s 'http://localhost:8083/api/video/info?videoId=0'
# Expected: {"code":400,"message":"参数错误: videoId 必须为正整数"}
curl -s 'http://localhost:8083/api/video/info'
# Expected: 同上 code 400

# ④ 不存在的视频 → code 404（HTTP 200）
curl -s 'http://localhost:8083/api/video/info?videoId=999999999'
# Expected: {"code":404,"message":"视频不存在或已下架"}

# ⑤ 下架视频（若 ① 查到 id 也可直接对已下架 id 验证）→ code 404
```

- [ ] **Step 7: 停止 recommend-service 进程**

停止 Step 5 启动的后台进程。

- [ ] **Step 8: Commit**

```bash
git add backend/video-recommend-service/src/main/java
git commit -m "feat: 推荐服务新增按 video_id 获取视频信息接口 GET /api/video/info

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 5: 小程序新增 utils/entry.js + reporter.js 扩展两个上报

**Files:**
- Create: `frontends/wechat-app/utils/entry.js`
- Modify: `frontends/wechat-app/utils/reporter.js`
- 临时（不提交）: `/tmp/verify-entry.js`

**Interfaces:**
- Consumes: `utils/api.js` 的 `call(method, path, data)`（已存在）
- Produces:
  - `entryInfo.getEntryInfo() → { scene, query }`；`entryInfo.classifyEntry(entry) → 'share_card' | 'manual_open'`（classifyEntry 为纯函数，不依赖 wx，node 可直跑验证）
  - `reporter.reportShare({ userId, videoId, shareId, entrySource })`；`reporter.reportShareClick({ userId, videoId, shareId, shareUser, shareVisitor, entrySource, scene })`；导出 `{ report, reportShare, reportShareClick }`

- [ ] **Step 1: 创建 utils/entry.js**

```js
/**
 * 入口场景模块
 *
 * 识别小程序入口来源（需求: 区分分享卡片进入 / 主动打开，预留外部广告引流扩展）:
 * - share_card  — 分享卡片进入（启动参数 query 含 share_id）
 * - manual_open — 主动打开（其余场景）
 * - ad_traffic  — 预留: 外部广告/引流（后续按 scene/query 特征扩展归类）
 */
const ENTRY_SHARE_CARD = 'share_card'
const ENTRY_MANUAL_OPEN = 'manual_open'

/**
 * 读取入口参数（冷启动为主，热启动被卡片拉起时以 enterOptions 为准）
 * @returns {{scene: number|undefined, query: object}} 微信场景值 + 启动参数
 */
function getEntryInfo() {
  // 冷启动参数
  const launch = wx.getLaunchOptionsSync ? wx.getLaunchOptionsSync() : {}
  // 热启动参数（已在运行中被分享卡片拉起）
  const enter = wx.getEnterOptionsSync ? wx.getEnterOptionsSync() : {}

  // 热启动参数含 share_id 时优先采用（以最近一次进入为准），否则用冷启动参数
  const enterQuery = (enter && enter.query) || {}
  if (enterQuery.share_id) {
    return { scene: enter.scene, query: enterQuery }
  }
  const launchQuery = (launch && launch.query) || {}
  return { scene: launch.scene, query: launchQuery }
}

/**
 * 入口归类（纯函数，便于验证与扩展）
 * @param {{scene: number|undefined, query: object}} entry
 * @returns {string} 'share_card' | 'manual_open'
 */
function classifyEntry(entry) {
  const query = (entry && entry.query) || {}
  if (query.share_id) {
    return ENTRY_SHARE_CARD
  }
  return ENTRY_MANUAL_OPEN
}

module.exports = { getEntryInfo, classifyEntry }
```

- [ ] **Step 2: 写临时验证脚本（classifyEntry 纯函数用例）**

```js
/**
 * entry.js 临时验证脚本（不提交）— classifyEntry 纯函数用例
 * 用法: node /tmp/verify-entry.js
 */
const { classifyEntry } = require('/Users/jch/workspace/project/learning/mini-spread/frontends/wechat-app/utils/entry.js')

let failures = 0
function check(name, cond, extra) {
  if (cond) {
    console.log('PASS ' + name)
  } else {
    failures++
    console.error('FAIL ' + name + (extra === undefined ? '' : ' => ' + extra))
  }
}

check('share_id 存在 → share_card',
  classifyEntry({ scene: 1007, query: { share_id: '0022a17' } }) === 'share_card')
check('share_id 空串 → manual_open',
  classifyEntry({ scene: 1007, query: { share_id: '' } }) === 'manual_open')
check('无 share_id（群聊场景但非卡片）→ manual_open',
  classifyEntry({ scene: 1008, query: {} }) === 'manual_open')
check('主动打开 → manual_open',
  classifyEntry({ scene: 1001, query: {} }) === 'manual_open')
check('朋友圈场景（1044，暂不单独归类）→ manual_open',
  classifyEntry({ scene: 1044, query: {} }) === 'manual_open')
check('entry 为 null → manual_open（防御）',
  classifyEntry(null) === 'manual_open')

if (failures) {
  console.error('\n共 ' + failures + ' 个用例失败')
  process.exit(1)
} else {
  console.log('\n全部用例通过')
}
```

- [ ] **Step 3: 运行验证脚本**

Run: `node /tmp/verify-entry.js`
Expected: 全部 PASS（共 6 条），退出码 0。

- [ ] **Step 4: 语法检查**

Run: `node --check frontends/wechat-app/utils/entry.js`
Expected: 无输出，退出码 0。

- [ ] **Step 5: reporter.js 扩展两个上报**

[reporter.js](frontends/wechat-app/utils/reporter.js) 整文件替换为：

```js
/**
 * 日志上报模块
 * 所有用户行为统一通过此模块上报到日志服务
 *
 * POST /api/log/action 的 action 枚举:
 *   login    — 用户登录
 *   exposure — 视频曝光（swiper 切换到该视频）
 *   play     — 视频开始播放
 *   click    — 点击视频
 *   share    — 分享（写 t_video_action_log，job-service 聚合分享计数）
 *
 * 分享归因独立端点:
 *   reportShare      — 写 t_share_log（分享表）
 *   reportShareClick — 写 t_share_click_log（点击卡片表）
 */
const api = require('./api')

/**
 * 上报用户行为日志
 * @param {number} userId  用户ID（visitorId 模式下可为空，仍上报）
 * @param {number} videoId 视频ID（login 时传 null 或 0）
 * @param {string} action  行为类型
 */
function report(userId, videoId, action) {
  // userId 可为空（visitorId 模式）: 所有行为均上报，visitorId 由 api.js 自动携带
  api.call('POST', '/api/log/action', {
    userId: userId || 0,
    videoId: videoId || 0,
    action: action
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

/**
 * 上报分享（写 t_share_log；分享计数仍走 action=share 双上报）
 * @param {object} params { userId, videoId, shareId, entrySource }
 */
function reportShare({ userId, videoId, shareId, entrySource }) {
  api.call('POST', '/api/log/share', {
    userId: userId || 0,
    videoId: videoId || 0,
    shareId: shareId || '',
    entrySource: entrySource || ''
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

/**
 * 上报点击分享卡片（写 t_share_click_log）
 * @param {object} params { userId, videoId, shareId, shareUser, shareVisitor, entrySource, scene }
 *   videoId/shareUser/shareVisitor 为卡片（分享者）侧数据，解析失败时分别为 0/0/''
 */
function reportShareClick({ userId, videoId, shareId, shareUser, shareVisitor, entrySource, scene }) {
  api.call('POST', '/api/log/share-click', {
    userId: userId || 0,
    videoId: videoId || 0,
    shareId: shareId || '',
    shareUser: shareUser || 0,
    shareVisitor: shareVisitor || '',
    entrySource: entrySource || '',
    scene: scene
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

module.exports = { report, reportShare, reportShareClick }
```

- [ ] **Step 6: 语法检查**

Run: `node --check frontends/wechat-app/utils/reporter.js`
Expected: 无输出，退出码 0。

- [ ] **Step 7: Commit**

```bash
git add frontends/wechat-app/utils/entry.js frontends/wechat-app/utils/reporter.js
git commit -m "feat: 小程序新增入口场景模块 entry.js + reporter 扩展分享/点击卡片上报

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 6: 分享链路（action-bar 按钮 button 化 + index.js onShareAppMessage）

**Files:**
- Modify: `frontends/wechat-app/components/action-bar/action-bar.wxml`
- Modify: `frontends/wechat-app/components/action-bar/action-bar.wxss`
- Modify: `frontends/wechat-app/components/action-bar/action-bar.js`
- Modify: `frontends/wechat-app/pages/index/index.js`

**Interfaces:**
- Consumes: `reporter.reportShare`（Task 5）、`shareIdUtil.generateShareId`（已存在，`utils/shareId.js`）、`visitor.getVisitorId()`（已存在）
- Produces: 页面 `onShareAppMessage()`（button open-type="share" 调起微信分享面板时触发；返回 `{title, path, imageUrl}`）；`action-bar` 分享按钮真实调起分享面板

- [ ] **Step 1: action-bar.wxml — view 改 button open-type="share"**

[action-bar.wxml](frontends/wechat-app/components/action-bar/action-bar.wxml) 整文件替换为：

```xml
<!--
  action-bar 组件
  视频右侧操作栏: 分享（button open-type="share" 调起微信分享面板）

  props:
    video  — 视频数据 { id, shareCount }
    userId — 当前用户ID
-->
<view class="action-bar">
  <!-- 分享（open-type="share" 触发页面 onShareAppMessage；bindtap 保留计数上报） -->
  <button class="action-item" open-type="share" bindtap="onShare">
    <view class="icon-share"></view>
    <text class="count">{{video.shareCount || 0}}</text>
  </button>
</view>
```

- [ ] **Step 2: action-bar.wxss — button 样式重置**

[action-bar.wxss](frontends/wechat-app/components/action-bar/action-bar.wxss) 的 `.action-item` 规则整段替换为：

```css
/* 单个操作项（button 重置: 去掉默认边框/背景/内边距/after 边框，外观与原来 view 一致） */
.action-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 0;
  margin: 0;
  background: transparent;
  border: none;
  line-height: inherit;
  font-size: inherit;
}

/* button 默认的 ::after 边框清除 */
.action-item::after {
  border: none;
}
```

- [ ] **Step 3: action-bar.js — onShare 简化为计数上报**

[action-bar.js](frontends/wechat-app/components/action-bar/action-bar.js) 整文件替换为：

```js
/**
 * action-bar 组件
 *
 * 视频右侧操作栏:
 * - 分享（button open-type="share" 调起微信分享面板，触发页面 onShareAppMessage）
 *
 * tap 回调负责分享计数上报（写 t_video_action_log，job-service 聚合）；
 * 分享归因表（t_share_log）由页面 onShareAppMessage 上报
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
     * 分享按钮 tap（open-type="share" 调起面板时同时触发）
     * 仅上报分享计数；share_id 生成与 t_share_log 上报在页面 onShareAppMessage
     */
    onShare() {
      reporter.report(this.properties.userId, this.properties.video.id, 'share')
    }
  }
})
```

- [ ] **Step 4: index.js — require 扩展 + onShareAppMessage**

[index.js](frontends/wechat-app/pages/index/index.js) 两处修改：

① 文件头 require 区（`const config = require('../../config')` 之后）加：

```js
const entryInfo = require('../../utils/entry')
const shareIdUtil = require('../../utils/shareId')
const visitor = require('../../utils/visitor')
```

② 类末尾（`onVideoClick` 方法之后、`})` 之前）追加：

```js
  /**
   * 微信分享回调（button open-type="share" 调起分享面板时触发）
   * 生成 share_id 随 path 下发；标题拼接播放次数；上报 t_share_log（计数另走 action=share）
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

    // 标题拼接播放次数（playCount > 0 才拼接，原样数字）
    const playCount = video.playCount || 0
    const title = playCount > 0
      ? video.title + '｜已播放 ' + playCount + ' 次'
      : video.title

    return {
      title: title,
      path: path,
      imageUrl: video.coverUrl
    }
  }
```

- [ ] **Step 5: 语法检查**

Run: `node --check frontends/wechat-app/pages/index/index.js && node --check frontends/wechat-app/components/action-bar/action-bar.js`
Expected: 无输出，退出码 0。

- [ ] **Step 6: 微信开发者工具人工确认（用户执行）**

用微信开发者工具打开 `frontends/wechat-app/`：
1. 编译无报错；分享按钮外观与改造前一致（透明背景、无按钮边框）
2. 点击分享按钮 → 真实调起微信分享面板；卡片标题为「<视频标题>｜已播放 N 次」（N=该视频 playCount），封面为视频封面
3. 发送/模拟分享后：`t_share_log` 新增一行（share_id 非空、video_id 正确）；`t_video_action_log` 的 share 计数行为未中断（旧 action=share 仍落行）

**等待用户确认后再进入 Step 7。**

- [ ] **Step 7: Commit**

```bash
git add frontends/wechat-app/components/action-bar frontends/wechat-app/pages/index/index.js
git commit -m "feat: 分享链路（分享按钮 button 化 + onShareAppMessage 生成 share_id 与上报）

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 7: 卡片进入流程（index.js）

**Files:**
- Modify: `frontends/wechat-app/pages/index/index.js`

**Interfaces:**
- Consumes: `entryInfo.getEntryInfo()` / `classifyEntry`（Task 5）、`reporter.reportShareClick`（Task 5）、`shareIdUtil.parseShareId`（已存在）、`GET /api/video/info`（Task 4）、`GET /api/video/recommend` 的 `shareId` 参数（Task 3）
- Produces: 卡片进入完整流程（先身份 → 再卡片 → 再推荐列表）；主动打开行为不变

- [ ] **Step 1: onLoad 增加入口识别分支**

[index.js](frontends/wechat-app/pages/index/index.js) 的 `onLoad` 方法整段替换为：

```js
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
```

- [ ] **Step 2: onLoginReady 扩展卡片流程触发**

[index.js](frontends/wechat-app/pages/index/index.js) 的 `onLoginReady` 方法整段替换为：

```js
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
```

- [ ] **Step 3: buildRecommendUrl 附加 shareId**

[index.js](frontends/wechat-app/pages/index/index.js) 的 `buildRecommendUrl` 方法整段替换为：

```js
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
```

- [ ] **Step 4: loadVideos 支持卡片首次追加分支**

[index.js](frontends/wechat-app/pages/index/index.js) 的 `loadVideos` 方法中两段替换：

① 列表拼接段（`const newVideos = data.list || []` 至 `this.setData({` 前）替换为：

```js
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
```

② 曝光补报段（`// swiper 首次渲染不会触发 bindchange，首条视频曝光需手动补报` 起至该 if 块结束）替换为：

```js
      // swiper 首次渲染不会触发 bindchange，首条视频曝光需手动补报
      // （卡片进入的首次加载跳过: 卡片视频曝光已由 runCardEntryFlow 补报）
      if (isFirstPage && !isCardFirstLoad) {
        this.reportFirstVideoExposure(newVideos)
      }
```

- [ ] **Step 5: 新增 runCardEntryFlow 方法**

[index.js](frontends/wechat-app/pages/index/index.js) 类末尾（`onShareAppMessage` 方法之后、`})` 之前）追加：

```js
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
```

- [ ] **Step 6: 语法检查**

Run: `node --check frontends/wechat-app/pages/index/index.js`
Expected: 无输出，退出码 0。

- [ ] **Step 7: 微信开发者工具人工确认（用户执行）**

用微信开发者工具打开 `frontends/wechat-app/`，在「编译模式」添加自定义启动参数 `pages/index/index?share_id=<真实分享生成的 share_id>`（可先在 Task 6 验证时记下一个）逐项确认：

1. **正常卡片进入**：启动后先展示 loading/拦截（若身份未就绪）→ 身份就绪后首条为卡片视频并自动播放 → 下滑为推荐列表且无重复视频；`t_share_click_log` 落一行（video_id=卡片视频、share_user/share_visitor 按 flag 正确、entry_source=share_card、scene 有值）
2. **解析失败卡片**（编译参数 `share_id=broken-id`）：不展示卡片视频，直接进入常规推荐；点击表落一行 video_id=0、share_user=0
3. **卡片视频已下架**（对已下架视频的 share_id）：忽略卡片视频，常规推荐正常
4. **拦截态进入**：显示「请求异常」拦截 UI → 点「再试一次」成功 → 卡片流程正常执行
5. **卡片视频再次分享**：首条卡片视频点分享 → 生成新 share_id（当前点击者身份 + 卡片视频 id）、卡片标题含播放次数
6. **主动打开**（不带参数）：行为与改造前完全一致（立即加载、无点击上报）

**等待用户确认后再进入 Step 8。**

- [ ] **Step 8: Commit**

```bash
git add frontends/wechat-app/pages/index/index.js
git commit -m "feat: 卡片进入流程（入口识别 + share_id 校验 + 点击上报 + 卡片视频置首）

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 8: design.md 同步

**Files:**
- Modify: `docs/design.md`

**Interfaces:**
- Consumes: Task 1~7 全部产出
- Produces: design.md 与实现一致（4 个同步点，见下）

- [ ] **Step 1: 「数据库设计」章节新增两表**

在 [design.md](docs/design.md) 的 `### 视频行为日志表 t_video_action_log` 小节之后、`---` 分隔线之前插入：

```markdown
### 用户分享表 `t_share_log` — 日志服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| user_id | BIGINT | 分享者用户ID（visitorId 模式为 0） |
| visitor_id | VARCHAR(64) | 分享者访客ID |
| video_id | BIGINT | 被分享的视频ID |
| share_id | VARCHAR(64) | 分享ID（share_id 协议串） |
| entry_source | VARCHAR(32) | 业务入口归类（预留）: share_card/manual_open/ad_traffic |
| scene | INT | 微信原始场景值（预留，如 1007 单聊/1008 群聊/1044 朋友圈） |
| ip | VARCHAR(64) | 客户端IP（服务端解析） |
| created_at | DATETIME | 上报时间 |

索引：`idx_share_video_time (video_id, created_at)`、`idx_share_share_id (share_id)`

### 用户点击卡片表 `t_share_click_log` — 日志服务管理

| 字段 | 类型 | 说明 |
|------|------|------|
| id | BIGINT PK | 自增主键 |
| user_id | BIGINT | 点击者用户ID（visitorId 模式为 0） |
| visitor_id | VARCHAR(64) | 点击者访客ID |
| share_user | BIGINT | 分享者用户ID（share_id 解析出；flag=0 有值，flag=1 或解析失败为 0） |
| share_visitor | VARCHAR(64) | 分享者访客ID（share_id 解析出；flag=1 有值，flag=0 或解析失败为空串） |
| video_id | BIGINT | 卡片视频ID（解析失败为 0） |
| share_id | VARCHAR(64) | 卡片携带的 share_id 原始串（解析失败也原样保留） |
| entry_source | VARCHAR(32) | 业务入口归类（预留）: share_card/manual_open/ad_traffic |
| scene | INT | 微信原始场景值（1007 单聊/1008 群聊/1044 朋友圈等） |
| ip | VARCHAR(64) | 客户端IP（服务端解析） |
| created_at | DATETIME | 上报时间 |

索引：`idx_click_share_id (share_id)`、`idx_click_video_time (video_id, created_at)`
```

- [ ] **Step 2: 「三、视频推荐服务」章节更新 recommend 参数 + 新增 info 接口**

在 [design.md](docs/design.md) 的 `#### 9. 获取推荐视频列表（核心接口）` 的参数列表（`- size` 行之后）插入：

```markdown
- `shareId` — 分享ID（可选，备用）: 仅记录与回显（非空时 data 回显），不参与召回/过滤/切片，为后续内容打散/多样性策略预留
```

响应示例中 `"page": 1, "size": 4, "hasMore": true` 行后补充说明一行：

```markdown
（带 shareId 请求时 data 额外回显 "shareId": "..."）
```

在 `> 已删除 GET /api/video/popular 接口...` 一行之后追加：

```markdown
#### 10. 按 video_id 获取单个视频信息（卡片进入用）
```
GET /api/video/info?videoId=1
```

参数：
- `videoId` — 视频ID（必填，正整数；缺失或非正整数 → code 400「参数错误」）

成功响应（与推荐列表数据一致）：
```json
{
  "code": 200,
  "data": {
    "id": 1, "title": "视频标题",
    "coverUrl": "https://cdn.example.com/covers/1.jpg",
    "videoUrl": "https://cdn.example.com/videos/1.mp4",
    "duration": 30, "shareCount": 50, "playCount": 1000
  }
}
```

- 仅返回 status=1 的上架视频；不存在或已下架 → code 404「视频不存在或已下架」（业务错误 HTTP 200 + 非 200 code）
- 复用步骤②补全查询（`selectByIdsIn` 单元素列表），供分享卡片进入时获取卡片视频
```

- [ ] **Step 3: 「四、日志服务」章节新增两个端点**

在 [design.md](docs/design.md) 的 `#### 11. 上报行为日志` 小节之后追加：

```markdown
#### 12. 上报分享（分享表）
```
POST /api/log/share
```
请求：
```json
{
  "userId": 1,
  "videoId": 1,
  "shareId": "0022a17",
  "visitorId": "访客ID（api.js 自动附带）",
  "entrySource": "业务入口归类（预留，现在传空串）",
  "scene": "微信原始场景值（预留，现在不传）"
}
```
响应：`{ "code": 200 }`

- 只写 `t_share_log`（分享归因）；分享计数仍由旧 `action=share` → `t_video_action_log` 链路聚合（小程序分享时双上报）
- `shareId` 为空 → 忽略不入库；`@Async` 异步写入；IP 解析同 action 端点

#### 13. 上报点击分享卡片（点击卡片表）
```
POST /api/log/share-click
```
请求：
```json
{
  "userId": 3,
  "videoId": 2,
  "shareId": "0022a17",
  "shareUser": 1,
  "shareVisitor": "",
  "visitorId": "访客ID（api.js 自动附带）",
  "entrySource": "share_card",
  "scene": 1007
}
```
响应：`{ "code": 200 }`

- 只写 `t_share_click_log`（卡片进入归因，不写 t_video_action_log；卡片视频实际播放走正常 exposure/play 上报）
- `videoId`/`shareUser`/`shareVisitor` 为卡片（分享者）侧数据：share_id 解析成功按 flag 填充，解析失败分别为 0/0/空串；`shareId` 原样保留
- `shareId` 为空 → 忽略不入库；`@Async` 异步写入；IP 解析同 action 端点
```

- [ ] **Step 4: 「微信小程序前端设计」章节更新**

[design.md](docs/design.md) 四处插入：

① `### utils/shareId.js（分享ID）` 小节之后插入：

````markdown
### utils/entry.js（入口场景）

```js
// 识别小程序入口来源: 分享卡片进入 / 主动打开（预留外部广告引流扩展）
// getEntryInfo(): 冷启动 wx.getLaunchOptionsSync() 为主，热启动被卡片拉起时
//   wx.getEnterOptionsSync() 兜底（enterOptions 的 query 含 share_id 时优先采用）
//   → { scene, query }
// classifyEntry(entry): 纯函数归类 —— query.share_id 存在 → 'share_card'；否则 'manual_open'
//   （预留: ad_traffic 外部广告/引流，后续按 scene/query 特征扩展）
// 主动打开（manual_open）暂不上报，字段已在新表预留
```
````

② `### utils/reporter.js` 小节整体替换为：

````markdown
### utils/reporter.js

```js
function report(userId, videoId, action) {
  // login 与视频无关，videoId 传 null；userId 可为空（visitorId 模式），所有行为均上报
  // visitorId 由 api.js 自动携带，无需手动传
  api.call('POST', '/api/log/action', { userId, videoId: videoId || 0, action })
}
// reportShare({ userId, videoId, shareId, entrySource })
//   → POST /api/log/share 写 t_share_log（分享计数另走 action=share 双上报）
// reportShareClick({ userId, videoId, shareId, shareUser, shareVisitor, entrySource, scene })
//   → POST /api/log/share-click 写 t_share_click_log
//   （videoId/shareUser/shareVisitor 为卡片（分享者）侧数据，解析失败分别为 0/0/''）
// 均静默失败（catch 忽略），上报不阻塞 UI
```
````

③ `### 页面 & 组件` 表格中 `components/action-bar` 行替换为：

```markdown
| `components/action-bar` | 分享按钮（`button open-type="share"` 调起微信分享面板，触发页面 onShareAppMessage；tap 回调上报分享计数）+ 计数展示 |
```

④ `### 核心交互的 API 调用映射` 表格末尾追加两行：

```markdown
| 分享 | 按钮 tap → `reporter.report(userId, videoId, 'share')`（计数）；页面 `onShareAppMessage` 生成 share_id → `reporter.reportShare(...)` 写分享表 → 卡片 `{title: '<标题>｜已播放 N 次', path: '/pages/index/index?share_id=...', imageUrl: coverUrl}` |
| 点击分享卡片进入 | 首页 onLoad 识别入口（query 含 share_id）→ 登录状态机就绪后：parseShareId 严格校验 → `reporter.reportShareClick(...)` → `GET /api/video/info?videoId=` 卡片视频置首（失败忽略）→ `GET /api/video/recommend?shareId=` 列表追加其后 |
```

- [ ] **Step 5: 「核心数据流」章节新增分享/卡片点击数据流**

在 [design.md](docs/design.md) 的 `7. 热门候选池` 小节之后追加：

```markdown
8. 分享与点击卡片进入
   分享: 用户点击分享按钮 → 微信分享面板（button open-type="share"）
     → 页面 onShareAppMessage 生成 share_id（当前用户身份 + 视频ID + 时间戳）
     → 上报: action=share → t_video_action_log（计数聚合）+ POST /api/log/share → t_share_log
     → 卡片下发: path=/pages/index/index?share_id=...，标题拼接播放次数，封面为视频封面

   点击卡片进入: 好友点击分享卡片 → 小程序启动（scene=1007/1008/1044，query 含 share_id）
     → 首页识别卡片进入，暂不加载推荐 → app.js 登录状态机（缓存恢复/wx.login/visitorId 兜底/拦截）
     → 身份就绪（onLoginReady）→ parseShareId 严格校验（仅前端格式校验，防坏数据不防伪造；
        解析出的是分享者数据，与当前用户身份严格区分）
     → POST /api/log/share-click → t_share_click_log（卡片 video_id，解析失败为 0）
     → GET /api/video/info?videoId= 卡片视频置首（失败/下架忽略）→ 补报曝光
     → GET /api/video/recommend?shareId=...（备用参数）列表追加其后 → 正常刷流
     → 卡片视频再次分享与正常分享逻辑一致（当前点击者身份 + 卡片视频ID 生成新 share_id）
```

- [ ] **Step 6: Commit**

```bash
git add docs/design.md
git commit -m "docs: design.md 同步分享与点击卡片进入方案（两新表 + 新端点 + info 接口 + 小程序流程）

Co-Authored-By: Claude <noreply@anthropic.com>"
```

---

### Task 9: 人工确认 + 提交合并

**Files:** 无新改动（仅合并 Task 1~8 提交）

- [ ] **Step 1: 确认未推送**

Run: `git status -sb`
Expected: `main...origin/main [ahead N]`（仅本地领先，无推送发生）。若已推送，停止并征询用户。

- [ ] **Step 2: 合并本任务全部提交为一个**

```bash
git reset --soft $(cat /tmp/share-card-base)
git commit -m "feat: 小程序分享与点击卡片进入完整链路（分享/点击表 + 上报端点 + info 接口 + 卡片进入流程 + design.md 同步）

Co-Authored-By: Claude <noreply@anthropic.com>"
```

- [ ] **Step 3: 复核最终状态**

Run: `git log --oneline -2 && git status -sb`
Expected: 顶部为本任务单个 feat 提交；工作区干净（临时验证脚本在 /tmp，不入库）。
