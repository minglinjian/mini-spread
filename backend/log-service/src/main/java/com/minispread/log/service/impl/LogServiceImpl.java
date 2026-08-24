package com.minispread.log.service.impl;

import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;
import com.minispread.log.mq.LogMessage;
import com.minispread.log.mq.LogMessageFactory;
import com.minispread.log.mq.LogMessageProducer;
import com.minispread.log.service.LogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * 日志服务实现 — 上报数据入消息队列
 *
 * 不再直写数据库：构造 LogMessage → producer.send（MQ）
 * 落库由 LogBatchConsumer 攒批批量完成；字段兜底在 LogMessageFactory 内
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LogServiceImpl implements LogService {

    private final LogMessageProducer logMessageProducer;

    /**
     * 异步处理行为日志: 构造消息入队（login/exposure/play/click 统一走队列）
     */
    @Override
    @Async
    public void process(Long userId, Long videoId, String action, String visitorId, String ip) {
        LogMessage msg = LogMessageFactory.fromAction(userId, videoId, action, visitorId, ip,
                System.currentTimeMillis());
        if (msg == null) {
            log.warn("action 为空, 忽略");
            return;
        }
        logMessageProducer.send(msg);
        log.debug("行为日志已入队: userId={}, videoId={}, action={}, visitorId={}, ip={}",
                userId, videoId, action, visitorId, ip);
    }

    /**
     * 异步处理分享上报: 构造消息入队（shareId 空 → 忽略，脏数据不入队）
     */
    @Override
    @Async
    public void processShare(Long userId, String visitorId, ShareLogRequest request, String ip) {
        LogMessage msg = LogMessageFactory.fromShare(userId, visitorId, request, ip,
                System.currentTimeMillis());
        if (msg == null) {
            log.warn("分享上报 shareId 为空, 忽略");
            return;
        }
        logMessageProducer.send(msg);
        log.debug("分享日志已入队: userId={}, videoId={}, shareId={}",
                userId, request.getVideoId(), request.getShareId());
    }

    /**
     * 异步处理点击分享卡片上报: 构造消息入队（shareId 空 → 忽略）
     */
    @Override
    @Async
    public void processShareClick(Long userId, String visitorId, ShareClickLogRequest request, String ip) {
        LogMessage msg = LogMessageFactory.fromShareClick(userId, visitorId, request, ip,
                System.currentTimeMillis());
        if (msg == null) {
            log.warn("点击卡片上报 shareId 为空, 忽略");
            return;
        }
        logMessageProducer.send(msg);
        log.debug("点击卡片日志已入队: userId={}, videoId={}, shareId={}, scene={}",
                userId, request.getVideoId(), request.getShareId(), request.getScene());
    }
}
