package com.minispread.log.mq;

import com.minispread.log.mapper.LoginLogMapper;
import com.minispread.log.mapper.ShareClickLogMapper;
import com.minispread.log.mapper.ShareLogMapper;
import com.minispread.log.mapper.VideoActionLogMapper;
import com.minispread.log.redis.ExposureRedis;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量落库 — 分流后的四组实体各执行一次多值 INSERT，曝光 ZSet 批量写
 * @Transactional 整批原子: 任一组失败全回滚（供消费端重试）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BatchLogWriter {

    private final LoginLogMapper loginLogMapper;
    private final VideoActionLogMapper videoActionLogMapper;
    private final ShareLogMapper shareLogMapper;
    private final ShareClickLogMapper shareClickLogMapper;
    private final ExposureRedis exposureRedis;

    /** 批量落库 + 曝光 ZSet；抛异常 = 整批失败（事务回滚），由调用方决定重试/丢弃 */
    @Transactional(rollbackFor = Exception.class)
    public void write(List<LogMessage> messages) {
        // 空批次直接返回（null 防御）
        if (messages == null || messages.isEmpty()) {
            return;
        }
        // 畸形消息防御（防 grouper NPE）: 缺 type/ts 的消息跳过（聚合计数告警，防逐条刷屏）
        List<LogMessage> valid = new ArrayList<>();
        int malformed = 0;
        for (LogMessage m : messages) {
            if (m == null || m.getType() == null || m.getTs() == null) {
                malformed++;
                continue;
            }
            valid.add(m);
        }
        if (malformed > 0) {
            log.warn("本批畸形消息 {} 条, 忽略（缺 type/ts）", malformed);
        }
        if (valid.isEmpty()) {
            return;
        }
        LogMessageGrouper.Groups g = LogMessageGrouper.group(valid);
        if (!g.getLoginLogs().isEmpty()) {
            loginLogMapper.batchInsert(g.getLoginLogs());
        }
        if (!g.getVideoActionLogs().isEmpty()) {
            videoActionLogMapper.batchInsert(g.getVideoActionLogs());
        }
        if (!g.getShareLogs().isEmpty()) {
            shareLogMapper.batchInsert(g.getShareLogs());
        }
        if (!g.getShareClickLogs().isEmpty()) {
            shareClickLogMapper.batchInsert(g.getShareClickLogs());
        }
        if (!g.getExposures().isEmpty()) {
            // 曝光 ZSet 在落库成功后写（Redis 失败内部已告警降级，不影响本批 ACK）
            exposureRedis.recordBatch(g.getExposures());
        }
    }
}
