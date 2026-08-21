#!/usr/bin/env bash
# ============================================================
# 全栈停止（逆序: nginx 先停）
# ============================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR/.."

units=(
  "mini-spread-nginx:deploy/nginx"
  "mini-spread-admin-web:frontends/video-admin-web"
  "mini-spread-job:backend/job-service"
  "mini-spread-log:backend/log-service"
  "mini-spread-recommend:backend/video-recommend-service"
  "mini-spread-admin:backend/video-admin-service"
  "mini-spread-user:backend/user-service"
)
i=0
for unit in "${units[@]}"; do
  i=$((i + 1))
  name="${unit%%:*}"
  dir="${unit#*:}"
  echo "==> [$i/7] 停止 ${name}"
  docker compose -p "$name" -f "$dir/docker-compose.yml" down
done
echo "==> 全部停止完成"
