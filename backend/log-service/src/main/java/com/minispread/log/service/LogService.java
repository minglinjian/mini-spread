package com.minispread.log.service;

/**
 * 日志服务接口
 */
public interface LogService {

    /**
     * 处理行为日志
     * 根据 action 类型路由到不同表
     *
     * @param userId  用户ID
     * @param videoId 视频ID（login/refresh 时可传 null）
     * @param action  行为类型
     */
    void process(Long userId, Long videoId, String action);
}
