package com.osutablet.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 컨트롤 패드 수신 프로그램(receiver/go/main.go 의 usages)이 읽는 방식 그대로 풀어 본다. */
class UdpTest {
    private fun decode(report: ByteArray): Set<Int> {
        val down = HashSet<Int>()
        for (bit in 0 until 8) if (report[0].toInt() and (1 shl bit) != 0) down += 0xE0 + bit
        for (u in 4 until (Udp.REPORT_SIZE - 1) * 8) if (report[1 + u / 8].toInt() and (1 shl (u % 8)) != 0) down += u
        return down
    }

    @Test fun reportIsTwentyBytes() = assertEquals(20, udpReport(listOf(Keys.Z)).size)

    @Test fun keysRoundTripThroughReceiverDecoding() {
        val codes = setOf(Keys.Z, Keys.X, Keys.ESC, 0x2C, 0xE1)
        assertEquals(codes, decode(udpReport(codes)))
    }

    @Test fun mouseButtonsAreNotKeys() = assertEquals(emptySet<Int>(), decode(udpReport(listOf(Keys.MOUSE_LEFT, Keys.MOUSE_RIGHT))))

    @Test fun discoveryReplyParsesName() {
        val d = byteArrayOf('C'.code.toByte(), 'R'.code.toByte(), 1) + "DESKTOP-PC".toByteArray()
        assertEquals("DESKTOP-PC", Discovery.parseReply(d, d.size))
        assertNull(Discovery.parseReply(byteArrayOf(1, 2, 3), 3))
    }
}
