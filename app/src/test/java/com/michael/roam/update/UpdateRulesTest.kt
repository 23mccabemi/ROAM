package com.michael.roam.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRulesTest {
    private val base = "https://github.com/23mccabemi/ROAM/releases/download/v2.0.57/"
    private fun assets(root: String = base) = listOf(Asset("roam.apk.sha256", root + "roam.apk.sha256", 65), Asset("roam.apk", root + "roam.apk", 30_000_000))

    @Test fun tags() {
        assertEquals(57L, codeOf("v2.0.57"))
        for (t in listOf("2.0.57", "v2.0.", "v2.0.57-beta", "v1.0.57", "v2.0.0", "v2.0.99999999999", "", "latest")) assertNull(t, codeOf(t))
    }

    @Test fun releases() {
        val r = releaseOf("v2.0.57", "Fix the map", assets())!!
        assertEquals(57L, r.code)
        assertEquals("2.0.57", r.version)
        assertEquals("roam.apk", r.apk.name)
        assertEquals("roam.apk.sha256", r.sha.name)
        assertNull("no hash file", releaseOf("v2.0.57", "", assets().drop(1)))
        assertNull("another site", releaseOf("v2.0.57", "", assets("https://example.com/")))
        assertNull(releaseOf("old", "", assets()))
    }

    @Test fun notes() {
        assertEquals("Faster map\n\nPins no longer overlap", tidyNotes("Faster map\r\n\r\n\r\n\r\nPins no longer overlap\n\nCo-Authored-By: Someone <a@b.c>\n"))
        assertEquals("", tidyNotes("Signed-off-by: x"))
        assertTrue(tidyNotes("word ".repeat(400)).length <= 701)
    }

    @Test fun hashes() {
        val h = "a".repeat(64)
        assertEquals(h, hashOf("$h\n"))
        assertEquals(h, hashOf("${h.uppercase()}  roam.apk"))
        assertNull(hashOf(""))
        assertNull(hashOf("<html>"))
    }

    @Test fun steps() {
        assertEquals(Step.UP_TO_DATE, nextStep(5, 5, null, byHand = true, free = true))
        assertEquals(Step.UP_TO_DATE, nextStep(4, 5, null, byHand = false, free = true))
        assertEquals(Step.DOWNLOAD, nextStep(6, 5, null, byHand = false, free = true))
        assertEquals(Step.OFFER, nextStep(6, 5, null, byHand = false, free = false))
        assertEquals(Step.DOWNLOAD, nextStep(6, 5, null, byHand = true, free = false))
        assertEquals(Step.READY, nextStep(6, 5, 6, byHand = true, free = true))
        assertEquals("a newer one replaces the one waiting", Step.DOWNLOAD, nextStep(7, 5, 6, byHand = false, free = true))
    }

    @Test fun whenToLook() {
        val h = 3_600_000L
        val now = 1_000 * h
        assertTrue(due(0, now, 0))
        assertFalse(due(now - 5 * h, now, 0))
        assertTrue(due(now - 7 * h, now, 0))
        assertFalse("GitHub asked for a pause", due(now - 7 * h, now, now + h / 2))
        assertTrue("clock was set back", due(now + 50 * h, now, now + 50 * h))
    }

    @Test fun problems() {
        val all = listOf(404, 403, 500, 418).map { problemFor(it, null, 0) }
        assertEquals(4, all.toSet().size)
        assertEquals("GitHub is busy. Try again in 10 minutes.", problemFor(403, 600, 0))
        assertEquals("GitHub is busy. Try again in an hour.", problemFor(429, 5, 600_000))
    }

    @Test fun onlyTheRealThingInstalls() {
        val key = setOf("k")
        fun check(hash: Boolean = true, name: String? = "a", code: Long = 6, tag: Long = 6, signers: Set<String> = key) = rejectReason(hash, name, "a", code, tag, 5, signers, key)
        assertNull(check())
        assertNotNull(check(hash = false))
        assertNotNull(check(name = "b"))
        assertNotNull(check(name = null))
        assertNotNull(check(code = 7))
        assertNotNull(check(code = 5, tag = 5))
        assertNotNull(check(signers = setOf("other")))
        assertNotNull(check(signers = emptySet()))
    }
}
