package com.michael.roam.radio

import org.junit.Assert.*
import org.junit.Test

class RetryTest {
    @Test fun `hands over to Android after one direct try, and goes back to it`() {
        val r = Retry()
        val kinds = (1..6).map { r.patient.also { _ -> r.failed(35_000, false) } }
        assertEquals(listOf(false, true, false, true, false, true), kinds)
        // No long pauses on timers that stop when the phone sleeps.
        assertEquals(1_000L, r.waitMs(false))
        r.worked()
        assertFalse(r.patient)
    }

    @Test fun `backs off only from a radio that fails at once`() {
        val r = Retry()
        val waits = (1..7).map { r.failed(500, false); r.waitMs(false) }
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L), waits)
        r.failed(35_000, false)
        assertEquals(1_000L, r.waitMs(false))
        assertEquals(3_000L, r.waitMs(true))
    }

    @Test fun `a broken pairing slows down but never stops, and good reception clears it`() {
        val r = Retry()
        r.failed(500, true)
        assertFalse(r.pairingBroken)
        r.failed(35_000, false)
        r.failed(500, true)
        assertTrue(r.pairingBroken)
        repeat(100) { r.failed(500, true) }
        assertEquals(Retry.SLOW_MS, r.waitMs(false))
        r.worked()
        assertFalse(r.pairingBroken)
        assertTrue(r.waitMs(false) < 5_000)
    }
}
