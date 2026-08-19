package com.minispread.log.service.impl;

import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;
import com.minispread.log.entity.LoginLog;
import com.minispread.log.entity.ShareClickLog;
import com.minispread.log.entity.ShareLog;
import com.minispread.log.entity.VideoActionLog;
import com.minispread.log.mapper.LoginLogMapper;
import com.minispread.log.mapper.ShareClickLogMapper;
import com.minispread.log.mapper.ShareLogMapper;
import com.minispread.log.mapper.VideoActionLogMapper;
import com.minispread.log.redis.ExposureRedis;
import com.minispread.log.service.LogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * 日志服务实现
 *
 * 根据 action 类型路由到不同表:
 * - "login"     → t_login_log        (与视频无关)
 * - 其余        → t_video_action_log (与视频关联)
 *
 * 曝光( exposure )额外实时写入 Redis ZSet，供推荐侧去重。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LogServiceImpl implements LogService {

    private final LoginLogMapper loginLogMapper;
    private final VideoActionLogMapper videoActionLogMapper;
    private final ExposureRedis exposureRedis;
    private final ShareLogMapper shareLogMapper;
    private final ShareClickLogMapper shareClickLogMapper;

    /**
     * 异步处理日志写入
     * 根据 action 路由到对应表
     */
    @Override
    @Async
    public void process(Long userId, Long videoId, String action, String visitorId, String ip) {
        if (action == null || action.isEmpty()) {
            log.warn("action 为空, 忽略");
            return;
        }

        switch (action) {
            case "login":
                // 登录日志 — 与视频无关
                loginLogMapper.insert(new LoginLog(userId, visitorId, ip));
                log.debug("登录日志已写入: userId={}, visitorId={}, ip={}", userId, visitorId, ip);
                break;

            default:
                // 视频行为日志: exposure / play / click（share 已废弃无生产者，保留兼容历史数据）
                Long vid = (videoId != null && videoId > 0) ? videoId : 0L;
                videoActionLogMapper.insert(new VideoActionLog(userId, vid, action, visitorId, ip));
                log.debug("视频行为日志已写入: userId={}, videoId={}, action={}, visitorId={}, ip={}",
                        userId, vid, action, visitorId, ip);

                // 曝光: 额外实时写入 Redis ZSet（先落库后写 Redis，Redis 失败不影响日志）
                if ("exposure".equals(action)) {
                    exposureRedis.record(userId, visitorId, vid);
                }
                break;
        }
    }

    /**
     * 异步处理分享上报: 只写 t_share_log
     * 身份来自 token 解析（参数传入），shareId 为空 → 忽略（脏数据不入库）
     */
    @Override
    @Async
    public void processShare(Long userId, String visitorId, ShareLogRequest request, String ip) {
        if (request == null || isBlank(request.getShareId())) {
            log.warn("分享上报 shareId 为空, 忽略");
            return;
        }
        shareLogMapper.insert(new ShareLog(
                userId,
                visitorId,
                idOrZero(request.getVideoId()),
                request.getShareId(),
                strOrEmpty(request.getEntrySource()),
                request.getScene(),
                ip));
        log.debug("分享日志已写入: userId={}, videoId={}, shareId={}",
                userId, request.getVideoId(), request.getShareId());
    }

    /**
     * 异步处理点击分享卡片上报: 只写 t_share_click_log
     * 点击者身份来自 token 解析（参数传入）; shareUser/shareVisitor 为卡片侧分享者数据（归因字段）
     * shareId 为空 → 忽略（脏数据不入库）
     */
    @Override
    @Async
    public void processShareClick(Long userId, String visitorId, ShareClickLogRequest request, String ip) {
        if (request == null || isBlank(request.getShareId())) {
            log.warn("点击卡片上报 shareId 为空, 忽略");
            return;
        }
        shareClickLogMapper.insert(new ShareClickLog(
                userId,
                visitorId,
                idOrZero(request.getShareUser()),
                strOrEmpty(request.getShareVisitor()),
                idOrZero(request.getVideoId()),
                request.getShareId(),
                strOrEmpty(request.getEntrySource()),
                request.getScene(),
                ip));
        log.debug("点击卡片日志已写入: userId={}, videoId={}, shareId={}, scene={}",
                userId, request.getVideoId(), request.getShareId(), request.getScene());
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
}
