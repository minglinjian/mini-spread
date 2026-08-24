package com.minispread.log.redis;

import com.minispread.log.mq.LogMessage;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExposureRedisGroupTest {

    private LogMessage exposure(Long userId, String visitorId, Long videoId) {
        return new LogMessage("action", userId, visitorId, videoId, "exposure",
                null, null, null, null, null, "ip", 2000L);
    }

    @Test
    void user优先于visitor() {
        Map<String, Map<String, Double>> g = ExposureRedis.groupExposures(
                Arrays.asList(exposure(1L, "vis", 5L)));
        assertTrue(g.containsKey("user:exposure:1"));
        assertFalse(g.containsKey("visitor:exposure:vis"));
    }

    @Test
    void 无user用visitor() {
        Map<String, Map<String, Double>> g = ExposureRedis.groupExposures(
                Arrays.asList(exposure(0L, "vis", 5L)));
        assertTrue(g.containsKey("visitor:exposure:vis"));
    }

    @Test
    void 同key多视频聚合_score为秒级ts() {
        Map<String, Map<String, Double>> g = ExposureRedis.groupExposures(
                Arrays.asList(exposure(1L, "", 5L), exposure(1L, "", 7L)));
        Map<String, Double> members = g.get("user:exposure:1");
        assertEquals(2, members.size());
        assertEquals(2.0, members.get("5"), 1e-9);
        assertEquals(2.0, members.get("7"), 1e-9);
    }

    @Test
    void 非法videoId跳过() {
        Map<String, Map<String, Double>> g = ExposureRedis.groupExposures(
                Arrays.asList(exposure(1L, "", null), exposure(1L, "", 0L), exposure(1L, "", 6L)));
        assertEquals(1, g.get("user:exposure:1").size());
    }

    @Test
    void 身份缺失跳过() {
        Map<String, Map<String, Double>> g = ExposureRedis.groupExposures(
                Arrays.asList(exposure(0L, "", 5L)));
        assertTrue(g.isEmpty());
    }
}
