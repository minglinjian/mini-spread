# minispread-common — 公共模块

5 个服务共享的公共代码，版本固定 `1.0.0`（不随业务迭代升级）。

## 内容

| 类/文件 | 说明 |
|---|---|
| `cdn/CdnUrlSigner` | CDN 下发 URL TypeD 鉴权签名：`?sign=<md5>&t=<Unix秒>`，`md5 = MD5(密钥 + 文件路径 + 时间戳)`。密钥来自 `mini-spread.cdn.auth-key`（环境变量 `CDN_AUTH_KEY`），为空则消费方（admin/recommend）启动失败。唯一有 JUnit 5 单元测试的类 |
| `config/RedisConfig` | 统一 `StringRedisTemplate` Bean（`spring.redis.*` 前缀，Boot 2.7 语法） |
| `resources/logback-spring.xml` | 统一日志配置（各服务不再自带 logback） |

## 构建与分发

公共 jar 不进 git（`backend/*/lib/` 已 gitignore），每处使用前先构建。

### 本地构建（开发机）

```bash
bash scripts/sync-common.sh
```

- `mvn install` 进本地 Maven 仓库（开发机直跑 `spring-boot:run` 解析依赖）
- jar + pom 拷入 5 个服务 `lib/`（Docker 构建阶段 `install:install-file` 用）
- 宿主机无 Maven 时脚本自动用一次性 maven 容器构建

### 各服务 CVM 上分发（二选一）

```bash
# a. CVM 上自己构建（脚本自动用 maven 容器，CVM 只需 Docker）
cd /opt/mini-spread && bash scripts/sync-common.sh

# b. 开发机构建后 scp（以 user-service 为例，其余服务同理）
scp backend/user-service/lib/minispread-common-* \
    <user机>:/opt/mini-spread/backend/user-service/lib/
```

**变更后**：重新构建分发 → 重建受影响服务的镜像。后续建立中央 Maven 仓库后，删掉 lib/ 拷贝与各服务 Dockerfile 中 `install:install-file` 步骤即可。
