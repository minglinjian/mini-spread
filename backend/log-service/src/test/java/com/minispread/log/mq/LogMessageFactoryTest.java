package com.minispread.log.mq;

import com.minispread.log.dto.ShareClickLogRequest;
import com.minispread.log.dto.ShareLogRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LogMessageFactoryTest {

    @Test
    void fromAction_正常映射() {
        LogMessage m = LogMessageFactory.fromAction(1L, 2L, "play", "vis", "1.2.3.4", 1000L);
        assertEquals(LogMessageFactory.TYPE_ACTION, m.getType());
        assertEquals(Long.valueOf(1L), m.getUserId());
        assertEquals(Long.valueOf(2L), m.getVideoId());
        assertEquals("play", m.getAction());
        assertEquals("vis", m.getVisitorId());
        assertEquals("1.2.3.4", m.getIp());
        assertEquals(Long.valueOf(1000L), m.getTs());
    }

    @Test
    void fromAction_action为空_返回null() {
        assertNull(LogMessageFactory.fromAction(1L, 2L, null, "vis", "ip", 1000L));
        assertNull(LogMessageFactory.fromAction(1L, 2L, "", "vis", "ip", 1000L));
    }

    @Test
    void fromAction_videoId兜底为0() {
        LogMessage m = LogMessageFactory.fromAction(1L, null, "exposure", "vis", "ip", 1000L);
        assertEquals(Long.valueOf(0L), m.getVideoId());
        LogMessage m2 = LogMessageFactory.fromAction(1L, -5L, "exposure", "vis", "ip", 1000L);
        assertEquals(Long.valueOf(0L), m2.getVideoId());
    }

    @Test
    void fromShare_shareId为空_返回null() {
        ShareLogRequest blank = new ShareLogRequest();
        blank.setShareId("");
        assertNull(LogMessageFactory.fromShare(1L, "vis", blank, "ip", 1000L));
        assertNull(LogMessageFactory.fromShare(1L, "vis", null, "ip", 1000L));
    }

    @Test
    void fromShare_字段映射与兜底() {
        ShareLogRequest req = new ShareLogRequest();
        req.setVideoId(null);
        req.setShareId("sid");
        req.setEntrySource(null);
        req.setScene(1008);
        LogMessage m = LogMessageFactory.fromShare(1L, "vis", req, "ip", 1000L);
        assertEquals(LogMessageFactory.TYPE_SHARE, m.getType());
        assertEquals(Long.valueOf(0L), m.getVideoId());
        assertEquals("", m.getEntrySource());
        assertEquals(Integer.valueOf(1008), m.getScene());
        assertEquals("sid", m.getShareId());
    }

    @Test
    void fromShareClick_字段映射() {
        ShareClickLogRequest req = new ShareClickLogRequest();
        req.setVideoId(3L);
        req.setShareId("sid");
        req.setShareUser(4L);
        req.setShareVisitor("sv");
        req.setEntrySource("share_card");
        LogMessage m = LogMessageFactory.fromShareClick(0L, "cv", req, "ip", 1000L);
        assertEquals(LogMessageFactory.TYPE_SHARE_CLICK, m.getType());
        assertEquals(Long.valueOf(0L), m.getUserId());
        assertEquals("cv", m.getVisitorId());
        assertEquals(Long.valueOf(4L), m.getShareUser());
        assertEquals("sv", m.getShareVisitor());
        assertEquals(Long.valueOf(3L), m.getVideoId());
    }

    @Test
    void fromShareClick_request为null_返回null() {
        assertNull(LogMessageFactory.fromShareClick(0L, "cv", null, "ip", 1000L));
    }

    @Test
    void fromShareClick_shareVisitor为null_空串兜底() {
        ShareClickLogRequest req = new ShareClickLogRequest();
        req.setShareId("sid");
        req.setShareVisitor(null);
        LogMessage m = LogMessageFactory.fromShareClick(0L, "cv", req, "ip", 1000L);
        assertEquals("", m.getShareVisitor());
    }

    @Test
    void fromAction_超长action按列宽截断32() {
        LogMessage m = LogMessageFactory.fromAction(1L, 2L, repeat("a", 200), "vis", "ip", 1000L);
        assertEquals(32, m.getAction().length());
        assertEquals(repeat("a", 32), m.getAction());
    }

    @Test
    void fromShare_超长shareId与entrySource按列宽截断() {
        ShareLogRequest req = new ShareLogRequest();
        req.setShareId(repeat("s", 100));
        req.setEntrySource(repeat("e", 100));
        LogMessage m = LogMessageFactory.fromShare(1L, "vis", req, "ip", 1000L);
        assertEquals(64, m.getShareId().length());
        assertEquals(32, m.getEntrySource().length());
    }

    @Test
    void 超长visitorId与ip按列宽截断64() {
        LogMessage m = LogMessageFactory.fromAction(1L, 2L, "play",
                repeat("v", 100), repeat("i", 100), 1000L);
        assertEquals(64, m.getVisitorId().length());
        assertEquals(64, m.getIp().length());
    }

    /** 构造 n 个 s 拼接的字符串（Java 8 无 String.repeat） */
    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(s);
        }
        return sb.toString();
    }
}
