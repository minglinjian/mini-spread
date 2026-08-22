#!/usr/bin/env bash
# ============================================================
# 构建 minispread-common 并分发：
#  1) mvn install 进本地 Maven 仓库（开发机直跑 spring-boot:run 解析依赖）
#  2) jar+pom 拷入 5 个服务 lib/（Docker 构建阶段 install:install-file 用）
# 宿主机无 Maven 时自动用一次性 maven 容器构建；各服务 CVM 上可直接执行本脚本
# ============================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
COMMON_DIR="$SCRIPT_DIR/../backend/minispread-common"

echo "==> 构建 minispread-common"
cd "$COMMON_DIR"
if command -v mvn >/dev/null 2>&1; then
  mvn -s settings.xml clean install -DskipTests -q
else
  docker run --rm -v "$(pwd)":/app -v ~/.m2:/root/.m2 \
    maven:3.9-eclipse-temurin-8 mvn -f /app/pom.xml -s /app/settings.xml clean install -DskipTests -q
fi

echo "==> 分发 jar 到各服务 lib/"
cd "$SCRIPT_DIR/../backend"
for svc in user-service video-admin-service video-recommend-service log-service job-service; do
  mkdir -p "$svc/lib"
  cp minispread-common/target/minispread-common-1.0.0.jar "$svc/lib/"
  cp minispread-common/pom.xml "$svc/lib/minispread-common-1.0.0.pom"
  echo "    $svc/lib/ 就绪"
done
echo "==> 完成"
