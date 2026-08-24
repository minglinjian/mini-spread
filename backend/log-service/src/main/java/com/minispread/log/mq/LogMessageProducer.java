package com.minispread.log.mq;

/**
 * 日志消息生产者抽象
 * 业务代码只依赖本接口；后期迁移腾讯云 MQ 产品时新增实现类替换即可
 */
public interface LogMessageProducer {

    /**
     * 发送日志消息到队列
     * 发送失败内部重试后丢弃（仅记 error 日志），不抛异常——上报契约「永远 HTTP 200」
     */
    void send(LogMessage message);
}
