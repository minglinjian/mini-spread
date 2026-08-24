package com.minispread.log.mq;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 配置
 *
 * - 队列 log.report 持久化，由 RabbitAdmin 在连接建立后自动声明（幂等）
 * - Jackson2JsonMessageConverter: 生产/消费共用（Boot 自动配置的 RabbitTemplate 采用
 *   容器中唯一的 MessageConverter Bean；本类监听容器工厂显式注入同一 Bean）
 * - trustedPackages 白名单: 只允许反序列化本服务消息类（防 __TypeId__ 任意类加载）
 * - 攒批双触发见本类容器工厂（batchSize 满或 batchTimeoutMs 超时即交付一批）
 */
@Configuration
public class MqConfig {

    /** 日志上报队列名（routing key 同名，走 default exchange） */
    public static final String QUEUE_NAME = "log.report";

    @Bean
    public Queue logReportQueue() {
        return QueueBuilder.durable(QUEUE_NAME).build();
    }

    @Bean
    public Jackson2JsonMessageConverter jsonMessageConverter() {
        // spring-amqp 2.4（Boot 2.7 管理版本）无 setTrustedPackages，白名单经构造器传入
        return new Jackson2JsonMessageConverter("com.minispread.log.mq");
    }

    /**
     * 批量监听容器工厂（覆盖 Boot 默认）
     * Boot 2.7 无 batch-timeout 属性（该属性 Boot 3.0 才有，yml 写法会被静默忽略），
     * 攒批双触发在此 Java 侧配置: 满 batchSize 条或 batchTimeoutMs 超时即交付一批
     */
    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory,
            Jackson2JsonMessageConverter jsonMessageConverter,
            LogMqProperties props) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(jsonMessageConverter);
        factory.setBatchListener(true);
        factory.setConsumerBatchEnabled(true);
        factory.setBatchSize(props.getBatchSize());
        factory.setReceiveTimeout(props.getBatchTimeoutMs());
        factory.setDefaultRequeueRejected(false);  // 转换失败的毒消息直接丢弃不 requeue（防队列头卡死无限重投）
        // Spring AMQP 默认 prefetch=250 < batchSize=500，补 prefetch 否则「够数立即交付」不可达
        factory.setPrefetchCount(props.getBatchSize());
        return factory;
    }
}
