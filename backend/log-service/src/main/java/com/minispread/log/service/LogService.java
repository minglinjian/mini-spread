package com.minispread.log.service;

import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;

/**
 * 日志服务接口
 * 身份（userId/visitorId）由 Controller 从 token 解析后传入
 */
public interface LogService {

    /**
     * 处理行为日志（根据 action 类型路由到不同表）
     *
     * @param userId    用户ID（visitor 模式为 0）
     * @param videoId   视频ID（login 时可传 null）
     * @param action    行为类型
     * @param visitorId 访客ID（user 模式为空串）
     * @param ip        客户端IP（服务端从请求头解析）
     */
    void process(Long userId, Long videoId, String action, String visitorId, String ip);

    /**
     * 处理分享上报（写 t_share_log）; 分享次数不再统计
     *
     * @param userId    分享者用户ID（visitor 模式为 0，来自 token 解析）
     * @param visitorId 分享者访客ID（user 模式为空串，来自 token 解析）
     * @param request   分享请求（shareId 为空时忽略）
     * @param ip        客户端IP（服务端从请求头解析）
     */
    void processShare(Long userId, String visitorId, ShareLogRequest request, String ip);

    /**
     * 处理点击分享卡片上报（写 t_share_click_log）
     *
     * @param userId    点击者用户ID（visitor 模式为 0，来自 token 解析）
     * @param visitorId 点击者访客ID（user 模式为空串，来自 token 解析）
     * @param request   点击请求（shareId 为空时忽略）
     * @param ip        客户端IP（服务端从请求头解析）
     */
    void processShareClick(Long userId, String visitorId, ShareClickLogRequest request, String ip);
}
