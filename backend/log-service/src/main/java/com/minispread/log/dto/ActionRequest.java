package com.minispread.log.dto;

import lombok.Data;

/**
 * 行为日志上报请求
 * 身份不在 body 中: 由服务端从 Authorization token payload 解析
 */
@Data
public class ActionRequest {

    /**
     * 视频ID（login 时为 null 或 0）
     */
    private Long videoId;

    /**
     * 行为类型:
     * - login     → t_login_log
     * - exposure/play/click → t_video_action_log
     */
    private String action;
}
