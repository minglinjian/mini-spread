#!/usr/bin/env bash
# ============================================================
# 全栈启动（单机生产 / 本地容器联调）
# 按顺序起各部署单元，nginx 最后（跨 compose 项目无 depends_on）
# ============================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR/.."

echo "==> [0/7] 构建并分发 minispread-common"
bash scripts/sync-common.sh

units=(
  "mini-spread-user:backend/user-service"
  "mini-spread-admin:backend/video-admin-service"
  "mini-spread-recommend:backend/video-recommend-service"
  "mini-spread-log:backend/log-service"
  "mini-spread-job:backend/job-service"
  "mini-spread-admin-web:frontends/video-admin-web"
  "mini-spread-nginx:deploy/nginx"
)
i=0
for unit in "${units[@]}"; do
  i=$((i + 1))
  name="${unit%%:*}"
  dir="${unit#*:}"
  echo "==> [$i/7] 启动 ${name}"
  docker compose -p "$name" -f "$dir/docker-compose.yml" up -d --build
done
echo "==> 全部启动完成"
