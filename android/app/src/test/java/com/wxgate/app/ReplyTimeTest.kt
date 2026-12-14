package com.wxgate.app

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyTimeTest {
    @Test fun oneInstantUsesTheDeviceZoneEvenAcrossMidnight() {
        val t = Instant.parse("2026-12-08T23:05:00Z")
        val morning = ReplyTime.context(t.atZone(ZoneId.of("Asia/Shanghai")))
        val afternoon = ReplyTime.context(t.atZone(ZoneId.of("America/Los_Angeles")))
        assertTrue(morning.contains("2026-12-09") && morning.contains("07:05 UTC+08:00"))
        assertTrue(afternoon.contains("2026-12-08") && afternoon.contains("15:05 UTC-08:00"))
    }
}
