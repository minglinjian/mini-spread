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
-- 2. 视频表 (已废弃，迁移至 t_video_info + t_video_stat，待手动删除)
--    仅保留建表语句供旧环境兼容，新代码不再读写此表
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
-- 2b. 视频信息表 (视频管理服务 :8082 管理)
--     原 t_video 拆分而来：元数据入 t_video_info，计数入 t_video_stat
--     旧 t_video 表已废弃（待手动删除），数据不迁移
-- ============================================================
CREATE TABLE IF NOT EXISTS t_video_info (
    id          BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '视频ID',
    title       VARCHAR(128)    NOT NULL DEFAULT ''      COMMENT '标题',
    cover_path  VARCHAR(512)    NOT NULL DEFAULT ''      COMMENT '封面图 COS key',
    video_path  VARCHAR(512)    NOT NULL DEFAULT ''      COMMENT '视频文件 COS key',
    cate        VARCHAR(32)     NOT NULL DEFAULT ''      COMMENT '分类ID（离线映射，只存ID不做校验）',
    keyword     VARCHAR(256)    NOT NULL DEFAULT ''      COMMENT '关键词，逗号分隔',
    tags        VARCHAR(256)    NOT NULL DEFAULT ''      COMMENT '标签，逗号分隔',
    status      TINYINT         NOT NULL DEFAULT 0       COMMENT '状态: 1-已发布 0-未上架(上传默认0，人工审核后发布)',
    duration    INT             NOT NULL DEFAULT 0       COMMENT '时长(秒)',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上传时间',
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (id),
    KEY idx_status (status),
    KEY idx_cate (cate)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='视频信息表';

CREATE TABLE IF NOT EXISTS t_video_stat (
    id          BIGINT          NOT NULL                 COMMENT '视频ID，对应 t_video_info.id',
    share_count INT             NOT NULL DEFAULT 0       COMMENT '分享数(定时聚合)',
    play_count  INT             NOT NULL DEFAULT 0       COMMENT '播放数(定时聚合)',
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后聚合时间',
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='视频计数表';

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
-- 4. 视频行为日志表 (日志服务 :8084 管理)
--    与视频ID关联，供推荐服务定时聚合计数
-- ============================================================
CREATE TABLE IF NOT EXISTS t_video_action_log (
    id          BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '日志ID',
    user_id     BIGINT          NOT NULL                 COMMENT '用户ID',
    video_id    BIGINT          NOT NULL                 COMMENT '视频ID',
    action      VARCHAR(32)     NOT NULL                 COMMENT '行为: exposure/play/share/click',
    visitor_id  VARCHAR(64)     NOT NULL DEFAULT ''      COMMENT '访客ID（BASE62随机串，长度可配）',
    ip          VARCHAR(64)     NOT NULL DEFAULT ''      COMMENT '客户端IP',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上报时间',
    PRIMARY KEY (id),
    KEY idx_video_action_time (video_id, action, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='视频行为日志表';

-- ============================================================
-- 5. 分享与点击卡片日志表 (日志服务 :8084 管理)
--    分享行为上报（t_share_log）+ 点击卡片进入上报（t_share_click_log）
-- ============================================================
CREATE TABLE IF NOT EXISTS t_share_log (
    id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '日志ID',
    user_id      BIGINT       NOT NULL DEFAULT 0      COMMENT '分享者用户ID（visitorId 模式为 0）',
    visitor_id   VARCHAR(64)  NOT NULL DEFAULT ''     COMMENT '分享者访客ID（BASE62随机串，长度可配）',
    video_id     BIGINT       NOT NULL                COMMENT '被分享的视频ID',
    share_id     VARCHAR(64)  NOT NULL                COMMENT '分享ID（share_id 协议串）',
    entry_source VARCHAR(32)  NOT NULL DEFAULT ''     COMMENT '业务入口归类（预留）: share_card/manual_open/ad_traffic',
    scene        INT          NULL                    COMMENT '微信原始场景值（预留，如 1007 单聊/1008 群聊/1044 朋友圈）',
    ip           VARCHAR(64)  NOT NULL DEFAULT ''     COMMENT '客户端IP（服务端解析）',
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上报时间',
    PRIMARY KEY (id),
    KEY idx_share_video_time (video_id, created_at),
    KEY idx_share_share_id (share_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户分享表';

CREATE TABLE IF NOT EXISTS t_share_click_log (
    id            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '日志ID',
    user_id       BIGINT      NOT NULL DEFAULT 0      COMMENT '点击者用户ID（visitorId 模式为 0）',
    visitor_id    VARCHAR(64) NOT NULL DEFAULT ''     COMMENT '点击者访客ID',
    share_user    BIGINT      NOT NULL DEFAULT 0      COMMENT '分享者用户ID（share_id 解析出；flag=0 时有值，flag=1 或解析失败为 0）',
    share_visitor VARCHAR(64) NOT NULL DEFAULT ''     COMMENT '分享者访客ID（share_id 解析出；flag=1 时有值，flag=0 或解析失败为空串）',
    video_id      BIGINT      NOT NULL DEFAULT 0      COMMENT '卡片视频ID（解析失败为 0）',
    share_id      VARCHAR(64) NOT NULL                COMMENT '卡片携带的 share_id 原始串（解析失败也原样保留）',
    entry_source  VARCHAR(32) NOT NULL DEFAULT ''     COMMENT '业务入口归类（预留）: share_card/manual_open/ad_traffic',
    scene         INT         NULL                    COMMENT '微信原始场景值（1007 单聊/1008 群聊/1044 朋友圈等）',
    ip            VARCHAR(64) NOT NULL DEFAULT ''     COMMENT '客户端IP（服务端解析）',
    created_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上报时间',
    PRIMARY KEY (id),
    KEY idx_click_share_id (share_id),
    KEY idx_click_video_time (video_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户点击卡片表';
