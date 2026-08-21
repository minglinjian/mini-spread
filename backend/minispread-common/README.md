# minispread-common — 公共模块

5 个服务共享的公共代码，版本固定 `1.0.0`（不随业务迭代升级）。

## 内容

| 类/文件 | 说明 |
|---|---|
| `cdn/CdnUrlSigner` | CDN 下发 URL TypeD 鉴权签名：`?sign=<md5>&t=<Unix秒>`，`md5 = MD5(密钥 + 文件路径 + 时间戳)`。密钥来自 `mini-spread.cdn.auth-key`（环境变量 `MINI_SPREAD_CDN_AUTH_KEY`），为空则消费方（admin/recommend）启动失败。唯一有 JUnit 5 单元测试的类 |
| `config/RedisConfig` | 统一 `StringRedisTemplate` Bean（`spring.redis.*` 前缀，Boot 2.7 语法） |
| `resources/logback-spring.xml` | 统一日志配置（各服务不再自带 logback） |

## 构建与分发

```bash
bash scripts/sync-common.sh
```

- `mvn install` 进本地仓库（本机直跑 `spring-boot:run` 解析依赖用）
- jar + pom 拷入 5 个服务 `lib/` 目录（Docker 构建阶段 `install:install-file` 用，`lib/` 已 gitignore）
- 宿主机无 Maven（如生产 CVM）时脚本自动用一次性 maven 容器构建

**变更后**：先跑 sync-common.sh，再重建受影响服务的镜像。本地直跑需重新 install。
