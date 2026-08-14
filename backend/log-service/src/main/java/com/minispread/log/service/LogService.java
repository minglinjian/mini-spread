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
     * @param uuid    设备UUID（可为 null，老版本客户端不上报）
     * @param ip      客户端IP（服务端从请求头解析）
     */
    void process(Long userId, Long videoId, String action, String uuid, String ip);
}
