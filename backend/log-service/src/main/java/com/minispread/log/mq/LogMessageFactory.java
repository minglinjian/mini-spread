package com.minispread.log.mq;

import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;

/**
 * 日志消息构造工厂（纯静态，无外部依赖）
 * 返回 null 表示该上报不处理（调用方记 warn 忽略，语义与改造前一致）
 * 字符串字段按 schema 列宽截断（VARCHAR(n) 是字符数），防超长值毒化整批 INSERT
 */
public final class LogMessageFactory {

    public static final String TYPE_ACTION = "action";
    public static final String TYPE_SHARE = "share";
    public static final String TYPE_SHARE_CLICK = "share-click";

    /** schema 列宽（字符数）: action/entry_source 为 32，其余字符串字段为 64 */
    private static final int MAX_ACTION = 32;
    private static final int MAX_VISITOR_ID = 64;
    private static final int MAX_SHARE_ID = 64;
    private static final int MAX_ENTRY_SOURCE = 32;
    private static final int MAX_IP = 64;
    private static final int MAX_SHARE_VISITOR = 64;

    private LogMessageFactory() {
    }

    /** 行为上报 → 消息（action 为空返回 null） */
    public static LogMessage fromAction(Long userId, Long videoId, String action,
                                        String visitorId, String ip, long ts) {
        if (action == null || action.isEmpty()) {
            return null;
        }
        Long vid = (videoId != null && videoId > 0) ? videoId : 0L;
        return new LogMessage(TYPE_ACTION, userId, truncate(visitorId, MAX_VISITOR_ID), vid,
                truncate(action, MAX_ACTION), null, null, null, null, null,
                truncate(ip, MAX_IP), ts);
    }

    /** 分享上报 → 消息（shareId 为空返回 null，脏数据不入队） */
    public static LogMessage fromShare(Long userId, String visitorId, ShareLogRequest request,
                                       String ip, long ts) {
        if (request == null || isBlank(request.getShareId())) {
            return null;
        }
        return new LogMessage(TYPE_SHARE, userId, truncate(visitorId, MAX_VISITOR_ID),
                idOrZero(request.getVideoId()), null,
                truncate(request.getShareId(), MAX_SHARE_ID), null, null,
                truncate(strOrEmpty(request.getEntrySource()), MAX_ENTRY_SOURCE),
                request.getScene(), truncate(ip, MAX_IP), ts);
    }

    /** 点击分享卡片上报 → 消息（shareId 为空返回 null） */
    public static LogMessage fromShareClick(Long userId, String visitorId,
                                            ShareClickLogRequest request, String ip, long ts) {
        if (request == null || isBlank(request.getShareId())) {
            return null;
        }
        return new LogMessage(TYPE_SHARE_CLICK, userId, truncate(visitorId, MAX_VISITOR_ID),
                idOrZero(request.getVideoId()), null,
                truncate(request.getShareId(), MAX_SHARE_ID), idOrZero(request.getShareUser()),
                truncate(strOrEmpty(request.getShareVisitor()), MAX_SHARE_VISITOR),
                truncate(strOrEmpty(request.getEntrySource()), MAX_ENTRY_SOURCE),
                request.getScene(), truncate(ip, MAX_IP), ts);
    }

    /** null → 0L 兜底 */
    private static Long idOrZero(Long id) {
        return id == null ? 0L : id;
    }

    /** null → 空串兜底 */
    private static String strOrEmpty(String s) {
        return s == null ? "" : s;
    }

    /** 空串/空白串判断 */
    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    /** 按列宽截断（VARCHAR(n) 是字符数；防超长值毒化整批 INSERT） */
    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
