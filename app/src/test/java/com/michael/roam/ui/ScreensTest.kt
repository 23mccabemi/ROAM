package com.michael.roam.ui

import android.app.Application
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.michael.roam.model.*
import com.michael.roam.ui.parts.LocalRedNight
import com.michael.roam.ui.parts.Page
import com.michael.roam.ui.parts.Section
import com.michael.roam.ui.parts.SosHold
import com.michael.roam.ui.parts.SwitchLine
import com.michael.roam.ui.parts.nightRed
import com.michael.roam.ui.screens.*
import com.michael.roam.ui.theme.RoamTheme
import com.michael.roam.ui.theme.memberColor
import java.io.File
import kotlin.math.cos
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws every screen to app/build/outputs/roborazzi, so the look can be checked without a phone.
 * Nothing is caught: a screen that crashes fails its test. Dialogs are separate windows and aren't drawn here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class ScreensTest {
    private val out = File("build/outputs/roborazzi").apply { mkdirs() }

    @Before fun granted() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(
            android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION,
            android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.POST_NOTIFICATIONS,
        )
    }

    @After fun reset() = RuntimeEnvironment.setQualifiers("w411dp-h891dp-xxhdpi")

    private fun shot(name: String, theme: ThemeChoice = ThemeChoice.LIGHT, small: Boolean = false, tall: Boolean = false, font: Float = 1f, filter: Boolean = true, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers(if (small) "w360dp-h740dp-xxhdpi" else if (tall) "w411dp-h1700dp-xxhdpi" else "w411dp-h891dp-xxhdpi")
        captureRoboImage(filePath = File(out, "$name.png").path) {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, font), LocalRedNight provides (theme == ThemeChoice.RED), com.michael.roam.ui.parts.LocalStill provides true) {
                RoamTheme(theme) {
                    Surface(Modifier.fillMaxSize().nightRed(filter && theme == ThemeChoice.RED), color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
    }

    private fun both(name: String, tall: Boolean = false, content: @Composable () -> Unit) {
        shot("${name}_light", tall = tall, content = content)
        shot("${name}_dark", ThemeChoice.DARK, tall = tall, content = content)
    }

    /** The whole app, as MainActivity shows it. */
    private fun app(name: String, api: FakeRoam, theme: ThemeChoice = ThemeChoice.LIGHT, small: Boolean = false, font: Float = 1f) {
        api.settings.value = api.settings.value.copy(theme = theme)
        shot(name, theme, small, font = font, filter = false) { RoamRoot(api, FakeSlots, null, {}, { _, _ -> }) }
    }

    @Test fun home() {
        app("home_light", FakeRoam.hikers())
        app("home_dark", FakeRoam.hikers(), ThemeChoice.DARK)
        app("home_red", FakeRoam.hikers(), ThemeChoice.RED)
        app("home_festival_lost_light", FakeRoam.festival())
        app("home_festival_lost_dark", FakeRoam.festival(), ThemeChoice.DARK)
        app("home_small", FakeRoam.hikers(), small = true)
        app("home_small_font15", FakeRoam.hikers(), small = true, font = 1.5f)
        app("home_small_font20", FakeRoam.hikers(), small = true, font = 2f)
    }

    @Test fun homeStates() {
        app("home_alone", FakeRoam.hikers().apply { members.value = emptyList(); places.value = emptyList(); radio.value = RadioStatus() })
        app("home_asking", FakeRoam.hikers().apply { request.value = LocationRequest(System.currentTimeMillis(), 5, setOf(FakeRoam.ANA, FakeRoam.DEV, FakeRoam.WREN)) })
        app("home_hidden_location", FakeRoam.hikers().apply { me.value = me.value.copy(sharing = false) })
        app("home_same_person", FakeRoam.hikers().apply { samePerson.value = members.value[1] to members.value[1].copy(node = 5, name = "Dev B") })
        app("home_other_sos", FakeRoam.hikers().apply { crewSos.value = listOf(anaSos(this).copy(silenced = true, iAmComing = true)) })
    }

    @Test fun homeWithoutLocationPermission() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).denyPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)
        app("home_no_location", FakeRoam.hikers().apply { me.value = me.value.copy(fix = null, locationProblem = LocationProblem.NO_PERMISSION) })
    }

    @Test fun peopleList() = shot("people_rows") {
        val api = remember { FakeRoam.hikers() }
        androidx.compose.foundation.layout.Column {
            byDistance(api.members.value, api.me.value.fix).forEach { PersonRow(it, whereIs(api.me.value.fix, it.fix, Units.FEET_MILES), System.currentTimeMillis()) {} }
        }
    }

    @Test fun person() {
        val api = FakeRoam.hikers()
        both("person_no_compass") { PersonScreen(api, FakeRoam.ANA, {}, {}, {}) }
        val turned = FakeRoam.hikers().apply { me.value = me.value.copy(headingDeg = 80f) }
        both("person_compass") { PersonScreen(turned, FakeRoam.DEV, {}, {}, {}) }
        shot("person_close") { PersonScreen(api, FakeRoam.WREN, {}, {}, {}) }
        shot("person_no_position") { PersonScreen(api, FakeRoam.THEO, {}, {}, {}) }
        shot("person_details", tall = true) { PersonScreen(api, FakeRoam.LUIS, {}, {}, {}) }
        shot("person_small_font20", small = true, font = 2f) { PersonScreen(api, FakeRoam.ANA, {}, {}, {}) }
        shot("person_gone") { PersonScreen(api, 1, {}, {}, {}) }
    }

    @Test fun messages() {
        val api = FakeRoam.hikers()
        both("messages") { MessagesScreen(api, store(), SosHold(), {}, {}, {}) }
    }

    @Test fun thread() {
        val api = FakeRoam.hikers()
        both("thread", tall = true) { ChatScreen(api, GROUP, store(), true, {}, {}, {}) }
        shot("thread_red", ThemeChoice.RED) { ChatScreen(api, GROUP, store(), true, {}, {}, {}) }
        shot("thread_private") { ChatScreen(api, FakeRoam.ANA, store(), true, {}, {}, {}) }
        shot("thread_private_no_key") { ChatScreen(api, FakeRoam.THEO, store(), true, {}, {}, {}) }
        val festival = FakeRoam.festival()
        shot("thread_waiting") { ChatScreen(festival, GROUP, store(), true, {}, {}, {}) }
        shot("thread_small_font15", small = true, font = 1.5f) { ChatScreen(api, GROUP, store(), true, {}, {}, {}) }
        shot("thread_small_font20", small = true, font = 2f) { ChatScreen(api, GROUP, store(), true, {}, {}, {}) }
        shot("thread_near_limit") {
            val s = store().apply { setDraft(GROUP, "The trail past the second boardwalk is under water, so turn around at the bench and take the road back to the marina. It adds about twenty minutes but it's dry the whole way there") }
            ChatScreen(api, GROUP, s, true, {}, {}, {})
        }
        store().setDraft(GROUP, "")
    }

    @Test fun places() {
        val api = FakeRoam.hikers()
        both("mark_place", tall = true) { MarkScreen(api, GeoPoint(34.0502, -77.9010), {}, {}) }
        val lost = FakeRoam.hikers().apply { me.value = me.value.copy(fix = null) }
        shot("mark_place_no_fix") { MarkScreen(lost, null, {}, {}) }
        shot("place") { PlaceScreen(api, 71, {}, {}) }
    }

    private fun anaSos(api: FakeRoam): CrewSos {
        val now = System.currentTimeMillis()
        return CrewSos(FakeRoam.ANA, "Ana Whitfield", now - 3 * 60_000, now - 40_000, api.members.value[0].fix)
    }

    @Test fun sos() {
        val now = System.currentTimeMillis()
        val api = FakeRoam.hikers()
        both("sos_send") { SosSendScreen(api, SosHold(), {}, {}) }
        shot("sos_send_holding") { SosSendScreen(api, SosHold().apply { progress = 0.6f }, {}, {}) }
        shot("sos_send_small_font20", small = true, font = 2f) { SosSendScreen(api, SosHold(), {}, {}) }

        fun mine(sos: MySos, lost: Boolean = false) = FakeRoam.hikers().apply { mySos.value = sos; if (lost) radio.value = radio.value.copy(state = LinkState.LOST) }
        val waiting = mine(MySos(now), lost = true)
        val sent = mine(MySos(now - 90_000, now - 20_000, 3))
        val coming = mine(MySos(now - 300_000, now - 20_000, 9, true, listOf("Ana Whitfield", "Dev"), listOf("Dev")))
        shot("my_sos_waiting") { MySosScreen(waiting, {}, {}) }
        shot("my_sos_sent") { MySosScreen(sent, {}, {}) }
        both("my_sos_coming") { MySosScreen(coming, {}, {}) }
        shot("my_sos_small_font15", small = true, font = 1.5f) { MySosScreen(coming, {}, {}) }
        shot("my_sos_small_font20", small = true, font = 2f) { MySosScreen(coming, {}, {}) }

        fun incoming() = FakeRoam.hikers().apply { crewSos.value = listOf(anaSos(this)); me.value = me.value.copy(headingDeg = 20f) }
        app("incoming_sos_light", incoming())
        app("incoming_sos_dark", incoming(), ThemeChoice.DARK)
        app("incoming_sos_red", incoming(), ThemeChoice.RED)
        app("incoming_sos_small_font15", incoming(), small = true, font = 1.5f)
        app("incoming_sos_small_font20", incoming(), small = true, font = 2f)
        app("incoming_sos_no_position", incoming().apply { crewSos.value = crewSos.value.map { it.copy(fix = null) } })
        val answered = incoming().apply { crewSos.value = crewSos.value.map { it.copy(silenced = true, iAmComing = true) } }
        shot("sos_from_answered") { SosFromScreen(answered, FakeRoam.ANA, {}, {}, {}) }
    }

    @Test fun group() {
        val api = FakeRoam.hikers()
        both("group", tall = true) { GroupScreen(api, {}, {}, {}) }
    }

    @Test fun radio() {
        fun with(change: (RadioStatus) -> RadioStatus) = FakeRoam.hikers().apply { radio.value = change(radio.value) }
        val none = FakeRoam.hikers().apply {
            radio.value = RadioStatus()
            found.value = listOf(FoundRadio("A", "Meshtastic_a4c8", -52, true), FoundRadio("B", "Meshtastic_1c9c", -74, false), FoundRadio("C", "WisMesh Pocket f3d0", -92, false))
        }
        fun state(name: String, api: FakeRoam, tall: Boolean = false) = shot(name, tall = tall) { RadioScreen(api, {}) }
        val ready = with { it }
        both("radio_ready") { RadioScreen(ready, {}) }
        state("radio_find", none)
        state("radio_connecting", with { it.copy(state = LinkState.CONNECTING) })
        state("radio_set_up", with { it.copy(crewChannelActive = false) })
        state("radio_region", with { it.copy(regionNeeded = true) }, tall = true)
        state("radio_lost", with { it.copy(state = LinkState.LOST) })
        state("radio_bluetooth_off", with { it.copy(state = LinkState.BLUETOOTH_OFF) })
    }

    @Test fun settings() {
        val api = FakeRoam.hikers()
        both("settings", tall = true) { SettingsScreen(api, FakeSlots, {}, {}) }
        shot("settings_small_font20", small = true, font = 2f) { SettingsScreen(api, FakeSlots, {}, {}) }
        shot("about", tall = true) { AboutScreen {} }
        val back = FakeRoam.hikers().apply { me.value = me.value.copy(status = "Heading back") }
        both("you") { YouScreen(back) {} }
    }

    @Test fun firstRun() {
        app("first_name", FakeRoam.newUser())
        app("first_group", FakeRoam.newUser().apply { me.value = me.value.copy(name = "Michael") })
        app("first_group_dark", FakeRoam.newUser().apply { me.value = me.value.copy(name = "Michael") }, ThemeChoice.DARK)
        val new = FakeRoam.newUser()
        val noRadio = FakeRoam.hikers().apply { radio.value = RadioStatus() }
        val done = FakeRoam.hikers()
        shot("first_join") { Page("Join a group", {}) { JoinOptions(new) {} } }
        shot("first_radio") { RadioStep(noRadio) {} }
        shot("first_radio_done") { RadioStep(done) {} }
    }

    private fun store() = UiStore(ApplicationProvider.getApplicationContext())
}

class FakeControl : MapControl {
    override var following = false
    override val center: GeoPoint? = null
    val went = mutableListOf<GeoPoint>()
    override fun goTo(point: GeoPoint, zoom: Double) { went += point }
    override fun fit(points: List<GeoPoint>) {}
}

val FakeSlots = Slots(
    control = { remember { FakeControl() } },
    map = { scene, modifier -> DrawnMap(scene, modifier) },
    offlineMaps = { _, _, back -> Page("Offline maps", back) {} },
    updateSection = { auto, onAuto ->
        Section("App updates")
        SwitchLine("Update automatically", "Stand-in for the update section", auto, onAuto)
    },
    updateBanner = {},
)

/** A stand-in for the native map: water, a road, contours, and people where they'd be. */
@Composable
private fun DrawnMap(s: MapScene, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium.copy(color = if (s.dark) Color(0xFFE5EBEC) else Color(0xFF151C1F))
    val land = if (s.dark) Color(0xFF1A2220) else Color(0xFFE9EDE2)
    val water = if (s.dark) Color(0xFF13262E) else Color(0xFFBFD9E3)
    val line = if (s.dark) Color(0xFF2B3632) else Color(0xFFD3D9C6)
    val road = if (s.dark) Color(0xFF3A4542) else Color.White
    Canvas(modifier.background(land)) {
        val w = size.width
        val h = size.height
        drawPath(Path().apply { moveTo(0f, 0f); lineTo(w * .3f, 0f); cubicTo(w * .1f, h * .3f, w * .35f, h * .5f, w * .12f, h); lineTo(0f, h); close() }, water)
        for (i in 1..7) drawCircle(line, w * .11f * i, Offset(w * .72f, h * .38f), style = Stroke(1.5.dp.toPx()))
        drawPath(Path().apply { moveTo(w * .45f, 0f); cubicTo(w * .6f, h * .3f, w * .4f, h * .5f, w * .7f, h) }, road, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
        val me = s.me.fix?.point ?: return@Canvas
        val mid = Offset(w / 2, h * .42f)
        val scale = w / 0.016
        fun at(p: GeoPoint) = Offset((mid.x + (p.lon - me.lon) * cos(Math.toRadians(me.lat)) * scale).toFloat(), (mid.y - (p.lat - me.lat) * scale).toFloat())
        s.places.forEach { p -> val o = at(p.point); drawRect(Color(0xFF14566E), o - Offset(7.dp.toPx(), 7.dp.toPx()), androidx.compose.ui.geometry.Size(14.dp.toPx(), 14.dp.toPx())); drawText(measurer, p.name, o + Offset(12.dp.toPx(), -8.dp.toPx()), style) }
        s.members.forEach { m ->
            val o = at(m.fix?.point ?: return@forEach)
            if (o.x < 0 || o.y < 0 || o.x > w - 90.dp.toPx() || o.y > h - 30.dp.toPx()) return@forEach
            drawCircle(Color.White, 14.dp.toPx(), o); drawCircle(memberColor(m.color).first, 12.dp.toPx(), o)
            drawText(measurer, m.name.substringBefore(' '), o + Offset(18.dp.toPx(), -8.dp.toPx()), style)
        }
        drawCircle(Color.White, 10.dp.toPx(), mid); drawCircle(Color(0xFF14566E), 7.dp.toPx(), mid)
    }
}
