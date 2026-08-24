package com.minispread.log.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 日志上报消息（生产→队列→消费的载体，Jackson JSON 序列化）
 * 身份解析与字段兜底全部在入队前完成，消费端可直接落库
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LogMessage {

    /** 消息类型: action / share / share-click */
    private String type;

    private Long userId;

    private String visitorId;

    private Long videoId;

    /** 行为类型（type=action 时）: login / exposure / play / click */
    private String action;

    private String shareId;

    /** 分享者用户ID（type=share-click 归因字段） */
    private Long shareUser;

    /** 分享者访客ID（type=share-click 归因字段） */
    private String shareVisitor;

    private String entrySource;

    private Integer scene;

    /** 客户端IP（服务端解析） */
    private String ip;

    /** 上报时间（毫秒时间戳，落库 created_at 用它） */
    private Long ts;
}
