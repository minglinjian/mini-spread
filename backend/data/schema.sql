-- ============================================================
-- 微信小程序视频流 — 共享数据库建表脚本
-- 数据库: mini_spread
-- 说明: 4 个微服务共享同一 MySQL，各管各表
-- ============================================================

CREATE DATABASE IF NOT EXISTS mini_spread
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

USE mini_spread;

-- ============================================================
-- 1. 用户表 (用户服务 :8081 管理)
-- ============================================================
CREATE TABLE IF NOT EXISTS t_user (
    id          BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '用户ID',
    open_id     VARCHAR(64)     NOT NULL                 COMMENT '微信openId，学习项目模拟生成',
    nick_name   VARCHAR(64)     NOT NULL DEFAULT ''      COMMENT '昵称',
    avatar_url  VARCHAR(512)    NOT NULL DEFAULT ''      COMMENT '头像URL',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '注册时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_open_id (open_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

-- ============================================================
-- 2. 视频表 (视频管理服务 :8082 管理)
--    计数由推荐服务定时任务聚合 t_video_action_log 后更新
-- ============================================================
CREATE TABLE IF NOT EXISTS t_video (
    id          BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '视频ID',
    title       VARCHAR(128)    NOT NULL DEFAULT ''      COMMENT '标题',
    cover_path  VARCHAR(512)    NOT NULL DEFAULT ''      COMMENT '封面图本地路径',
    file_path   VARCHAR(512)    NOT NULL DEFAULT ''      COMMENT '视频文件本地路径',
    duration    INT             NOT NULL DEFAULT 0       COMMENT '时长(秒)',
    like_count  INT             NOT NULL DEFAULT 0       COMMENT '点赞数(定时聚合)',
    share_count INT             NOT NULL DEFAULT 0       COMMENT '分享数(定时聚合)',
    fav_count   INT             NOT NULL DEFAULT 0       COMMENT '收藏数(定时聚合)',
    play_count  INT             NOT NULL DEFAULT 0       COMMENT '播放数(定时聚合)',
    status      TINYINT         NOT NULL DEFAULT 1       COMMENT '状态: 1-正常 0-下架',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上传时间',
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (id),
    KEY idx_status_play (status, play_count)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='视频表';

-- ============================================================
-- 3. 用户登录日志表 (日志服务 :8084 管理)
--    与视频无关，仅记录用户何时登录
-- ============================================================
CREATE TABLE IF NOT EXISTS t_login_log (
    id          BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '日志ID',
    user_id     BIGINT          NOT NULL                 COMMENT '用户ID',
    visitor_id  VARCHAR(64)     NOT NULL DEFAULT ''      COMMENT '访客ID（BASE62随机串，长度可配）',
    ip          VARCHAR(64)     NOT NULL DEFAULT ''      COMMENT '客户端IP',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '登录时间',
    PRIMARY KEY (id),
    KEY idx_user_time (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户登录日志表';

-- ============================================================
-- 4. 用户下拉刷新日志表 (日志服务 :8084 管理)
--    与视频无关，仅记录用户何时下拉刷新
-- ============================================================
CREATE TABLE IF NOT EXISTS t_refresh_log (
    id          BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '日志ID',
    user_id     BIGINT          NOT NULL                 COMMENT '用户ID',
    visitor_id  VARCHAR(64)     NOT NULL DEFAULT ''      COMMENT '访客ID（BASE62随机串，长度可配）',
    ip          VARCHAR(64)     NOT NULL DEFAULT ''      COMMENT '客户端IP',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下拉时间',
    PRIMARY KEY (id),
    KEY idx_user_time (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户下拉刷新日志表';

-- ============================================================
-- 5. 视频行为日志表 (日志服务 :8084 管理)
--    与视频ID关联，供推荐服务定时聚合计数
-- ============================================================
CREATE TABLE IF NOT EXISTS t_video_action_log (
    id          BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '日志ID',
    user_id     BIGINT          NOT NULL                 COMMENT '用户ID',
    video_id    BIGINT          NOT NULL                 COMMENT '视频ID',
    action      VARCHAR(32)     NOT NULL                 COMMENT '行为: exposure/play/like/share/fav/click',
    visitor_id  VARCHAR(64)     NOT NULL DEFAULT ''      COMMENT '访客ID（BASE62随机串，长度可配）',
    ip          VARCHAR(64)     NOT NULL DEFAULT ''      COMMENT '客户端IP',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上报时间',
    PRIMARY KEY (id),
    KEY idx_video_action_time (video_id, action, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='视频行为日志表';
