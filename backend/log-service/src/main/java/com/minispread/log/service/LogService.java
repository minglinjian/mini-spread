package com.minispread.log.service;

import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;

/**
 * 日志服务接口
 */
public interface LogService {

    /**
     * 处理行为日志
     * 根据 action 类型路由到不同表
     *
     * @param userId    用户ID
     * @param videoId   视频ID（login 时可传 null）
     * @param action    行为类型
     * @param visitorId 访客ID（api.js 自动附带，生成失败等极少数场景为空串）
     * @param ip        客户端IP（服务端从请求头解析）
     */
    void process(Long userId, Long videoId, String action, String visitorId, String ip);

    /**
     * 处理分享上报（写 t_share_log）
     * 分享次数不再统计，本方法只写归因表
     *
     * @param request 分享请求（shareId 为空时忽略）
     * @param ip      客户端IP（服务端从请求头解析）
     */
    void processShare(ShareLogRequest request, String ip);

    /**
     * 处理点击分享卡片上报（写 t_share_click_log）
     *
     * @param request 点击请求（shareId 为空时忽略）
     * @param ip      客户端IP（服务端从请求头解析）
     */
    void processShareClick(ShareClickLogRequest request, String ip);
}
