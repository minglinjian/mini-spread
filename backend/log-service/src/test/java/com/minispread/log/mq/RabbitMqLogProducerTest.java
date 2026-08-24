package com.minispread.log.mq;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import static org.mockito.Mockito.*;

class RabbitMqLogProducerTest {

    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);

    @Test
    void 发送成功_不重试() {
        LogMqProperties props = new LogMqProperties();
        props.setRetryTimes(1);
        RabbitMqLogProducer producer = new RabbitMqLogProducer(rabbitTemplate, props);
        LogMessage msg = new LogMessage();
        producer.send(msg);
        verify(rabbitTemplate, times(1)).convertAndSend(MqConfig.QUEUE_NAME, msg);
    }

    @Test
    void 发送失败_重试retryTimes次() {
        LogMqProperties props = new LogMqProperties();
        props.setRetryTimes(1);
        RabbitMqLogProducer producer = new RabbitMqLogProducer(rabbitTemplate, props);
        LogMessage msg = new LogMessage();
        doThrow(new RuntimeException("mq down")).when(rabbitTemplate)
                .convertAndSend(MqConfig.QUEUE_NAME, msg);
        producer.send(msg);
        // 首次 + 重试 1 次 = 共 2 次尝试
        verify(rabbitTemplate, times(2)).convertAndSend(MqConfig.QUEUE_NAME, msg);
    }

    @Test
    void 重试次数为0_只尝试一次() {
        LogMqProperties props = new LogMqProperties();
        props.setRetryTimes(0);
        RabbitMqLogProducer producer = new RabbitMqLogProducer(rabbitTemplate, props);
        LogMessage msg = new LogMessage();
        doThrow(new RuntimeException("mq down")).when(rabbitTemplate)
                .convertAndSend(MqConfig.QUEUE_NAME, msg);
        producer.send(msg);
        verify(rabbitTemplate, times(1)).convertAndSend(MqConfig.QUEUE_NAME, msg);
    }

    @Test
    void 重试后仍失败_不抛异常() {
        LogMqProperties props = new LogMqProperties();
        props.setRetryTimes(1);
        RabbitMqLogProducer producer = new RabbitMqLogProducer(rabbitTemplate, props);
        LogMessage msg = new LogMessage();
        doThrow(new RuntimeException("mq down")).when(rabbitTemplate)
                .convertAndSend(MqConfig.QUEUE_NAME, msg);
        producer.send(msg); // 不抛异常即通过
    }
}
