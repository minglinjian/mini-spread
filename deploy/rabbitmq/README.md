# deploy/rabbitmq — 消息队列部署单元

log-service 上报链路的消息队列（队列 `log.report`，durable，由 log-service 启动时自动声明）。

## 部署

```bash
# 1. 装 Docker + 安全组
#    多机形态（第 10 台 CVM）: 22 仅运维 IP；5672 仅放行 log-service 机内网 IP；15672 仅运维 IP
#    单机形态: 与本机服务共存，无额外放行
# 2. clone 仓库
git clone <仓库地址> /opt/mini-spread
# 3. 填 .env
cd /opt/mini-spread/deploy/rabbitmq
cp .env.example .env && vi .env
# 4. 启动
docker compose -p mini-spread-mq up -d
```

**账号一致性**：`.env` 的 `MQ_USERNAME` / `MQ_PASSWORD` 必须与 `backend/log-service/.env` 的 `MQ_USERNAME` / `MQ_PASSWORD` 完全一致，否则 log-service 无法连接。

## 队列堆积监控

管理页（账号见 .env）→ Queues 页看 `log.report` 的 Ready/Messages 数。正常时消费端 2 秒内清空；持续堆积说明消费异常（查 log-service 日志 error）。

访问方式（15672 安全组已仅放行运维 IP；不想开安全组可走 SSH 隧道）：

```bash
# 方式 A: 安全组已放行运维 IP 时，浏览器直接访问
#   http://<RabbitMQ机公网IP>:15672
# 方式 B: SSH 隧道（复用 22，安全组无需开 15672）
ssh -L 15672:127.0.0.1:15672 <用户>@<RabbitMQ机公网IP>
#   本地浏览器访问 http://localhost:15672
```

命令行（容器内）：

```bash
docker exec mini-spread-mq rabbitmqctl list_queues name messages
```

## 更新重启

```bash
cd /opt/mini-spread && git pull
cd deploy/rabbitmq
docker compose -p mini-spread-mq up -d     # 镜像 tag 变更时才需 --build（官方镜像直接拉取）
docker compose -p mini-spread-mq logs -f
```
