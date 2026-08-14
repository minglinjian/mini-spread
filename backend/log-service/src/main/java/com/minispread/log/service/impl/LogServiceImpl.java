package com.minispread.log.service.impl;

import com.minispread.log.entity.LoginLog;
import com.minispread.log.entity.RefreshLog;
import com.minispread.log.entity.VideoActionLog;
import com.minispread.log.mapper.LoginLogMapper;
import com.minispread.log.mapper.RefreshLogMapper;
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
 * - "refresh"   → t_refresh_log      (与视频无关)
 * - 其余        → t_video_action_log (与视频关联)
 *
 * 曝光( exposure )额外实时写入 Redis ZSet，供推荐侧去重。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LogServiceImpl implements LogService {

    private final LoginLogMapper loginLogMapper;
    private final RefreshLogMapper refreshLogMapper;
    private final VideoActionLogMapper videoActionLogMapper;
    private final ExposureRedis exposureRedis;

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

            case "refresh":
                // 下拉刷新日志 — 与视频无关
                refreshLogMapper.insert(new RefreshLog(userId, visitorId, ip));
                log.debug("下拉日志已写入: userId={}, visitorId={}, ip={}", userId, visitorId, ip);
                break;

            default:
                // 视频行为日志: exposure / play / like / share / fav / click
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
}
