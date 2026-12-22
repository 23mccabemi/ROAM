package com.michael.roam.engine

import android.app.Application
import com.michael.roam.model.*
import com.michael.roam.radio.LoraInfo
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Every field has to come back after the app is killed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StoreTest {
    @Test fun `everything comes back`() {
        val context = RuntimeEnvironment.getApplication()
        Store(context).apply {
            save(Saved(name = "gone")); save(FullData.saved)
            put(FullData.member); put(FullData.message); put(FullData.place); put(FullData.sos); put(FullData.cell); put(FullData.cell.copy(id = 1)); deleteReach(1)
            put(FullData.message.copy(id = 1)); deleteMessage(1)
            flush(); close()
        }
        val again = Store(context)
        assertEquals(FullData.saved, again.load())
        assertEquals(listOf(FullData.member), again.members())
        assertEquals(listOf(FullData.message), again.messages())
        assertEquals(listOf(FullData.place), again.places())
        assertEquals(listOf(FullData.sos), again.crewSos())
        assertEquals(listOf(FullData.cell), again.reach())
        again.wipeReach(); again.flush()
        assertEquals(0, again.reach().size); assertEquals(1, again.members().size)
        again.put(FullData.cell); again.wipeCrewData(); again.flush()
        assertEquals(0, again.reach().size + again.members().size + again.messages().size + again.places().size + again.crewSos().size)
        assertEquals(FullData.saved, again.load())
        again.close()
    }
}

/** One of everything, with nothing left at its default. */
object FullData {
    private val point = GeoPoint(34.2257, -77.872)
    private val fix = Fix(point, 1_790_000_000_123L, 4.5f, 12)
    private val lora = LoraInfo(true, 3, 1, 5, 20)
    val member = Member(0xFFFFFFFEL, "Ana \"A\" Ruiz", Long.MIN_VALUE, 3, "at camp", fix, 5, 80, 70, 2, -7.25f, true, true, moving = true)
    val cell = ReachCell(-3_785_000_346L, point, 2, 1, 9)
    val message = Message(
        7, 0xFFFFFFFFL, GROUP, 0xA1, "Ana", 2, true, "back\\slash, {braces} and 🏕", 9, MessageKind.PLACE, Delivery.FAILED, "No.", 4,
        mapOf("👍" to listOf("Bo", "Cy")), point, 11,
    )
    val place = Place(11, PlaceKind.CAMP, "Camp", point, 0xA1, "Ana", 3, 4)
    val sos = CrewSos(0xB2, "Bo", 1, 2, fix, true, true)
    val saved = Saved(
        "Ana", 4, "here", false, Settings(LocationPace.SAVER, ThemeChoice.RED, BaseMap.SATELLITE, Units.METRIC, false, false, 805, 60, true, false), -5, 0xA1, "AA:BB", true,
        SavedCrew("Ridge", "key==", "chan", lora, true, "link=="), mapOf("AA:BB" to SavedChannel(1, "Home", "psk==", 13, "raw==", lora, 2)),
        mapOf(GROUP to 5L, 0xB2L to 6L), setOf(GROUP), MySos(1, 2, 3, true, listOf("Bo"), listOf("Bo"), fix, "No region."), 2, 8, true, SafeOwed(9, 2, 3),
        mapOf(0xB2L to 7L), mapOf(0xA1L to 9L), setOf(1L to 2L), setOf(12L), listOf(place), "1|2|\"x\"", 4, point, 5, fix,
        CheckIn(4095, 0xB2, "Bo", true, 5, mapOf(0xC3L to CheckAnswer(false, 6), 0xD4L to CheckAnswer(true, 7)), CheckAnswer(true, 8), true, 9),
    )
}
