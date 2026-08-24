package com.minispread.log.mq;

import com.minispread.log.entity.LoginLog;
import com.minispread.log.entity.ShareClickLog;
import com.minispread.log.entity.ShareLog;
import com.minispread.log.entity.VideoActionLog;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * 消息分流器 — 一批消息按 type/action 分流为四张表的实体列表 + 曝光消息列表
 * 纯静态逻辑（无外部依赖），created_at 统一取消息 ts（上报时间）
 */
@Slf4j
public final class LogMessageGrouper {

    private LogMessageGrouper() {
    }

    /** 分流结果: 四张表实体 + 曝光消息（供曝光 ZSet 批量写） */
    @Data
    public static class Groups {
        private final List<LoginLog> loginLogs = new ArrayList<>();
        private final List<VideoActionLog> videoActionLogs = new ArrayList<>();
        private final List<ShareLog> shareLogs = new ArrayList<>();
        private final List<ShareClickLog> shareClickLogs = new ArrayList<>();
        /** 曝光消息原文（videoId/身份已入队前兜底，此处仅收集） */
        private final List<LogMessage> exposures = new ArrayList<>();
    }

    /**
     * 分流规则:
     * - type=action & action=login      → t_login_log
     * - type=action & 其余 action        → t_video_action_log（exposure 另收集进 exposures）
     * - type=share                       → t_share_log
     * - type=share-click                 → t_share_click_log
     * - 未知 type                        → 忽略（防御，warn）
     */
    public static Groups group(List<LogMessage> messages) {
        Groups g = new Groups();
        for (LogMessage m : messages) {
            switch (m.getType()) {
                case LogMessageFactory.TYPE_ACTION:
                    if ("login".equals(m.getAction())) {
                        g.getLoginLogs().add(toLoginLog(m));
                    } else {
                        g.getVideoActionLogs().add(toVideoActionLog(m));
                        if ("exposure".equals(m.getAction())) {
                            g.getExposures().add(m);
                        }
                    }
                    break;
                case LogMessageFactory.TYPE_SHARE:
                    g.getShareLogs().add(toShareLog(m));
                    break;
                case LogMessageFactory.TYPE_SHARE_CLICK:
                    g.getShareClickLogs().add(toShareClickLog(m));
                    break;
                default:
                    log.warn("未知消息类型, 忽略: type={}", m.getType());
                    break;
            }
        }
        return g;
    }

    private static LoginLog toLoginLog(LogMessage m) {
        LoginLog e = new LoginLog(m.getUserId(), m.getVisitorId(), m.getIp());
        e.setCreatedAt(toLocalDateTime(m.getTs()));
        return e;
    }

    private static VideoActionLog toVideoActionLog(LogMessage m) {
        VideoActionLog e = new VideoActionLog(m.getUserId(), m.getVideoId(), m.getAction(),
                m.getVisitorId(), m.getIp());
        e.setCreatedAt(toLocalDateTime(m.getTs()));
        return e;
    }

    private static ShareLog toShareLog(LogMessage m) {
        ShareLog e = new ShareLog(m.getUserId(), m.getVisitorId(), m.getVideoId(), m.getShareId(),
                m.getEntrySource(), m.getScene(), m.getIp());
        e.setCreatedAt(toLocalDateTime(m.getTs()));
        return e;
    }

    private static ShareClickLog toShareClickLog(LogMessage m) {
        ShareClickLog e = new ShareClickLog(m.getUserId(), m.getVisitorId(), m.getShareUser(),
                m.getShareVisitor(), m.getVideoId(), m.getShareId(),
                m.getEntrySource(), m.getScene(), m.getIp());
        e.setCreatedAt(toLocalDateTime(m.getTs()));
        return e;
    }

    /** 毫秒时间戳 → LocalDateTime（容器 TZ=Asia/Shanghai，与 DB DATETIME 直对应） */
    static LocalDateTime toLocalDateTime(Long ts) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(ts), ZoneId.systemDefault());
    }
}
