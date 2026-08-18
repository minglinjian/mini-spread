package com.minispread.log.dto;

import lombok.Data;

/**
 * 行为日志上报请求
 * 前端统一调一个接口，后端根据 action 路由到不同表
 */
@Data
public class ActionRequest {

    /**
     * 用户ID
     */
    private Long userId;

    /**
     * 视频ID（login 时为 null 或 0）
     */
    private Long videoId;

    /**
     * 行为类型:
     * - login     → t_login_log
     * - exposure/play/click → t_video_action_log
     *   （share 已废弃无生产者，分享归因走 t_share_log，保留兼容历史数据）
     */
    private String action;

    /**
     * 访客ID（小程序端首次启动生成并持久化，BASE62 随机串）
     */
    private String visitorId;
}
