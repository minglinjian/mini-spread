package com.minispread.log.mq;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * RabbitMQ 日志消息生产者
 * 重试语义: 失败重试 retryTimes 次（共 retryTimes+1 次尝试），仍失败 log.error 丢弃
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RabbitMqLogProducer implements LogMessageProducer {

    private final RabbitTemplate rabbitTemplate;
    private final LogMqProperties props;

    @Override
    public void send(LogMessage message) {
        int attempts = props.getRetryTimes() + 1;
        Exception last = null;
        for (int i = 0; i < attempts; i++) {
            try {
                rabbitTemplate.convertAndSend(MqConfig.QUEUE_NAME, message);
                return;
            } catch (Exception e) {
                last = e;
                if (i < attempts - 1) {
                    log.warn("日志消息发送失败, 重试({}/{}): type={}", i + 1, props.getRetryTimes(), message.getType(), e);
                }
            }
        }
        log.error("日志消息发送失败(重试{}次后丢弃): message={}", props.getRetryTimes(), message, last);
    }
}
