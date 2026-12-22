package com.michael.roam.engine

import com.michael.roam.model.GeoPoint
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoamPacketTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test fun `bytes match the documented layout`() {
        assertEquals("524d0102", hex(RoamPacket.AskLocation.encode()))
        assertEquals("524d0103efbeadde01", hex(RoamPacket.SosSeen(0xDEADBEEFL, true).encode()))
        assertEquals("524d0101" + "0807060504030201" + "03" + "ff" + "02" + "4a6f" + "6869", hex(RoamPacket.Profile(0x0102030405060708L, 3, null, "Jo", "hi").encode()))
    }

    @Test fun `everything survives a round trip`() {
        for (p in listOf(
            RoamPacket.AskLocation, RoamPacket.SosSeen(0xFFFFFFFEL, false), RoamPacket.SosSeen(5, true),
            RoamPacket.Profile(-1, 9, 0, "Zoë", ""), RoamPacket.Profile(Long.MIN_VALUE, 0, 100, "", "at camp"),
        )) assertEquals(p, RoamPacket.decode(p.encode()))
    }

    @Test fun `long names are cut between characters`() {
        val p = RoamPacket.decode(RoamPacket.Profile(1, 0, 50, "🏕".repeat(10), "é".repeat(50)).encode()) as RoamPacket.Profile
        assertEquals("🏕".repeat(6), p.name)
        assertEquals("é".repeat(30), p.status)
    }

    @Test fun `rubbish is ignored`() {
        val good = RoamPacket.Profile(1, 0, 50, "Jo", "").encode()
        for (n in 0 until good.size) assertNull(RoamPacket.decode(good.copyOf(n)))
        assertNull(RoamPacket.decode("RM hello".toByteArray()))
        assertNull(RoamPacket.decode(byteArrayOf(0x52, 0x4d, 2, 2)))
        assertNull(RoamPacket.decode(byteArrayOf(0x52, 0x4d, 1, 77)))
        assertNull(RoamPacket.decode(byteArrayOf(0x52, 0x4d, 1, 3, 1)))
    }

    @Test fun `sos text reads back`() {
        val at = GeoPoint(34.2257, -77.872)
        assertEquals("SOS Jake 34.225700,-77.872000 #0af \u0007", AlertText.sos("Jake", at, 0xAF))
        assertEquals("SOS Jake no location yet #fff \u0007", AlertText.sos("Jake", null, 0xFFF))
        assertEquals(AlertText.Sos("Jake", at, call = 0xAF), AlertText.parse(AlertText.sos("Jake", at, 0xAF)))
        assertEquals(AlertText.Sos("Jo Ann #2", at, call = 1), AlertText.parse(AlertText.sos("Jo Ann #2", at, 1)))
        assertEquals(AlertText.Sos("Jake", null, call = 2), AlertText.parse(AlertText.sos("Jake", null, 2)))
        assertEquals("without a number", AlertText.Sos("Jake", at), AlertText.parse("SOS Jake 34.225700,-77.872000 \u0007"))
        assertTrue(AlertText.callOf(1_790_000_000_000L) in 0..0xFFF)
        assertEquals(AlertText.Safe("Jake"), AlertText.parse(AlertText.safe("Jake")))
        assertEquals(AlertText.Sos(null, null, "Help at the river"), AlertText.parse("Help at the river\u0007"))
        assertTrue(AlertText.parse("") is AlertText.Sos)
    }

    @Test fun `text is split to fit`() {
        assertEquals(listOf("hi"), splitText("  hi "))
        assertEquals(emptyList<String>(), splitText("   "))
        val long = "word ".repeat(100).trim()
        val parts = splitText(long)
        assertTrue(parts.all { it.toByteArray().size <= MAX_TEXT_BYTES })
        assertEquals(long, parts.joinToString(" "))
        assertArrayEquals("é".repeat(300).toByteArray(), splitText("é".repeat(300)).joinToString("").toByteArray())
    }

    @Test fun checkInPackets() {
        for (r in listOf(RoamPacket.AskOk(4095), RoamPacket.AskOk(1), RoamPacket.Ok(4095, true), RoamPacket.Ok(7, false))) assertEquals(r, RoamPacket.decode(r.encode()))
        assertEquals(null, RoamPacket.decode(RoamPacket.Ok(7, true).encode().copyOf(5)))
    }
}
