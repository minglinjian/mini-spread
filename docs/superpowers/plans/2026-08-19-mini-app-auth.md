# 小程序端接口鉴权 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 小程序端接口加鉴权：user-service 签发 JWT（user 7 天 / visitor 24 小时双 token），recommend-service 拦截鉴权，log-service 仅解析 token 取身份入库，小程序端改造为「只存 token」凭证模型。

**Architecture:** JWT 无状态方案。user-service 登录端点一次请求内部决策（code 有效 → user token；否则回落 visitor token），recommend-service 用共享密钥本地验签（零跨服务调用），log-service 不验签仅 Base64+Jackson 解析 payload 取身份。小程序端 Storage 只存 token，身份按需解码；401 驱动静默重登 + 每次打开登录次数硬限额。

**Tech Stack:** Java 8 + Spring Boot 2.7.18、jjwt 0.12.5（与 admin-service 同版本）、MyBatis-Plus、Redis、微信小程序原生（无 npm 构建）。

**Spec:** [docs/superpowers/specs/2026-08-19-mini-app-auth-design.md](../specs/2026-08-19-mini-app-auth-design.md) —— 计划从 spec 展开，执行者两份都要读。

## Global Constraints

- **Java 8 + Spring Boot 2.7.18**：只能用 `javax.*`（非 `jakarta.*`），不可用 var/records/text blocks。
- **全仓库无自动化测试**（CLAUDE.md 明确：新增测试属新实践须先确认）——本计划**不写任何测试**，验证全部手工（curl / redis-cli / mysql / 微信开发者工具）。
- **禁止读取/修改 `.env`**；只允许改 `.env.example`（改后提示用户自行同步）。
- 注释、文档、commit message 全中文；commit 遵循 conventional commits。
- 本地联调用 `SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run` 直跑（本机 MySQL/Redis 为 Homebrew 服务：`mysql -h127.0.0.1 -uroot -proot`、`redis-cli`）。
- 本地验证推荐接口需 shell 导出 `MINI_SPREAD_RECOMMEND_VALID_CATES`（如 `travel`）与 `WECHAT_SECRET`（登录 user 模式需要，无 secret 时微信调用失败 → 回落 visitor token，属预期行为）。
- **提交纪律**：每个任务完成后 commit；全部任务完成后（Task 8）将本特性的多个提交合并为一个（`git reset --soft`，合并前确认未推送）。
- 推荐接口 `page` 参数不参与分页切片——本次改动**不得**删除或改动 `page`/`shareId` 参数语义。
- JWT 响应体统一 envelope `{code, data}`；鉴权失败 HTTP 401 body `{code:401, message}`；业务错误 HTTP 200 + 非 200 code 不变。

---

### Task 1: user-service 签发 JWT（user/visitor 双 token）

**Files:**
- Modify: `backend/user-service/pom.xml`
- Create: `backend/user-service/src/main/java/com/minispread/user/config/AuthProperties.java`
- Create: `backend/user-service/src/main/java/com/minispread/user/config/JwtUtil.java`
- Create: `backend/user-service/src/main/java/com/minispread/user/exception/TokenIssueException.java`
- Modify: `backend/user-service/src/main/java/com/minispread/user/dto/LoginResponse.java`
- Modify: `backend/user-service/src/main/java/com/minispread/user/service/UserService.java`
- Modify: `backend/user-service/src/main/java/com/minispread/user/service/impl/UserServiceImpl.java`
- Modify: `backend/user-service/src/main/java/com/minispread/user/controller/UserController.java`
- Modify: `backend/user-service/src/main/resources/application-dev.yml`、`application-prod.yml`
- Modify: `.env.example`

**Interfaces:**
- Consumes: `WechatService.getOpenId(String code)` 抛 `WechatApiException`（现有）；`UserMapper`（现有）。
- Produces（Task 2/3 依赖）:
  - JWT claims：`sub`（user=userId 十进制字符串；visitor=visitorId）、`type`（`"user"`/`"visitor"`）、`exp`（签发 + TTL）。
  - `POST /api/user/login` 响应：user 模式 `{code:200, data:{token, isNew}}`；visitor 模式 `{code:200, data:{token}}`；双失败 HTTP 401 `{code:401, message}`。

- [ ] **Step 1: pom.xml 加 jjwt 0.12.5 依赖**（照抄 admin-service 的三个 artifact 块）

在 `<!-- Lombok -->` 依赖块之后插入：

```xml
        <!-- JWT -->
        <dependency>
            <groupId>io.jsonwebtoken</groupId>
            <artifactId>jjwt-api</artifactId>
            <version>0.12.5</version>
        </dependency>
        <dependency>
            <groupId>io.jsonwebtoken</groupId>
            <artifactId>jjwt-impl</artifactId>
            <version>0.12.5</version>
            <scope>runtime</scope>
        </dependency>
        <dependency>
            <groupId>io.jsonwebtoken</groupId>
            <artifactId>jjwt-jackson</artifactId>
            <version>0.12.5</version>
            <scope>runtime</scope>
        </dependency>
```

- [ ] **Step 2: 新建 `AuthProperties.java`**（风格照抄 `WechatProperties`：`@Data @Component @ConfigurationProperties`）

```java
package com.minispread.user.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 小程序端 JWT 鉴权配置
 * secret 生产必须通过环境变量提供，严禁写入代码仓库
 */
@Data
@Component
@ConfigurationProperties(prefix = "mini-spread.auth")
public class AuthProperties {

    /** 签发/校验共享密钥（user-service 签发、recommend-service 校验；与 admin 的 JWT_SECRET 相互独立） */
    private String secret;

    /** user token 有效期（秒，默认 7 天） */
    private long userTokenTtlSeconds = 604800;

    /** visitor token 有效期（秒，默认 24 小时） */
    private long visitorTokenTtlSeconds = 86400;

    /** 后端生成的 visitorId 长度（BASE62 字符数，默认 12） */
    private int visitorIdLength = 12;
}
```

- [ ] **Step 3: 新建 `JwtUtil.java`**（签发侧，API 风格照抄 admin 的 `JwtUtil`）

```java
package com.minispread.user.config;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 签发工具（user-service 只签发不校验）
 * claims: sub=身份主体（user=userId 十进制字符串 / visitor=visitorId）、type=user|visitor、exp=签发+TTL
 */
@Component
@RequiredArgsConstructor
public class JwtUtil {

    /** token 类型: 登录用户 */
    public static final String TYPE_USER = "user";

    /** token 类型: 匿名访客 */
    public static final String TYPE_VISITOR = "visitor";

    private final AuthProperties authProperties;

    private SecretKey getSigningKey() {
        return Keys.hmacShaKeyFor(authProperties.getSecret().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 签发 token（TTL 按类型差异化: user 7 天 / visitor 24 小时）
     */
    public String issueToken(String sub, String type) {
        long ttlSeconds = TYPE_USER.equals(type)
                ? authProperties.getUserTokenTtlSeconds()
                : authProperties.getVisitorTokenTtlSeconds();
        Date now = new Date();
        return Jwts.builder()
                .subject(sub)
                .claim("type", type)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + ttlSeconds * 1000))
                .signWith(getSigningKey())
                .compact();
    }
}
```

- [ ] **Step 4: 新建 `TokenIssueException.java`**（凭证签发失败的兜底异常，对应 spec「③ 双失败 401」）

```java
package com.minispread.user.exception;

/**
 * 凭证签发失败（user 与 visitor 均不可用时抛出）
 * Controller 捕获后返回 HTTP 401
 */
public class TokenIssueException extends RuntimeException {

    public TokenIssueException(String message) {
        super(message);
    }
}
```

- [ ] **Step 5: 改 `LoginResponse.java`**（删 openId，+token/isNew）

```java
package com.minispread.user.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 登录响应 — 只返回 token 与是否新用户
 * 身份与类型都在 token claims 中，客户端按需解码，响应不与 token 冗余
 */
@Data
@AllArgsConstructor
public class LoginResponse {

    /**
     * 登录凭证（JWT）：user token / visitor token
     */
    private String token;

    /**
     * 是否为新用户（仅 user 模式返回，visitor 模式为 null）
     */
    private Boolean isNew;
}
```

- [ ] **Step 6: 改 `UserService.java` 接口**（login → loginOrVisitor）

```java
package com.minispread.user.service;

import com.minispread.user.dto.LoginResponse;

/**
 * 用户服务接口
 */
public interface UserService {

    /**
     * 登录/注册（一次请求，服务端内部决策）:
     * ① code 非空 → 微信 jscode2session → user token（微信接口失败回落 visitor）
     * ② code 为空 → 生成新 visitorId → visitor token
     * ③ visitorId 生成失败 → 抛 TokenIssueException（Controller 返回 401）
     *
     * @param code 微信 login code（可为空）
     * @return LoginResponse (token, isNew)
     */
    LoginResponse loginOrVisitor(String code);
}
```

- [ ] **Step 7: 改 `UserServiceImpl.java`**（user 优先 / visitor 回落逻辑）

```java
package com.minispread.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.minispread.user.config.AuthProperties;
import com.minispread.user.config.JwtUtil;
import com.minispread.user.dto.LoginResponse;
import com.minispread.user.entity.User;
import com.minispread.user.exception.TokenIssueException;
import com.minispread.user.exception.WechatApiException;
import com.minispread.user.mapper.UserMapper;
import com.minispread.user.service.UserService;
import com.minispread.user.service.WechatService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;

/**
 * 用户服务实现
 * 一次请求内部决策: 微信登录优先，失败回落 visitor（见接口注释）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    /** BASE62 字符集（visitorId） */
    private static final String BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    /** 拒绝采样阈值: 256 = 4×62 + 8，字节 ≥ 248 丢弃以消除模偏差 */
    private static final int REJECT_THRESHOLD = 248;

    private final UserMapper userMapper;
    private final WechatService wechatService;
    private final JwtUtil jwtUtil;
    private final AuthProperties authProperties;

    @Override
    public LoginResponse loginOrVisitor(String code) {
        // ① 优先 user: code 非空 → 微信换 openId → 签发 user token
        if (code != null && !code.trim().isEmpty()) {
            try {
                return loginWithWechat(code);
            } catch (WechatApiException e) {
                // 微信接口失败（code 无效/超时等）→ 回落 visitor，不回传错误
                log.warn("微信登录失败，回落 visitor: {}", e.getMessage());
            }
        }

        // ② 回落 visitor: 生成新 visitorId（临时身份，每次注册换新）→ 签发 visitor token
        String visitorId = generateVisitorId();
        log.info("签发 visitor token: visitorId={}", visitorId);
        return new LoginResponse(jwtUtil.issueToken(visitorId, JwtUtil.TYPE_VISITOR), null);
    }

    /**
     * 微信登录: jscode2session 换真实 openId → 查库 → 新用户自动注册 → 签发 user token
     */
    private LoginResponse loginWithWechat(String code) {
        String openId = wechatService.getOpenId(code);
        log.info("用户登录: openId={}", openId);

        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(User::getOpenId, openId);
        User user = userMapper.selectOne(wrapper);

        boolean isNew = false;
        if (user == null) {
            user = new User();
            user.setOpenId(openId);
            userMapper.insert(user);
            isNew = true;
            log.info("新用户注册成功: userId={}, openId={}", user.getId(), openId);
        }

        String token = jwtUtil.issueToken(String.valueOf(user.getId()), JwtUtil.TYPE_USER);
        log.info("签发 user token: userId={}, isNew={}", user.getId(), isNew);
        return new LoginResponse(token, isNew);
    }

    /**
     * 生成 visitorId（SecureRandom + 拒绝采样，BASE62 长度可配）
     */
    private String generateVisitorId() {
        int length = authProperties.getVisitorIdLength();
        if (length <= 0) {
            throw new TokenIssueException("visitorId 长度配置非法: " + length);
        }
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder(length);
        while (sb.length() < length) {
            int b = random.nextInt(256);
            if (b < REJECT_THRESHOLD) {
                sb.append(BASE62.charAt(b % 62));
            }
        }
        return sb.toString();
    }
}
```

- [ ] **Step 8: 改 `UserController.java`**（登录端点：捕获 TokenIssueException → 401）

```java
package com.minispread.user.controller;

import com.minispread.user.dto.LoginRequest;
import com.minispread.user.dto.LoginResponse;
import com.minispread.user.exception.TokenIssueException;
import com.minispread.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * 用户接口
 * POST /api/user/login — 登录/注册（一次请求: user 优先，失败回落 visitor）
 */
@Slf4j
@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    /**
     * 用户登录/注册（免鉴权）
     * code 为空 → visitor 模式；code 无效 → 服务端回落 visitor；双失败 → 401
     */
    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody LoginRequest request) {
        try {
            LoginResponse data = userService.loginOrVisitor(request.getCode());

            Map<String, Object> result = new HashMap<>();
            result.put("code", 200);
            result.put("data", data);
            return ResponseEntity.ok(result);
        } catch (TokenIssueException e) {
            // 凭证签发失败（微信不可用且 visitorId 生成失败）
            log.error("凭证签发失败: {}", e.getMessage());
            Map<String, Object> result = new HashMap<>();
            result.put("code", 401);
            result.put("message", e.getMessage());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(result);
        }
    }
}
```

> 注意：原 `error(...)` 私有方法与 `WechatApiException` 捕获**全部删除**——微信失败不再作为业务错误返回（已回落 visitor）。

- [ ] **Step 9: yml 加 `mini-spread.auth` 配置**

`application-dev.yml`（`mybatis-plus:` 块之前插入）：

```yaml
# 小程序端 JWT 鉴权（dev 默认值仅本地用；prod 强制环境变量）
mini-spread:
  auth:
    secret: ${MINI_SPREAD_AUTH_SECRET:mini-spread-auth-dev-secret-0123456789abcdef}
    user-token-ttl-seconds: 604800      # user token 7 天
    visitor-token-ttl-seconds: 86400    # visitor token 24 小时
    visitor-id-length: 12               # 后端生成 visitorId 长度（BASE62）
```

`application-prod.yml`（同样位置）：

```yaml
# 小程序端 JWT 鉴权（secret 强制环境变量，无默认值）
mini-spread:
  auth:
    secret: ${MINI_SPREAD_AUTH_SECRET}
    user-token-ttl-seconds: 604800      # user token 7 天
    visitor-token-ttl-seconds: 86400    # visitor token 24 小时
    visitor-id-length: 12               # 后端生成 visitorId 长度（BASE62）
```

- [ ] **Step 10: `.env.example` 加 `MINI_SPREAD_AUTH_SECRET`**（在 `# ============ 管理后台认证 ============` 块之后）

```bash
# ============ 小程序端 JWT 鉴权 ============
# user-service 签发 + recommend-service 校验共用
# 与上面的 JWT_SECRET（管理端）使用不同的随机值
MINI_SPREAD_AUTH_SECRET=change_me_mini_spread_auth_secret
```

> 改完**提示用户**自行同步 `.env`（本计划禁止直接改 `.env`）。

- [ ] **Step 11: 编译验证**

Run: `cd backend/user-service && mvn -s settings.xml compile -q`
Expected: BUILD SUCCESS

- [ ] **Step 12: 手工验证**（Homebrew MySQL 已启动前提下）

```bash
cd backend/user-service
WECHAT_SECRET=<你的secret> SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
# 另开终端:
# ① visitor 模式（空 body）→ 应返回 {token}
curl -s -X POST http://localhost:8081/api/user/login -H 'Content-Type: application/json' -d '{}'
# ② 无效 code → 同样返回 visitor token（回落，不是报错）
curl -s -X POST http://localhost:8081/api/user/login -H 'Content-Type: application/json' -d '{"code":"bad"}'
# ③ 有效 code（微信开发者工具拿）→ user token + isNew
curl -s -X POST http://localhost:8081/api/user/login -H 'Content-Type: application/json' -d '{"code":"<真code>"}'
```

解码验证 claims（`jwt.io` 或 base64 解码 payload）：visitor token 的 `sub` 为 BASE62 12 位串、`type=visitor`、`exp-iat=86400`；user token 的 `sub` 为 userId、`type=user`、`exp-iat=604800`。

- [ ] **Step 13: Commit**

```bash
git add backend/user-service .env.example
git commit -m "feat: user-service 签发 JWT（user/visitor 双 token，登录一次请求内部决策）"
```

---

### Task 2: recommend-service 鉴权拦截（/api/video/** 需 token）

**Files:**
- Modify: `backend/video-recommend-service/pom.xml`
- Create: `backend/video-recommend-service/src/main/java/com/minispread/recommend/config/AuthProperties.java`
- Create: `backend/video-recommend-service/src/main/java/com/minispread/recommend/config/AuthIdentity.java`
- Create: `backend/video-recommend-service/src/main/java/com/minispread/recommend/config/JwtUtil.java`
- Create: `backend/video-recommend-service/src/main/java/com/minispread/recommend/config/AuthInterceptor.java`
- Create: `backend/video-recommend-service/src/main/java/com/minispread/recommend/config/WebMvcConfig.java`
- Modify: `backend/video-recommend-service/src/main/java/com/minispread/recommend/controller/RecommendController.java`
- Modify: `backend/video-recommend-service/src/main/resources/application-dev.yml`、`application-prod.yml`

**Interfaces:**
- Consumes: Task 1 签发的 JWT（`sub`/`type`/`exp` claims，HS256，共享密钥）。
- Produces:
  - 拦截器向 request 注入 attribute：`authType`（String）、`authUserId`（Long，visitor 模式为 null）、`authVisitorId`（String，user 模式为 null）。
  - `GET /api/video/recommend` 参数变化：**删除** `userId`、`visitorId`；保留 `page`/`size`/`shareId`（`shareId` 语义不变：仅回显）。
  - `RecommendServiceImpl.getRecommend(Long userId, int page, int size, String visitorId, String shareId)` **签名不变**（身份值来源改为 token）。

- [ ] **Step 1: pom.xml 加 jjwt 依赖**（与 Task 1 Step 1 相同的三个 artifact 块，插到 `<!-- Lombok -->` 块之后）

- [ ] **Step 2: 新建 `AuthProperties.java`**（只含 secret）

```java
package com.minispread.recommend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 小程序端 JWT 鉴权配置（校验侧，只需共享密钥）
 */
@Data
@Component
@ConfigurationProperties(prefix = "mini-spread.auth")
public class AuthProperties {

    /** 验签共享密钥（与 user-service 一致；与 admin 的 JWT_SECRET 相互独立） */
    private String secret;
}
```

- [ ] **Step 3: 新建 `AuthIdentity.java`**（解析结果载体）

```java
package com.minispread.recommend.config;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 解析后的请求身份（来自 JWT claims）
 * user 模式: type=user、userId 有值、visitorId 为 null
 * visitor 模式: type=visitor、visitorId 有值、userId 为 null
 */
@Data
@AllArgsConstructor
public class AuthIdentity {

    private String type;

    private Long userId;

    private String visitorId;
}
```

- [ ] **Step 4: 新建 `JwtUtil.java`**（校验侧：验签 + 解析，失败返回 null）

```java
package com.minispread.recommend.config;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;

/**
 * JWT 校验工具（recommend-service 只校验不签发）
 * 验签 + 过期检查交给 jjwt；任何失败（验签/过期/格式/type 非法/sub 非法）→ 返回 null
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtUtil {

    private final AuthProperties authProperties;

    private SecretKey getSigningKey() {
        return Keys.hmacShaKeyFor(authProperties.getSecret().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 验签并解析 token → AuthIdentity；失败返回 null
     */
    public AuthIdentity parse(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(getSigningKey())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String type = claims.get("type", String.class);
            String sub = claims.getSubject();

            if ("user".equals(type)) {
                Long userId = Long.parseLong(sub);
                if (userId == null || userId <= 0) {
                    return null;
                }
                return new AuthIdentity(type, userId, null);
            }
            if ("visitor".equals(type)) {
                if (sub == null || sub.isEmpty()) {
                    return null;
                }
                return new AuthIdentity(type, null, sub);
            }
            return null; // type 非法
        } catch (JwtException | IllegalArgumentException e) {
            // 验签失败 / 过期 / 格式错误 / sub 非数字 统一在此兜住
            log.warn("Token 校验失败: {}", e.getMessage());
            return null;
        }
    }
}
```

- [ ] **Step 5: 新建 `AuthInterceptor.java`**（风格照抄 admin 的 `JwtAuthInterceptor`）

```java
package com.minispread.recommend.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * 小程序端鉴权拦截器（拦截 /api/video/**）
 * 校验 Authorization: Bearer <token>，解析身份注入 request attribute
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    /** request attribute: 身份类型 user|visitor */
    public static final String ATTR_TYPE = "authType";

    /** request attribute: userId（visitor 模式为 null） */
    public static final String ATTR_USER_ID = "authUserId";

    /** request attribute: visitorId（user 模式为 null） */
    public static final String ATTR_VISITOR_ID = "authVisitorId";

    private final JwtUtil jwtUtil;

    @Override
    public boolean preHandle(HttpServletRequest request,
                             HttpServletResponse response,
                             Object handler) throws Exception {
        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            log.warn("缺少或无效的 Authorization header: {}", request.getRequestURI());
            return reject(response, "未登录或Token缺失");
        }

        AuthIdentity identity = jwtUtil.parse(authHeader.substring(7));
        if (identity == null) {
            log.warn("Token 校验失败: {}", request.getRequestURI());
            return reject(response, "Token无效或已过期");
        }

        request.setAttribute(ATTR_TYPE, identity.getType());
        request.setAttribute(ATTR_USER_ID, identity.getUserId());
        request.setAttribute(ATTR_VISITOR_ID, identity.getVisitorId());
        return true;
    }

    /** 401 响应（与 admin 端一致: HTTP 401 + JSON body） */
    private boolean reject(HttpServletResponse response, String message) throws Exception {
        response.setContentType("application/json;charset=UTF-8");
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.getWriter().write("{\"code\":401,\"message\":\"" + message + "\"}");
        return false;
    }
}
```

- [ ] **Step 6: 新建 `WebMvcConfig.java`**（注册拦截器；不需要 CORS——小程序请求无跨域，admin 的 CORS 配置不照搬）

```java
package com.minispread.recommend.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置: 小程序端鉴权拦截器，拦截全部 /api/video/**
 */
@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/video/**");
    }
}
```

- [ ] **Step 7: 改 `RecommendController.java`**（删 userId/visitorId 参数，身份从 attribute 取；`info` 端点无参数变化但已被拦截器保护）

```java
package com.minispread.recommend.controller;

import com.minispread.recommend.config.AuthInterceptor;
import com.minispread.recommend.dto.VideoVO;
import com.minispread.recommend.service.RecommendService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;

/**
 * 视频推荐接口（全部需鉴权，见 AuthInterceptor）
 *
 * GET /api/video/recommend — 个性化推荐视频流
 */
@RestController
@RequestMapping("/api/video")
@RequiredArgsConstructor
public class RecommendController {

    private final RecommendService recommendService;

    /**
     * 获取个性化推荐视频列表
     * GET /api/video/recommend?page=1&size=4&shareId=xxx
     *
     * 身份由 AuthInterceptor 从 token 解析注入（userId/visitorId 不再是请求参数）
     * page 不参与分页切片（feed 语义靠 exposure/history 去重），仅回显并记录会话请求次数
     * shareId 可选（分享归因备用）: 仅记录与回显，不参与任何召回/过滤逻辑
     */
    @GetMapping("/recommend")
    public ResponseEntity<Map<String, Object>> recommend(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "4") int size,
            @RequestParam(required = false) String shareId,
            HttpServletRequest request) {

        // 身份来自 token（AuthInterceptor 注入），请求参数中的明文身份已不存在
        Long userId = (Long) request.getAttribute(AuthInterceptor.ATTR_USER_ID);
        String visitorId = (String) request.getAttribute(AuthInterceptor.ATTR_VISITOR_ID);

        Map<String, Object> data = recommendService.getRecommend(userId, page, size, visitorId, shareId);

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", data);
        return ResponseEntity.ok(result);
    }

    /**
     * 按 video_id 获取单个视频信息（与推荐列表数据一致）
     * GET /api/video/info?videoId=1
     * （需有效 token——visitor 可访问；业务逻辑不变）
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
}
```

> `RecommendService` / `RecommendServiceImpl` / `VideoCache` **无需改动**：`getRecommend(userId, page, size, visitorId, shareId)` 签名不变，userId 或 visitorId 为 null 的降级逻辑（`buildHistory` 的判空、`addSeenVideoIds` 的 user 优先）已按现状工作。

- [ ] **Step 8: yml 加 `mini-spread.auth.secret`**

`application-dev.yml`（`mini-spread:` 块内 `cdn-domain` 之前插入）：

```yaml
  auth:
    secret: ${MINI_SPREAD_AUTH_SECRET:mini-spread-auth-dev-secret-0123456789abcdef}  # 小程序 JWT 验签密钥（与 user-service 一致）
```

`application-prod.yml`（同样位置）：

```yaml
  auth:
    secret: ${MINI_SPREAD_AUTH_SECRET}  # 小程序 JWT 验签密钥（无默认值，强制环境变量）
```

- [ ] **Step 9: 编译验证**

Run: `cd backend/video-recommend-service && mvn -s settings.xml compile -q`
Expected: BUILD SUCCESS

- [ ] **Step 10: 手工验证**（user-service 仍在运行；shell 已导出 `MINI_SPREAD_RECOMMEND_VALID_CATES`）

```bash
cd backend/video-recommend-service
MINI_SPREAD_RECOMMEND_VALID_CATES=<你的cate> SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
# 另开终端:
# ① 无 token → 401
curl -s http://localhost:8083/api/video/recommend?page=1
# ② 无 token 调 info → 401
curl -s "http://localhost:8083/api/video/info?videoId=1"
# ③ 用 Task 1 拿到的 user token → 200 且列表正常
curl -s -H "Authorization: Bearer <userToken>" "http://localhost:8083/api/video/recommend?page=1&size=4"
# ④ 篡改 token（改 payload 任一字符）→ 401
# ⑤ visitor token → 200
```

验证去重 key 一致性：

```bash
redis-cli ZRANGE "user:history:<userId>" 0 -1   # user token 请求后应写入下发记录
redis-cli ZRANGE "visitor:history:<visitorId>" 0 -1  # visitor token 请求后应写入
```

- [ ] **Step 11: Commit**

```bash
git add backend/video-recommend-service
git commit -m "feat: recommend-service 加鉴权拦截器（/api/video/** 需 token，身份参数删除）"
```

---

### Task 3: log-service 解析 token 取身份（不验签不验过期）

**Files:**
- Create: `backend/log-service/src/main/java/com/minispread/log/util/ParsedIdentity.java`
- Create: `backend/log-service/src/main/java/com/minispread/log/util/TokenPayloadParser.java`
- Modify: `backend/log-service/src/main/java/com/minispread/log/dto/ActionRequest.java`
- Modify: `backend/log-service/src/main/java/com/minispread/log/dto/ShareLogRequest.java`
- Modify: `backend/log-service/src/main/java/com/minispread/log/dto/ShareClickLogRequest.java`
- Modify: `backend/log-service/src/main/java/com/minispread/log/controller/LogController.java`
- Modify: `backend/log-service/src/main/java/com/minispread/log/service/LogService.java`
- Modify: `backend/log-service/src/main/java/com/minispread/log/service/impl/LogServiceImpl.java`

**Interfaces:**
- Consumes: Task 1 签发的 JWT（**只解析不验签**，token 过期也照常解析）。
- Produces:
  - `TokenPayloadParser.parse(String authHeader)` → `ParsedIdentity`（已映射为写库字段）或 null。
  - log 三端点：body 删除 `userId`/`visitorId`；写库身份来自 token 解析；解析失败不入库 + `log.warn`（HTTP 仍 200）。
  - **无 pom / yml 变更**（Base64+Jackson 均已有）。

- [ ] **Step 1: 新建 `ParsedIdentity.java`**（解析结果，已映射为写库形态）

```java
package com.minispread.log.util;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 从 token payload 解析出的身份（已映射为日志表写库形态）
 * user 模式: userId=sub、visitorId=''（user 没有 visitorId）
 * visitor 模式: userId=0、visitorId=sub
 */
@Data
@AllArgsConstructor
public class ParsedIdentity {

    private Long userId;

    private String visitorId;
}
```

- [ ] **Step 2: 新建 `TokenPayloadParser.java`**（Base64+Jackson，无 jjwt）

```java
package com.minispread.log.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 上报 token 解析器（不验签、不验过期 —— 上报路径不设防，spec 明确接受此风险）
 * 仅解析 Authorization Bearer token 的 payload 取 sub/type，映射为写库身份
 * token 缺失/解析失败 → 返回 null（调用方不入库 + 告警）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TokenPayloadParser {

    private final ObjectMapper objectMapper;

    /**
     * 解析 Authorization header → ParsedIdentity；失败返回 null
     */
    public ParsedIdentity parse(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return null;
        }
        return parseToken(authHeader.substring(7));
    }

    private ParsedIdentity parseToken(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) {
                return null;
            }
            // 只解 payload 段（第 2 段），不验签
            JsonNode payload = objectMapper.readTree(base64UrlDecode(parts[1]));

            String sub = payload.path("sub").asText(null);
            String type = payload.path("type").asText(null);

            if ("user".equals(type)) {
                Long userId = Long.parseLong(sub);
                if (userId == null || userId <= 0) {
                    return null;
                }
                return new ParsedIdentity(userId, "");
            }
            if ("visitor".equals(type)) {
                if (sub == null || sub.isEmpty()) {
                    return null;
                }
                return new ParsedIdentity(0L, sub);
            }
            return null; // type 非法
        } catch (Exception e) {
            // 非合法 base64url / 非 JSON / sub 非数字 统一在此兜住
            log.warn("上报 token payload 解析失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * base64url 解码为 UTF-8 字符串（JWT payload 无 padding，先补齐）
     */
    private String base64UrlDecode(String s) {
        String padded = s.replace('-', '+').replace('_', '/');
        while (padded.length() % 4 != 0) {
            padded += "=";
        }
        return new String(Base64.getUrlDecoder().decode(padded), StandardCharsets.UTF_8);
    }
}
```

- [ ] **Step 3: 改三个 DTO（删身份字段）**

`ActionRequest.java`（删除 `userId`、`visitorId` 字段，javadoc 同步更新）：

```java
package com.minispread.log.dto;

import lombok.Data;

/**
 * 行为日志上报请求
 * 身份不在 body 中: 由服务端从 Authorization token payload 解析
 */
@Data
public class ActionRequest {

    /**
     * 视频ID（login 时为 null 或 0）
     */
    private Long videoId;

    /**
     * 行为类型:
     * - login     → t_login_log
     * - exposure/play/click → t_video_action_log
     *   （share 已废弃无生产者，分享归因走 t_share_log，保留兼容历史数据）
     */
    private String action;
}
```

`ShareLogRequest.java`（删 `userId`、`visitorId`）：

```java
package com.minispread.log.dto;

import lombok.Data;

/**
 * 分享上报请求
 * 分享者身份不在 body 中: 由服务端从 Authorization token payload 解析
 */
@Data
public class ShareLogRequest {

    /** 被分享的视频ID */
    private Long videoId;

    /** 分享ID（share_id 协议串） */
    private String shareId;

    /** 业务入口归类（预留）: share_card/manual_open/ad_traffic */
    private String entrySource;

    /** 微信原始场景值（预留，现在分享时不传） */
    private Integer scene;
}
```

`ShareClickLogRequest.java`（删 `userId`、`visitorId`，**保留** shareUser/shareVisitor——卡片侧分享者数据是归因字段非身份字段）：

```java
package com.minispread.log.dto;

import lombok.Data;

/**
 * 点击分享卡片上报请求
 * 点击者身份不在 body 中: 由服务端从 Authorization token payload 解析
 */
@Data
public class ShareClickLogRequest {

    /** 卡片视频ID（解析失败为 0） */
    private Long videoId;

    /** 卡片携带的 share_id 原始串（解析失败也原样保留） */
    private String shareId;

    /** 分享者用户ID（share_id 解析出；flag=0 有值，flag=1 或解析失败为 0）——卡片侧数据 */
    private Long shareUser;

    /** 分享者访客ID（share_id 解析出；flag=1 有值，flag=0 或解析失败为空串）——卡片侧数据 */
    private String shareVisitor;

    /** 业务入口归类（预留）: share_card/manual_open/ad_traffic */
    private String entrySource;

    /** 微信原始场景值（1007 单聊/1008 群聊/1044 朋友圈等） */
    private Integer scene;
}
```

- [ ] **Step 4: 改 `LogService.java` 接口**（share 两个方法加身份参数）

```java
package com.minispread.log.service;

import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;

/**
 * 日志服务接口
 * 身份（userId/visitorId）由 Controller 从 token 解析后传入
 */
public interface LogService {

    /**
     * 处理行为日志（根据 action 类型路由到不同表）
     *
     * @param userId    用户ID（visitor 模式为 0）
     * @param videoId   视频ID（login 时可传 null）
     * @param action    行为类型
     * @param visitorId 访客ID（user 模式为空串）
     * @param ip        客户端IP（服务端从请求头解析）
     */
    void process(Long userId, Long videoId, String action, String visitorId, String ip);

    /**
     * 处理分享上报（写 t_share_log）; 分享次数不再统计
     *
     * @param userId    分享者用户ID（visitor 模式为 0，来自 token 解析）
     * @param visitorId 分享者访客ID（user 模式为空串，来自 token 解析）
     * @param request   分享请求（shareId 为空时忽略）
     * @param ip        客户端IP（服务端从请求头解析）
     */
    void processShare(Long userId, String visitorId, ShareLogRequest request, String ip);

    /**
     * 处理点击分享卡片上报（写 t_share_click_log）
     *
     * @param userId    点击者用户ID（visitor 模式为 0，来自 token 解析）
     * @param visitorId 点击者访客ID（user 模式为空串，来自 token 解析）
     * @param request   点击请求（shareId 为空时忽略）
     * @param ip        客户端IP（服务端从请求头解析）
     */
    void processShareClick(Long userId, String visitorId, ShareClickLogRequest request, String ip);
}
```

- [ ] **Step 5: 改 `LogServiceImpl.java`**（身份参数替换 `request.getUserId()/getVisitorId()`）

仅 `processShare` 与 `processShareClick` 变化，`process` 不变：

```java
    /**
     * 异步处理分享上报: 只写 t_share_log
     * 身份来自 token 解析（参数传入），shareId 为空 → 忽略（脏数据不入库）
     */
    @Override
    @Async
    public void processShare(Long userId, String visitorId, ShareLogRequest request, String ip) {
        if (request == null || isBlank(request.getShareId())) {
            log.warn("分享上报 shareId 为空, 忽略");
            return;
        }
        shareLogMapper.insert(new ShareLog(
                userId,
                visitorId,
                idOrZero(request.getVideoId()),
                request.getShareId(),
                strOrEmpty(request.getEntrySource()),
                request.getScene(),
                ip));
        log.debug("分享日志已写入: userId={}, videoId={}, shareId={}",
                userId, request.getVideoId(), request.getShareId());
    }

    /**
     * 异步处理点击分享卡片上报: 只写 t_share_click_log
     * 点击者身份来自 token 解析（参数传入）; shareUser/shareVisitor 为卡片侧分享者数据（归因字段）
     * shareId 为空 → 忽略（脏数据不入库）
     */
    @Override
    @Async
    public void processShareClick(Long userId, String visitorId, ShareClickLogRequest request, String ip) {
        if (request == null || isBlank(request.getShareId())) {
            log.warn("点击卡片上报 shareId 为空, 忽略");
            return;
        }
        shareClickLogMapper.insert(new ShareClickLog(
                userId,
                visitorId,
                idOrZero(request.getShareUser()),
                strOrEmpty(request.getShareVisitor()),
                idOrZero(request.getVideoId()),
                request.getShareId(),
                strOrEmpty(request.getEntrySource()),
                request.getScene(),
                ip));
        log.debug("点击卡片日志已写入: userId={}, videoId={}, shareId={}, scene={}",
                userId, request.getVideoId(), request.getShareId(), request.getScene());
    }
```

> 注意：`userId` 传入时已由 Parser 兜底（user 模式=sub 非 0；visitor 模式=0L），`idOrZero` 仅防 null。

- [ ] **Step 6: 改 `LogController.java`**（解析 token → 失败不入库 + warn → 成功带身份入库）

```java
package com.minispread.log.controller;

import com.minispread.log.dto.ActionRequest;
import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;
import com.minispread.log.service.LogService;
import com.minispread.log.util.ParsedIdentity;
import com.minispread.log.util.TokenPayloadParser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;

/**
 * 日志上报接口（不鉴权: 不验签不验过期，仅解析 token payload 取身份）
 *
 * POST /api/log/action — 行为日志上报（身份从 token 解析）
 * token 缺失/解析失败 → 不入库 + warn 告警（HTTP 仍 200）
 */
@RestController
@RequestMapping("/api/log")
@RequiredArgsConstructor
public class LogController {

    private final LogService logService;
    private final TokenPayloadParser tokenPayloadParser;

    /**
     * 上报分享（写 t_share_log）
     * POST /api/log/share
     */
    @PostMapping("/share")
    public ResponseEntity<Map<String, Object>> reportShare(@RequestBody ShareLogRequest request,
                                                           HttpServletRequest httpRequest) {
        String ip = resolveClientIp(httpRequest);

        // 不验签仅解析: 身份从 token payload 取；解析失败不入库
        ParsedIdentity identity = tokenPayloadParser.parse(httpRequest.getHeader("Authorization"));
        if (identity == null) {
            log.warn("分享上报 token 缺失或解析失败, 不入库: ip={}", ip);
        } else {
            logService.processShare(identity.getUserId(), identity.getVisitorId(), request, ip);
        }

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
        String ip = resolveClientIp(httpRequest);

        // 不验签仅解析: 点击者身份从 token payload 取；解析失败不入库
        ParsedIdentity identity = tokenPayloadParser.parse(httpRequest.getHeader("Authorization"));
        if (identity == null) {
            log.warn("点击卡片上报 token 缺失或解析失败, 不入库: ip={}", ip);
        } else {
            logService.processShareClick(identity.getUserId(), identity.getVisitorId(), request, ip);
        }

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", null);
        return ResponseEntity.ok(result);
    }

    /**
     * 上报行为日志
     * POST /api/log/action
     *
     * action 枚举:
     *   login    — 用户登录（仅 userId，与视频无关）
     *   exposure — 视频曝光
     *   play     — 视频播放
     *   click    — 点击
     */
    @PostMapping("/action")
    public ResponseEntity<Map<String, Object>> report(@RequestBody ActionRequest request,
                                                      HttpServletRequest httpRequest) {
        String ip = resolveClientIp(httpRequest);

        // 不验签仅解析: 身份从 token payload 取；解析失败不入库（含曝光 ZSet 也不写）
        ParsedIdentity identity = tokenPayloadParser.parse(httpRequest.getHeader("Authorization"));
        if (identity == null) {
            log.warn("action 上报 token 缺失或解析失败, 不入库: ip={}", ip);
        } else {
            logService.process(identity.getUserId(), request.getVideoId(), request.getAction(),
                    identity.getVisitorId(), ip);
        }

        Map<String, Object> result = new HashMap<>();
        result.put("code", 200);
        result.put("data", null);
        return ResponseEntity.ok(result);
    }

    /**
     * 解析客户端真实 IP
     * 优先级: X-Forwarded-For 第一个地址 → X-Real-IP → 直连地址
     * X-Forwarded-For 是链式头，如 "1.2.3.4, 10.0.0.2"，第一个是客户端真实地址
     */
    private String resolveClientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isEmpty()) {
            int comma = ip.indexOf(',');
            return comma > 0 ? ip.substring(0, comma).trim() : ip.trim();
        }

        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.isEmpty()) {
            return ip.trim();
        }

        return request.getRemoteAddr();
    }
}
```

- [ ] **Step 7: 编译验证**

Run: `cd backend/log-service && mvn -s settings.xml compile -q`
Expected: BUILD SUCCESS

- [ ] **Step 8: 手工验证**（log-service 启动后）

```bash
cd backend/log-service
SPRING_PROFILES_ACTIVE=dev mvn -s settings.xml spring-boot:run
# 另开终端:
# ① user token 上报 play → 200
curl -s -X POST http://localhost:8084/api/log/action \
  -H 'Content-Type: application/json' -H "Authorization: Bearer <userToken>" \
  -d '{"videoId":1,"action":"play"}'
# ② visitor token 上报 exposure → 200
curl -s -X POST http://localhost:8084/api/log/action \
  -H 'Content-Type: application/json' -H "Authorization: Bearer <visitorToken>" \
  -d '{"videoId":1,"action":"exposure"}'
# ③ 无 token → 仍 200（不入库），服务端日志出现 warn
curl -s -X POST http://localhost:8084/api/log/action \
  -H 'Content-Type: application/json' -d '{"videoId":1,"action":"play"}'
# ④ 坏 token（乱字符串）→ 仍 200 不入库
```

验证落库（Homebrew MySQL）：

```bash
mysql -h127.0.0.1 -uroot -proot mini_spread -e \
  "SELECT id,user_id,visitor_id,action FROM t_video_action_log ORDER BY id DESC LIMIT 3"
# ① 行: user_id=<userId>、visitor_id=''
# ② 行: user_id=0、visitor_id=<visitorId>
# ③④: 无新行
```

验证曝光 ZSet（② 应写入）：

```bash
redis-cli ZRANGE "visitor:exposure:<visitorId>" 0 -1
```

- [ ] **Step 9: Commit**

```bash
git add backend/log-service
git commit -m "feat: log-service 上报从 token 解析身份（不验签，解析失败不入库+告警）"
```

---

### Task 4: 小程序 token 基础设施（token.js + config.js + 删 visitor.js）

**Files:**
- Create: `frontends/wechat-app/utils/token.js`
- Delete: `frontends/wechat-app/utils/visitor.js`
- Modify: `frontends/wechat-app/config.js`

**Interfaces:**
- Consumes: 无（纯客户端模块）。
- Produces（Task 5/6/7 依赖）:
  - `saveToken(token)`、`clearToken()`、`getToken()`（返回 '' 表示无 token）、`decodeToken(token)` → `{sub, type}` 或 null、`getIdentity()` → 内存缓存版 `{sub, type}` 或 null。

- [ ] **Step 1: 新建 `utils/token.js`**

```js
/**
 * 登录凭证模块（只存 token —— 客户端唯一持久化身份状态）
 *
 * - Storage 只有一个 key: 'token'（JWT）；userId/visitorId 一律不持久化，
 *   按需从 token payload 解码（decodeToken，纯函数不验签，只读自己的 token）
 * - getIdentity(): 解码 + 内存缓存（token 变化时缓存失效），供 share_id 生成复用
 */
const STORAGE_KEY = 'token'

let cachedToken = null       // 内存缓存（Storage 读一次）
let cachedIdentity = null    // 解码结果缓存（token 变化时置 null）

/**
 * 保存 token（写 Storage + 刷新内存缓存；身份缓存失效）
 */
function saveToken(token) {
  cachedToken = token
  cachedIdentity = null
  wx.setStorageSync(STORAGE_KEY, token)
}

/**
 * 清除 token（Storage + 内存缓存）
 */
function clearToken() {
  cachedToken = null
  cachedIdentity = null
  wx.removeStorageSync(STORAGE_KEY)
}

/**
 * 读取当前 token；无 token 返回空串
 */
function getToken() {
  if (cachedToken === null) {
    cachedToken = wx.getStorageSync(STORAGE_KEY) || ''
  }
  return cachedToken
}

/**
 * base64url 解码为字符串（JWT payload 无 padding，先补齐；claims 均为 ASCII，无需 UTF-8 处理）
 */
function base64UrlDecode(s) {
  let str = s.replace(/-/g, '+').replace(/_/g, '/')
  while (str.length % 4 !== 0) {
    str += '='
  }
  const bytes = wx.base64ToArrayBuffer(str)
  const arr = new Uint8Array(bytes)
  let out = ''
  for (let i = 0; i < arr.length; i++) {
    out += String.fromCharCode(arr[i])
  }
  return out
}

/**
 * 解码 token payload → {sub, type}；解析失败返回 null（不抛异常）
 * 纯函数、不验签 —— 验签是服务端职责，客户端只读自己的 token
 */
function decodeToken(token) {
  if (!token || typeof token !== 'string') return null
  const parts = token.split('.')
  if (parts.length !== 3) return null
  try {
    const payload = JSON.parse(base64UrlDecode(parts[1]))
    const type = payload.type
    const sub = payload.sub
    if (type !== 'user' && type !== 'visitor') return null
    if (!sub) return null
    return { sub: sub, type: type }
  } catch (e) {
    return null
  }
}

/**
 * 解码当前 token 的身份（内存缓存；token 变化时 saveToken/clearToken 已使缓存失效）
 * @returns {{sub: string, type: 'user'|'visitor'}|null}
 */
function getIdentity() {
  if (cachedIdentity === null) {
    cachedIdentity = decodeToken(getToken())
  }
  return cachedIdentity
}

module.exports = { saveToken, clearToken, getToken, decodeToken, getIdentity }
```

- [ ] **Step 2: 改 `config.js`**（删 visitorIdLength、manualRetryLimit；加 maxLoginAttemptsPerSession；注释更新）

```js
/**
 * 后端服务地址配置
 *
 * baseUrl 统一为生产域名（Nginx 反向代理后不再区分端口）；
 * 本地联调需 hosts 指向 + 自签证书（见 CLAUDE.md「本地开发部署」）。
 *
 * 微信小程序需将 baseUrl 添加到后台 request 合法域名列表。
 */
module.exports = {
  // 统一入口（Nginx 反向代理后不再区分端口）
  // 必须用 https：nginx 80 端口 301 跳 https，POST 请求跟随后会被降级成 GET
  baseUrl: 'https://api.flowyflix.com',

  // wx.request 请求超时（毫秒）
  requestTimeout: 10000,

  // 启动自动流程获取凭证的轮数上限（每轮失败重试前重新 wx.login 取新 code）
  loginAttempts: 2,

  // 每次打开小程序的登录请求总硬上限（启动 + 401 重登 + 手动重试共用计数器；
  // 达到后本次打开永久拦截不再发登录请求，下次打开重置）
  maxLoginAttemptsPerSession: 5,

  // 推荐接口每页请求条数（feed 流分页 size）
  feedSize: 4,

  // share_id 版本号（0-f 单字符 hex；仅生成时使用，格式演进时递增；
  // 解析按 share_id 内 version 字段分发，旧版本持续支持，未知版本报错）
  shareIdVersion: 0
}
```

- [ ] **Step 3: 删除 `utils/visitor.js`**（visitorId 已移到后端生成）

```bash
rm frontends/wechat-app/utils/visitor.js
```

- [ ] **Step 4: 验证（微信开发者工具）**

打开 `frontends/wechat-app/`，确认：控制台无 require 报错（`config.js`/`token.js` 语法正常）；此时 visitor.js 仍被 api.js/index.js require（Task 6/7 才移除），开发者工具会报 require 失败属**预期**，本任务暂不打开页面运行，仅确认新文件本身无语法错误。

- [ ] **Step 5: Commit**

```bash
git add frontends/wechat-app/utils/token.js frontends/wechat-app/config.js
git rm frontends/wechat-app/utils/visitor.js
git commit -m "feat: 小程序新增 token 工具模块，删除 visitor.js（visitorId 改由后端生成）"
```

---

### Task 5: app.js 登录状态机改造（单次凭证请求 + 会话登录限额）

**Files:**
- Modify: `frontends/wechat-app/app.js`

**Interfaces:**
- Consumes: `utils/token.js` 的 `saveToken/clearToken/getToken/getIdentity`；`utils/reporter.js` 的 `report(videoId, action)`（Task 7 才改签名——**本任务内 `reporter.report(0, 'login')` 已是新签名**，依赖 Task 7 落地；执行顺序须保证 Task 7 在本任务之后完成）。
- Produces: `app.runLoginFlow(isManualRetry)`（api.js 401 处理调用，Task 6）；`globalData.loginBlocked/blockedPermanently`（页面拦截态，语义不变）。

- [ ] **Step 1: 重写 `app.js`**

```js
/**
 * 微信小程序入口
 *
 * 凭证状态机（每次打开走一遍，冷启动与 401 重登共用）:
 *   有 token       — 终态（缓存恢复或获取成功；不校验 exp，401 时再重登）
 *   BLOCKED        — 拦截态: 无 token，可手动重试（额度 = 会话剩余限额）
 *   BLOCKED_PERMANENT — 永久拦截态: 登录请求达到本次打开总限额，不再尝试（下次打开重置）
 *
 * 登录次数限额（每次打开硬上限）:
 *   _loginAttemptCount 随冷启动清零；每次发出登录请求 +1（成功后不清零，防
 *   「成功 → 马上 401 → 再重登」循环）；达到 maxLoginAttemptsPerSession 后
 *   不再发起任何登录请求，直接 BLOCKED_PERMANENT。
 *
 * 登录是一次请求: POST /api/user/login {code}，服务端内部决策签发
 * user token（code 有效）或 visitor token（code 无效/为空回落）。
 */
const config = require('./config')
const api = require('./utils/api')
const reporter = require('./utils/reporter')
const token = require('./utils/token')

App({
  globalData: {
    loginBlocked: false,       // 拦截态: 无 token
    blockedPermanently: false  // 永久拦截态: 会话登录限额耗尽（按钮置灰）
  },

  _loginAttemptCount: 0,  // 本次打开的登录请求总计数（冷启动清零）
  _loginRunning: false,   // 链路运行中标志（防按钮连点重入）

  onLaunch() {
    this.runLoginFlow(false)
  },

  /**
   * 统一登录链路（启动自动流程、拦截态手动重试、api.js 401 重登共用）
   * @param {boolean} isManualRetry 是否手动重试（拦截态「再试一次」）
   */
  async runLoginFlow(isManualRetry) {
    // 防重入: 链路运行中忽略再次触发（按钮连点/并发 401 由 api.js 防抖）
    if (this._loginRunning) return
    this._loginRunning = true
    try {
      // ① 查缓存 token: 命中直接恢复（跳过网络获取，不产生登录日志）→ 终态
      if (token.getToken()) {
        this._clearBlock()
        console.log('从缓存恢复 token')
        this._notifyPage('onLoginReady')
        return
      }

      // ② 单次请求获取凭证，最多 loginAttempts 轮（每轮重新 wx.login 取新 code）
      const maxRounds = config.loginAttempts || 2
      for (let round = 1; round <= maxRounds; round++) {
        try {
          await this.attemptLogin()
          return // 成功已在 attemptLogin 内 saveToken
        } catch (err) {
          console.warn('获取凭证失败 (' + round + '/' + maxRounds + '):', err)
        }
      }

      // ③ 全部失败且无 token → 拦截（限额判定在 blockForLogin 内）
      this.blockForLogin(isManualRetry)
    } catch (err) {
      // 兜底: 链路内同步异常（如 Storage 读写抛错）也进入拦截视图，不留白屏
      console.error('登录链路异常:', err)
      this.blockForLogin(isManualRetry)
    } finally {
      this._loginRunning = false
    }
  },

  /**
   * 拦截态「再试一次」: 重走完整登录链路（含缓存复查）
   * 会话限额耗尽 → 不再响应（按钮已置灰，此处为程序化防御）
   */
  retryLogin() {
    if (this.globalData.blockedPermanently) return
    if (this._loginAttemptCount >= (config.maxLoginAttemptsPerSession || 5)) return
    this.runLoginFlow(true)
  },

  /**
   * 无凭证拦截: 登录请求达到本次打开总限额 → 永久拦截（按钮置灰），否则可手动重试
   */
  blockForLogin(isManualRetry) {
    if (this._loginAttemptCount >= (config.maxLoginAttemptsPerSession || 5)) {
      this.globalData.loginBlocked = true
      this.globalData.blockedPermanently = true
      console.warn('登录请求达到本次打开限额，永久拦截')
      this._notifyPage('onLoginBlockedPermanently')
      return
    }

    this.globalData.blockedPermanently = false
    if (this.globalData.loginBlocked) return // 重复拦截: 页面状态已就绪，无需再通知

    this.globalData.loginBlocked = true
    console.warn('未获取到 token，进入拦截态')
    this._notifyPage('onLoginBlocked')
  },

  /**
   * 解除拦截态（缓存恢复 / 获取凭证成功共用）
   */
  _clearBlock() {
    this.globalData.loginBlocked = false
    this.globalData.blockedPermanently = false
  },

  /**
   * 通知当前页面（当前仅首页监听登录状态）
   */
  _notifyPage(method) {
    const pages = getCurrentPages()
    const page = pages[pages.length - 1]
    if (page && typeof page[method] === 'function') {
      page[method]()
    }
  },

  /**
   * 单次获取凭证: wx.login 拿 code → POST /api/user/login（一次请求，服务端决策 token 类型）
   * @returns {Promise} 成功 resolve（token 已存）
   */
  attemptLogin() {
    // 会话限额检查: 超限直接失败（BLOCKED_PERMANENT 判定在 blockForLogin）
    if (this._loginAttemptCount >= (config.maxLoginAttemptsPerSession || 5)) {
      return Promise.reject(new Error('登录请求达到本次打开上限'))
    }
    // 发出前计数（成功后不清零，防「成功 → 马上 401 → 再重登」循环绕过限额）
    this._loginAttemptCount++

    return new Promise((resolve, reject) => {
      wx.login({
        success: (res) => {
          const code = res.code || ''
          api.call('POST', '/api/user/login', { code: code })
            .then(data => {
              this.saveToken(data.token, data.isNew)
              resolve()
            })
            .catch(reject)
        },
        fail: (err) => {
          reject(new Error('wx.login 调用失败: ' + (err && err.errMsg)))
        }
      })
    })
  },

  /**
   * 获取凭证成功统一处理: 存 token + 上报 login（仅 user 模式）+ 解锁拦截态
   */
  saveToken(tokenStr, isNew) {
    token.saveToken(tokenStr)
    this._clearBlock()

    const identity = token.getIdentity()
    console.log('获取凭证成功: type=' + (identity ? identity.type : '未知') + ', isNew=' + isNew)

    // 上报登录日志（type=user 才上报，现行为保留: visitor 模式不产生登录日志；
    // 身份由服务端从 token 解析，客户端无需传）
    if (identity && identity.type === 'user') {
      reporter.report(0, 'login')
    }

    // 解锁拦截态页面
    this._notifyPage('onLoginReady')
  }
})
```

> 关键差异点（相对旧实现）：`attemptLogin` 只发**一次**请求（code 为空时服务端回落 visitor）；`saveToken` 取代 `saveUserId`；限额计数器只增不清（冷启动清零）；手动重试额度 = 会话剩余额度，`manualRetryLimit` 概念删除。

- [ ] **Step 2: 验证（微信开发者工具）**

打开项目确认无语法错误。本任务依赖 Task 7 的 `reporter.report(videoId, action)` 新签名，页面运行验证放到 Task 7 之后统一做。

- [ ] **Step 3: Commit**

```bash
git add frontends/wechat-app/app.js
git commit -m "feat: 小程序登录状态机改造（单次凭证请求 + 会话登录限额）"
```

---

### Task 6: api.js Authorization header + 401 静默重登重试

**Files:**
- Modify: `frontends/wechat-app/utils/api.js`

**Interfaces:**
- Consumes: `utils/token.js`（getToken/clearToken）；`app.runLoginFlow(false)`（getApp() 运行时取）。
- Produces: `call(method, path, data)` 签名不变；自动附 `Authorization`；不再自动附 visitorId；401 → 清 token → 重登 → 原请求重试一次（防抖共享重登 Promise；`/api/user/login` 自身 401 例外）。

- [ ] **Step 1: 重写 `utils/api.js`**

```js
/**
 * HTTP 请求封装
 * 所有请求统一走 Nginx 反向代理，不再区分服务端口
 *
 * 用法:
 *   api.call('POST', '/api/user/login', {code})
 *   api.call('GET', '/api/video/recommend?page=1&size=4')
 *   api.call('POST', '/api/log/action', {videoId, action})
 *
 * 鉴权:
 * - 自动附 Authorization: Bearer <token>（实时读 utils/token.js）
 * - 401 → 清 token → 走 app.runLoginFlow 静默重登（防抖: 并发 401 共享同一重登 Promise）
 *   → 重登成功（拿到新 token）后原请求自动重试一次；失败原样 reject
 * - /api/user/login 自身的 401 不触发自动重登（重试由状态机 loginAttempts 控制，避免重入）
 */
const config = require('../config')
const token = require('./token')

/** 并发 401 共享的重登 Promise（null = 无进行中的重登） */
let reloginPromise = null

/**
 * 静默重登（防抖）: 并发 401 复用同一个 Promise
 * @returns {Promise<boolean>} 重登后是否拿到了新 token
 */
function relogin() {
  if (!reloginPromise) {
    reloginPromise = new Promise((resolve) => {
      const app = getApp()
      if (!app || typeof app.runLoginFlow !== 'function') {
        resolve(false)
        return
      }
      // runLoginFlow 内部兜底永不 reject；以「是否拿到新 token」作为成功判定
      app.runLoginFlow(false).then(() => {
        resolve(!!token.getToken())
      })
    }).then(ok => {
      reloginPromise = null // 完成后释放，下一次 401 新建
      return ok
    })
  }
  return reloginPromise
}

/**
 * 通用请求方法
 * 自动携带 Authorization: Bearer <token>
 * @param {string} method  HTTP 方法: GET | POST | PUT
 * @param {string} path    接口路径（含 /api/ 前缀）
 * @param {object} data    请求参数
 * @returns {Promise}
 */
function call(method, path, data) {
  return new Promise((resolve, reject) => {
    const currentToken = token.getToken()

    const header = {
      'Content-Type': 'application/json'
    }
    if (currentToken) {
      header.Authorization = 'Bearer ' + currentToken
    }

    wx.request({
      url: config.baseUrl + path,
      method: method,
      data: method === 'GET' ? undefined : data,
      timeout: config.requestTimeout || 10000,
      header: header,
      success: (res) => {
        if (res.statusCode === 200 && res.data && res.data.code === 200) {
          resolve(res.data.data)
          return
        }

        // 401: 静默重登后原请求重试一次（登录接口自身除外）
        if (res.statusCode === 401 && path !== '/api/user/login') {
          token.clearToken()
          relogin().then(ok => {
            if (!ok) {
              console.error('401 重登失败:', path)
              reject(res.data)
              return
            }
            call(method, path, data).then(resolve).catch(reject)
          })
          return
        }

        console.error('API error:', path, res)
        reject(res.data)
      },
      fail: (err) => {
        console.error('Request failed:', path, err)
        reject(err)
      }
    })
  })
}

module.exports = { call }
```

> 关键点：`relogin()` 以「重登后 `token.getToken()` 非空」为成功判定（而非 runLoginFlow 是否完成）——会话限额耗尽时 runLoginFlow 会走 BLOCKED_PERMANENT 且无 token，此时返回 false 直接 reject，**不会**陷入「401 → 重登 → 重试 → 401」无限循环（重试请求无 token 时不再进入 relogin 分支——无 token 的请求不会带 Authorization，服务端返回 401 后重登又失败 → reject 终止）。

- [ ] **Step 2: 验证（微信开发者工具）**

确认无语法错误；完整 401 链路验证放 Task 7 之后的端到端验收。

- [ ] **Step 3: Commit**

```bash
git add frontends/wechat-app/utils/api.js
git commit -m "feat: api.js 自动附 Authorization + 401 静默重登重试（防抖共享重登）"
```

---

### Task 7: reporter/shareId/index 改造 + 小程序端端到端验收

**Files:**
- Modify: `frontends/wechat-app/utils/reporter.js`
- Modify: `frontends/wechat-app/utils/shareId.js`
- Modify: `frontends/wechat-app/pages/index/index.js`

**Interfaces:**
- Consumes: `utils/token.js` 的 `getIdentity()`（shareId 生成）；`api.call` 新行为（Task 6）。
- Produces:
  - `reporter.report(videoId, action)`、`reportShare({videoId, shareId, entrySource})`、`reportShareClick({videoId, shareId, shareUser, shareVisitor, entrySource, scene})`——**无 userId 参数**。
  - `shareIdUtil.generateShareId({videoId, ts?})`——**无 userId/visitorId 参数**，内部 getIdentity()。
  - index 页：无 `data.userId`、无身份参数拼接、无 visitor.js require。

- [ ] **Step 1: 改 `utils/reporter.js`**（去 userId 参数——身份由服务端从 Authorization token 解析）

```js
/**
 * 日志上报模块
 * 所有用户行为统一通过此模块上报到日志服务
 * 身份（userId/visitorId）由服务端从 Authorization token payload 解析，客户端不传
 *
 * POST /api/log/action 的 action 枚举:
 *   login    — 用户登录
 *   exposure — 视频曝光（swiper 切换到该视频）
 *   play     — 视频开始播放
 *   click    — 点击视频
 *
 * 分享归因独立端点（分享次数不再统计）:
 *   reportShare      — 写 t_share_log（分享表）
 *   reportShareClick — 写 t_share_click_log（点击卡片表）
 */
const api = require('./api')

/**
 * 上报用户行为日志
 * @param {number} videoId 视频ID（login 时传 0）
 * @param {string} action  行为类型
 */
function report(videoId, action) {
  api.call('POST', '/api/log/action', {
    videoId: videoId || 0,
    action: action
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

/**
 * 上报分享（只写 t_share_log；分享次数不再统计）
 * @param {object} params { videoId, shareId, entrySource }
 */
function reportShare({ videoId, shareId, entrySource }) {
  api.call('POST', '/api/log/share', {
    videoId: videoId || 0,
    shareId: shareId || '',
    entrySource: entrySource || ''
  }).catch(() => {
    // 静默失败，日志上报不阻塞 UI
  })
}

/**
 * 上报点击分享卡片（写 t_share_click_log）
 * @param {object} params { videoId, shareId, shareUser, shareVisitor, entrySource, scene }
 *   videoId/shareUser/shareVisitor 为卡片（分享者）侧数据，解析失败时分别为 0/0/''
 */
function reportShareClick({ videoId, shareId, shareUser, shareVisitor, entrySource, scene }) {
  api.call('POST', '/api/log/share-click', {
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

- [ ] **Step 2: 改 `utils/shareId.js`**（generateShareId 内部 getIdentity）

顶部 require 增加 token 模块（`const config = require('../config')` 之后）：

```js
const token = require('./token')
```

`generateShareId` 整体替换（`parseShareId` 及以下全部不变）：

```js
/**
 * 生成 share_id
 * @param {object} params  { videoId, ts? }
 *   身份从当前 token 解码（type=user → user_flag=0 + userId；type=visitor → user_flag=1 + visitorId）
 * @returns {string} 成功返回 share_id；失败返回 '' 并 console.error（不抛异常）
 */
function generateShareId({ videoId, ts } = {}) {
  // version（仅生成时使用 config.shareIdVersion，须 0-15 整数）
  const version = config.shareIdVersion
  if (!Number.isInteger(version) || version < 0 || version > 15) {
    console.error('生成 share_id 失败: config.shareIdVersion 非法:', version)
    return ''
  }

  // 身份段: 从当前 token 解码（只存 token，身份按需解码）
  const identity = token.getIdentity()
  let userFlag
  let userPart
  if (identity && identity.type === 'user') {
    userFlag = 0
    const userId = Number(identity.sub)
    if (!isValidId(userId)) {
      console.error('生成 share_id 失败: token 内 userId 非法:', identity.sub)
      return ''
    }
    userPart = userId.toString(16)
  } else if (identity && identity.type === 'visitor') {
    userFlag = 1
    if (!BASE62_RE.test(identity.sub)) {
      console.error('生成 share_id 失败: token 内 visitorId 非 BASE62 串:', identity.sub)
      return ''
    }
    userPart = identity.sub
  } else {
    console.error('生成 share_id 失败: 无有效身份（token 缺失或解码失败）')
    return ''
  }

  // 视频段
  if (!isValidId(videoId)) {
    console.error('生成 share_id 失败: videoId 非法:', videoId)
    return ''
  }
  const videoPart = videoId.toString(16)

  // 时间戳段（默认当前秒级时间戳）
  const tsValue = ts === undefined ? Math.floor(Date.now() / 1000) : ts
  if (!isValidTs(tsValue)) {
    console.error('生成 share_id 失败: ts 非 10 位十进制秒级时间戳:', tsValue)
    return ''
  }
  const tsPart = tsValue.toString(16)

  // 段长必须 1 位 hex 可表示（1-15）: id 已限 ≤ 2^53-1（hex ≤ 14 位），此处防御性兜底
  if (userPart.length > MAX_SEG_LEN || videoPart.length > MAX_SEG_LEN || tsPart.length > MAX_SEG_LEN) {
    console.error('生成 share_id 失败: 段长度超过 1 位 hex 上限(' + MAX_SEG_LEN + ')')
    return ''
  }

  // 拼接: version + user_flag + user_len + user + video_len + video + ts_len + ts
  return (
    version.toString(16) +
    userFlag.toString(16) +
    userPart.length.toString(16) +
    userPart +
    videoPart.length.toString(16) +
    videoPart +
    tsPart.length.toString(16) +
    tsPart
  )
}
```

> 同时更新 `generateShareId` 上方文件头注释（share_id 格式描述不变，身份来源改述）。

- [ ] **Step 3: 改 `pages/index/index.js`**（逐处替换，共 8 处）

**① 文件头注释与 require**（删 visitor require，加 token require）：

```js
const api = require('../../utils/api')
const reporter = require('../../utils/reporter')
const config = require('../../config')
const entryInfo = require('../../utils/entry')
const shareIdUtil = require('../../utils/shareId')
const token = require('../../utils/token')
const shareImage = require('../../utils/shareImage')
```

文件头注释同步改为：

```js
 * 凭证获取由 app.js 状态机负责（每次打开走一遍: 缓存恢复 / 单次请求 / 拦截 +
 * 手动重试），页面不参与: 无 token 进入拦截态；请求身份由 api.js 自动携带
 * Authorization，页面不传身份参数。
```

**② data 删 userId**：

```js
    /** 永久拦截态（会话登录限额耗尽，按钮置灰） */
    blockedPermanently: false,
```

**③ onLoad 就绪判定**（两处 `app.globalData.userId || wx.getStorageSync('visitorId')` 条件，onLoad 与 onShow 各一处）：

```js
      if (token.getToken()) {
        this.runCardEntryFlow()
      }
```

**④ 拦截态注释更新**（`onLoginBlocked` 上方的注释改为「无 token 时由 app 通知进入」）：

```js
  /**
   * app 通知: 进入无凭证拦截态（无 token）
   */
  onLoginBlocked() {
```

**⑤ buildRecommendUrl 删除身份拼接**：

```js
  /**
   * 拼推荐接口 URL（身份由 api.js 的 Authorization 携带，不再拼参数）
   * 卡片进入会话: 每次请求携带 share_id（备用参数，服务端仅记录回显）
   */
  buildRecommendUrl(page) {
    let url = '/api/video/recommend?page=' + page + '&size=' + this.data.size
    if (this._shareEntry && this._shareEntry.shareId) {
      url += '&shareId=' + this._shareEntry.shareId
    }
    return url
  },
```

**⑥ reporter 调用点去 userId 实参**（5 处）：

```js
    reporter.report(video.id, 'exposure')   // onSwiperChange
    reporter.report(videos[0].id, 'exposure')  // reportFirstVideoExposure
    reporter.report(videoId, 'play')        // onVideoPlay
    reporter.report(videoId, 'click')       // onVideoClick
```

**⑦ onShareAppMessage 改 generateShareId/reportShare 调用**：

```js
    // 生成 share_id（身份从当前 token 解码: user_flag=0 用户 / user_flag=1 访客）
    const shareId = shareIdUtil.generateShareId({
      videoId: video.id
    })

    // 上报分享表（生成失败不报: shareId 为空后端会忽略）
    if (shareId) {
      reporter.reportShare({
        videoId: video.id,
        shareId: shareId,
        entrySource: ''
      })
    }
```

（删除原 `const app = getApp()`、`visitor.getVisitorId()` 及 `userId: this.data.userId` 字段。）

**⑧ runCardEntryFlow 去身份同步与 userId 实参**：

删除这段（`const shareId = shareEntry.shareId` 之前）：

```js
    // 实时同步最新 userId（onLoginReady 刚拿到身份，data.userId 可能还是初值）
    const app = getApp()
    this.setData({ userId: app.globalData.userId || wx.getStorageSync('userId') })
```

`reportShareClick` 调用改为：

```js
    // ② 上报点击卡片（用卡片的 video_id；解析失败 video_id=0、分享者字段空）
    reporter.reportShareClick({
      videoId: cardVideoId,
      shareId: shareId,
      shareUser: shareUser,
      shareVisitor: shareVisitor,
      entrySource: 'share_card',
      scene: shareEntry.scene
    })
```

卡片视频曝光补报改为：

```js
            reporter.report(video.id, 'exposure')
```

- [ ] **Step 4: 全项目编译检查**

```bash
cd frontends/wechat-app && grep -rn "visitor\.\|getStorageSync('userId')\|getStorageSync('visitorId')\|\.userId" --include="*.js" . | grep -v node_modules
```

Expected: **无输出**（身份残留全部清干净；`shareId.js` 内的 `parsed.userId` 解析结果属预期，若 grep 命中该行可忽略——为精确起见用如下命令复核残留）：

```bash
grep -rn "require.*visitor\|data.userId\|globalData.userId\|getVisitorId\|ensureVisitorId" --include="*.js" frontends/wechat-app
```

Expected: 无输出。

- [ ] **Step 5: 端到端手工验收（微信开发者工具 + 三个后端服务运行中）**

按 spec「验收标准」第 7 条逐项验证：

1. 清 Storage → 冷启动 → 观察 Network：发一次 `POST /api/user/login`（拿到 user 或 visitor token）→ feed 正常加载（请求带 Authorization）；
2. 再次冷启动 → 无登录请求（缓存 token 直接恢复）；
3. 改密钥重启三个后端（或临时把 recommend 的 secret 改错）→ 加载更多 → 401 → 自动重登（一次登录请求）→ 原请求重试成功；
4. 反复制造 401 → 登录请求数达 `maxLoginAttemptsPerSession`（5）后进入永久拦截（按钮置灰）；杀进程重开 → 恢复；
5. 分享：user 模式分享卡片 share_id 的 user_flag=0；visitor 模式（改密钥后不重登即分享）user_flag=1；好友点卡片 → share-click 上报正常（卡片视频置首）；
6. 上报：曝光/播放正常落库（mysql 查 `t_video_action_log`：user 模式 `user_id=sub, visitor_id=''`；visitor 模式 `user_id=0, visitor_id=sub`）。

- [ ] **Step 6: Commit**

```bash
git add frontends/wechat-app
git commit -m "feat: 小程序上报/分享去身份参数，身份统一从 token 解码或服务端解析"
```

---

### Task 8: design.md 同步 + 合并提交

**Files:**
- Modify: `docs/design.md`

**Interfaces:** 无（纯文档）。

- [ ] **Step 1: 同步 `docs/design.md`**（当前设计态），逐节更新：

1. **技术选型表**：新增行「认证（小程序端） | JWT (jjwt 0.12) | user-service 签发 / recommend-service 校验，上报不鉴权仅解析身份」。
2. **API 接口设计「一、用户服务」第 1 节（登录）**：请求 `{code}`（可空）；响应改为 `{token, isNew}`（visitor 模式仅 `{token}`）；逻辑改为「一次请求内部决策：code 有效 → user token（7 天）；微信失败/空 code → 生成 visitorId + visitor token（24 小时）；双失败 → HTTP 401」。
3. **「三、视频推荐服务」第 9 节**：删除 `userId`/`visitorId` 参数（身份从 Authorization token），加鉴权说明；第 10 节 info 加「需有效 token」。
4. **「四、日志服务」第 11/12/13 节**：请求体删除 `userId`/`visitorId`；身份从 token payload 解析（不验签不验过期）；解析失败不入库 + warn。
5. **认证范围表**：更新为「`/api/video/**` 需 token（401）；`/api/log/**` 不鉴权仅解析 token 取身份；`/api/user/login` 免鉴权（双失败 401）」。
6. **「微信小程序前端设计」**：config.js（删 visitorIdLength/manualRetryLimit，加 maxLoginAttemptsPerSession）；utils 章节：删 visitor.js 描述、加 utils/token.js；app.js 状态机重写（单次凭证请求 + 会话限额 + 401 重登）；api.js（Authorization + 401 重登重试）；reporter.js（无身份参数）；shareId.js（身份从 token 解码）。
7. **「核心数据流」第 1 条**：登录流程改为单次请求描述。
8. **「边界与约束」表**：「认证范围」行更新；新增「上报链路不设防（token 不验签，伪造上报属接受风险）」。
9. **部署指南验证命令**：curl 示例更新（带 `Authorization` header 或说明需先拿 token）。
10. **「Redis key 身份来源」**：`user:history`/`visitor:history` 写入身份来自 token（推荐侧）；曝光 ZSet 写入身份来自 token 解析（日志侧）。

- [ ] **Step 2: 合并本特性全部提交为一个**

```bash
git log --oneline -10   # 确认本特性共 7 个提交（Task 1~7），且均为本地未推送
git status              # 确认工作区干净
git reset --soft HEAD~7 # 回退 7 个提交保留改动
git add -A
git commit -m "feat: 小程序端 JWT 鉴权（自建登录态 + visitor 匿名 token + 上报解析身份）"
```

> 合并前确认未推送（本计划全程只 commit 不 push）；如已推送则先征询用户。

- [ ] **Step 3: 提醒用户**

1. 同步 `.env`：新增 `MINI_SPREAD_AUTH_SECRET`（随机值，与 `JWT_SECRET` 不同）；
2. 若本地 `.env` 用 prod profile，重启服务生效；
3. 报告最终提交号与未推送状态。

---

## Self-Review 记录

- **Spec 覆盖**：签发（Task 1）✓；校验（Task 2）✓；log 解析不鉴权（Task 3）✓；token.js/config/删 visitor.js（Task 4）✓；状态机 + 限额（Task 5）✓；api.js 401（Task 6）✓；reporter/shareId/index + 端到端（Task 7）✓；.env.example（Task 1 Step 10）✓；design.md（Task 8）✓；合并提交（Task 8 Step 2）✓。
- **类型一致性**：`AuthIdentity`（recommend）与 `ParsedIdentity`（log）为两个服务各自的类，命名区分有意为之；token claims `sub`/`type` 在 Task 1 签发与 Task 2/3 解析一致；`getIdentity()`/`getToken()` 命名在 Task 4 定义、Task 5/7 使用一致；`reporter.report(videoId, action)` 新签名在 Task 5（`report(0,'login')`）与 Task 7 定义一致（执行顺序已注明依赖）。
- **无占位符**：全部代码/命令/期望输出已给出。
