# backend/data — 共享 MySQL 建表脚本

`schema.sql` 为全库唯一建表脚本（共享 MySQL `mini_spread` 库），各表归属：

| 表 | 归属服务 |
|---|---|
| `t_user` | user-service |
| `t_video_info` | video-admin-service（recommend/job 只读） |
| `t_video_stat` | job-service（recommend 只读） |
| `t_login_log` / `t_video_action_log` / `t_share_log` / `t_share_click_log` | log-service |

## 导入

```bash
# 本地开发（Homebrew MySQL: root/root）
mysql -h127.0.0.1 -uroot -proot < backend/data/schema.sql

# CVM 生产（MySQL 机上执行，建库建账号后）
mysql -umini_spread -p mini_spread < backend/data/schema.sql
```

MySQL 机初始化（装 MySQL、建库建账号、放行 3306）见 [docs/deployment.md](../../docs/deployment.md) 部署章节。
