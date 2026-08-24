package com.minispread.log.mq;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LogMqPropertiesTest {

    @Test
    void 默认值校验通过() {
        LogMqProperties p = new LogMqProperties();
        assertDoesNotThrow(p::validate);
    }

    @Test
    void retryTimes为负_启动失败() {
        LogMqProperties p = new LogMqProperties();
        p.setRetryTimes(-1);
        assertThrows(IllegalStateException.class, p::validate);
    }

    @Test
    void batchSize为0_启动失败() {
        LogMqProperties p = new LogMqProperties();
        p.setBatchSize(0);
        assertThrows(IllegalStateException.class, p::validate);
    }

    @Test
    void batchTimeoutMs为0_启动失败() {
        LogMqProperties p = new LogMqProperties();
        p.setBatchTimeoutMs(0);
        assertThrows(IllegalStateException.class, p::validate);
    }
}
