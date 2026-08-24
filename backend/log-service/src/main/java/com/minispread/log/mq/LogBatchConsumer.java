package com.minispread.log.mq;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 日志批量消费者（batch listener: 满 500 条或 2 秒交付一批，配置见 MqConfig 的 rabbitListenerContainerFactory）
 *
 * 失败语义: 整批落库失败重试 retryTimes 次，仍失败 log.error 丢弃
 * （listener 正常返回 = 整批 ACK；不抛异常、不 requeue —— 日志允许少量丢失，见 spec 第 5 节）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LogBatchConsumer {

    private final BatchLogWriter batchLogWriter;
    private final LogMqProperties props;

    @RabbitListener(queues = MqConfig.QUEUE_NAME)
    public void handle(List<LogMessage> messages) {
        for (int attempt = 0; attempt <= props.getRetryTimes(); attempt++) {
            try {
                batchLogWriter.write(messages);
                return;
            } catch (Exception e) {
                if (attempt >= props.getRetryTimes()) {
                    log.error("日志批次落库失败(重试{}次后丢弃): 条数={}", props.getRetryTimes(), messages.size(), e);
                } else {
                    log.warn("日志批次落库失败, 重试({}/{}): 条数={}",
                            attempt + 1, props.getRetryTimes(), messages.size(), e);
                }
            }
        }
    }
}
