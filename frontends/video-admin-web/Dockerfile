# ============================================================
# 视频管理后台 — 多阶段构建
# 阶段1: Node 构建产物
# 阶段2: nginx 托管（/admin/ 路径 + SPA fallback）
# ============================================================

FROM node:20-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginx:alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
