package com.minispread.log.mq;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class LogMessageGrouperTest {

    private LogMessage msg(String type, String action, Long videoId) {
        return new LogMessage(type, 1L, "vis", videoId, action,
                null, null, null, null, null, "ip", 1755012345000L);
    }

    @Test
    void login分流到loginLogs() {
        LogMessageGrouper.Groups g = LogMessageGrouper.group(
                Arrays.asList(msg(LogMessageFactory.TYPE_ACTION, "login", null)));
        assertEquals(1, g.getLoginLogs().size());
        assertTrue(g.getVideoActionLogs().isEmpty());
        assertEquals("vis", g.getLoginLogs().get(0).getVisitorId());
    }

    @Test
    void exposure分流到videoActionLogs并收集曝光() {
        LogMessageGrouper.Groups g = LogMessageGrouper.group(
                Arrays.asList(msg(LogMessageFactory.TYPE_ACTION, "exposure", 5L)));
        assertEquals(1, g.getVideoActionLogs().size());
        assertEquals(1, g.getExposures().size());
        assertEquals(Long.valueOf(5L), g.getVideoActionLogs().get(0).getVideoId());
    }

    @Test
    void play不收集曝光() {
        LogMessageGrouper.Groups g = LogMessageGrouper.group(
                Arrays.asList(msg(LogMessageFactory.TYPE_ACTION, "play", 5L)));
        assertTrue(g.getExposures().isEmpty());
        assertEquals(1, g.getVideoActionLogs().size());
    }

    @Test
    void share和shareClick分流() {
        LogMessage share = new LogMessage(LogMessageFactory.TYPE_SHARE, 1L, "v", 5L, null,
                "sid", null, null, "", 1008, "ip", 1755012345000L);
        LogMessage click = new LogMessage(LogMessageFactory.TYPE_SHARE_CLICK, 1L, "v", 5L, null,
                "sid", 9L, "sv", "", 1007, "ip", 1755012345000L);
        LogMessageGrouper.Groups g = LogMessageGrouper.group(Arrays.asList(share, click));
        assertEquals(1, g.getShareLogs().size());
        assertEquals(1, g.getShareClickLogs().size());
        assertEquals("sv", g.getShareClickLogs().get(0).getShareVisitor());
    }

    @Test
    void createdAt来自消息ts() {
        long ts = 1755012345000L;
        LogMessageGrouper.Groups g = LogMessageGrouper.group(
                Arrays.asList(msg(LogMessageFactory.TYPE_ACTION, "play", 5L)));
        LocalDateTime expect = LocalDateTime.ofInstant(Instant.ofEpochMilli(ts), ZoneId.systemDefault());
        assertEquals(expect, g.getVideoActionLogs().get(0).getCreatedAt());
    }

    @Test
    void 未知type忽略() {
        LogMessageGrouper.Groups g = LogMessageGrouper.group(
                Arrays.asList(msg("unknown", "play", 5L)));
        assertTrue(g.getLoginLogs().isEmpty() && g.getVideoActionLogs().isEmpty()
                && g.getShareLogs().isEmpty() && g.getShareClickLogs().isEmpty()
                && g.getExposures().isEmpty());
    }
}
