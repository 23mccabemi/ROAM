package com.michael.roam.engine

import com.michael.roam.model.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PracticeTest {
    private val time = FakeTime()
    private val phone = Phone(time, "Ana", 0xA1)

    private fun practice() = PracticeRoam(phone.engine.me, Settings(), time, CoroutineScope(SupervisorJob() + time)).also { time.settle() }

    @Test fun `nothing in practice reaches the radio, the storage or an alarm`() {
        phone.engine.setProfile("Ana", 1); phone.engine.createCrew("Ridge"); time.settle()
        phone.connect(); phone.engine.setUpRadio(); phone.at(34.0, -77.0); time.advance(MINUTE)
        val sent = phone.radio.sent.size
        val saved = phone.store.saved
        val p = practice()
        p.send(GROUP, "hello"); p.send(1, "psst"); p.askEveryone(); p.askLocation(1); p.setFinding(2); p.seek(3); p.askLight(3); p.startCheckIn(); p.startSos()
        p.addPlace(PlaceKind.WARNING, "x", GeoPoint(34.0, -77.0), 1); p.setStatus("x"); p.setSharing(false); p.setProfile("Zed", 5); p.leaveCrew(); p.disconnect()
        p.changeSettings { it.copy(theme = ThemeChoice.LIGHT, farMeters = 300) }
        time.advance(MINUTE)
        assertEquals(sent, phone.radio.sent.size)
        assertNull(phone.nearby.shouting); assertNull(phone.nearby.heard)
        assertEquals(LightState.LIT, p.closeBy.value?.light)
        assertEquals(saved, phone.store.saved)
        assertTrue(phone.store.messages.isEmpty() && phone.store.members.isEmpty() && phone.store.places.isEmpty())
        assertTrue(phone.alerts.buzzed.isEmpty() && phone.alerts.notes.isEmpty() && !phone.alerts.alarm)
        assertNull("no pretend SOS either", p.mySos.value)
        assertEquals("", p.crew.value?.inviteLink)
    }

    @Test fun `the pretend group answers and moves`() {
        val p = practice()
        val before = p.members.value.first { it.node == 1L }.fix!!
        p.send(GROUP, "hello"); p.startCheckIn(); time.advance(MINUTE)
        val chat = p.messages(GROUP).value
        assertEquals(Delivery.RELAYED, chat.first { it.mine }.delivery)
        assertTrue(!chat.last().mine)
        assertEquals("one stays silent, so that can be seen too", 4, p.checkIn.value?.answers?.size)
        val after = p.members.value.first { it.node == 1L }.fix!!
        assertTrue(metersBetween(before.point, after.point) > 20)
        p.setFinding(5); time.advance(5 * SECOND)
        assertEquals(FindStep.NO_ANSWER, p.finding.value?.step)
    }
}
