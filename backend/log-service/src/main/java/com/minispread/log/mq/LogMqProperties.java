package com.minispread.log.mq;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;

/**
 * 消息队列相关配置
 *
 * mini-spread.log.retry-times  produce/consume 失败重试次数，默认 1
 * （「重试 1 次」= 首次失败后再尝试 1 次，共 2 次尝试；0 = 不重试）
 * mini-spread.log.batch-size / batch-timeout-ms  攒批参数（Java 侧容器工厂消费）
 */
@Data
@Component
@ConfigurationProperties(prefix = "mini-spread.log")
public class LogMqProperties {

    /** produce/consume 失败重试次数（最终失败丢弃 + error 日志） */
    private int retryTimes = 1;

    /** 攒批条数（够数立即交付） */
    private int batchSize = 500;

    /** 攒批超时毫秒（不足 2 秒交付） */
    private long batchTimeoutMs = 2000;

    /**
     * 配置校验（fail-fast，启动即失败而非运行期静默停摆）
     * 非法配置会使消息无声丢弃（负 retryTimes 致重试循环不执行、
     * 攒批参数非法致整批静默 ACK），与「可观测性靠 error 日志」的设计前提冲突
     */
    @PostConstruct
    public void validate() {
        if (retryTimes < 0) {
            throw new IllegalStateException("mini-spread.log.retry-times 不能为负: " + retryTimes);
        }
        if (batchSize < 1) {
            throw new IllegalStateException("mini-spread.log.batch-size 必须 ≥ 1: " + batchSize);
        }
        if (batchTimeoutMs <= 0) {
            throw new IllegalStateException("mini-spread.log.batch-timeout-ms 必须 > 0: " + batchTimeoutMs);
        }
    }
}
