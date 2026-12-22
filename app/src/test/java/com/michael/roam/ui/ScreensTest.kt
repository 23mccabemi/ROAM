package com.michael.roam.ui

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.michael.roam.map.BubblePreview
import com.michael.roam.model.*
import com.michael.roam.ui.parts.LocalRedNight
import com.michael.roam.ui.parts.Page
import com.michael.roam.ui.parts.CardGroup
import com.michael.roam.ui.parts.SosHold
import com.michael.roam.ui.parts.SwitchLine
import com.michael.roam.ui.parts.nightRed
import com.michael.roam.ui.screens.*
import com.michael.roam.ui.theme.RoamTheme
import java.io.File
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

    @Test fun personCard() {
        both("person_card") {
            val api = remember { FakeRoam.hikers() }
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                HomePreview(api, FakeRoam.ANA)
                PersonCard(api.members.value.first { it.node == FakeRoam.ANA }, api.me.value, Units.FEET_MILES, true, Modifier.align(androidx.compose.ui.Alignment.BottomCenter), {}, {}, {})
            }
        }
        shot("person_card_small_font20", small = true, font = 2f) {
            val api = remember { FakeRoam.hikers() }
            PersonCard(api.members.value.first { it.node == FakeRoam.WREN }, api.me.value, Units.FEET_MILES, true, Modifier, {}, {}, {})
        }
    }

    @Test fun peopleList() = shot("people_rows") {
        val api = remember { FakeRoam.hikers() }
        androidx.compose.foundation.layout.Column {
            byDistance(api.members.value, api.me.value.fix).forEach { PersonRow(it, whereIs(api.me.value.fix, it.fix, Units.FEET_MILES), System.currentTimeMillis()) {} }
        }
    }

    @Test fun person() {
        val api = FakeRoam.hikers()
        both("person_no_compass") { PersonScreen(api, FakeRoam.ANA, {}, {}) }
        val turned = FakeRoam.hikers().apply { me.value = me.value.copy(headingDeg = 80f) }
        both("person_compass") { PersonScreen(turned, FakeRoam.DEV, {}, {}) }
        shot("person_close") { PersonScreen(api, FakeRoam.WREN, {}, {}) }
        shot("person_no_position") { PersonScreen(api, FakeRoam.THEO, {}, {}) }
        shot("person_details", tall = true) { PersonScreen(api, FakeRoam.LUIS, {}, {}) }
        shot("person_small_font20", small = true, font = 2f) { PersonScreen(api, FakeRoam.ANA, {}, {}) }
        shot("person_gone") { PersonScreen(api, 1, {}, {}) }
    }

    @Test fun closeBy() {
        fun near(strength: Float?, trend: Trend = Trend.STEADY, light: LightState? = null) =
            FakeRoam.hikers().apply { closeBy.value = CloseBy(FakeRoam.WREN, true, strength, trend, light) }
        both("find_warmer") { PersonScreen(near(0.6f, Trend.WARMER), FakeRoam.WREN, {}, {}) }
        shot("find_listening", ThemeChoice.DARK) { PersonScreen(near(null), FakeRoam.WREN, {}, {}) }
        shot("find_asked", ThemeChoice.DARK) { PersonScreen(near(0.4f, light = LightState.ASKED), FakeRoam.WREN, {}, {}) }
        shot("find_lit", ThemeChoice.DARK) { PersonScreen(near(0.7f, light = LightState.LIT), FakeRoam.WREN, {}, {}) }
        shot("find_no_answer", ThemeChoice.DARK) { PersonScreen(near(0.4f, light = LightState.NO_ANSWER), FakeRoam.WREN, {}, {}) }
        shot("find_small_font20", small = true, font = 2f) { PersonScreen(near(0.6f, Trend.COLDER), FakeRoam.WREN, {}, {}) }
    }

    @Test fun lightUp() {
        fun asked(accepted: Boolean) = FakeRoam.hikers().apply { lightRequest.value = LightRequest(FakeRoam.ANA, "Ana Whitfield", 1, System.currentTimeMillis(), accepted) }
        app("light_request", asked(false))
        app("light_request_small_font20", asked(false), small = true, font = 2f)
        app("light_on", asked(true), ThemeChoice.DARK)
        app("light_on_red_theme", asked(true), ThemeChoice.RED)
        app("light_on_small_font20", asked(true), small = true, font = 2f)
    }

    @Test fun messages() {
        val api = FakeRoam.hikers()
        both("messages") { MessagesScreen(api, store(), {}) }
        shot("messages_empty") { MessagesScreen(FakeRoam.hikers().apply { members.value = emptyList(); threads.value = threads.value.filter { it.id == GROUP } }, store(), {}) }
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
        both("settings", tall = true) { SettingsScreen(api, FakeSlots, {}) }
        shot("settings_small_font20", small = true, font = 2f) { SettingsScreen(api, FakeSlots, {}) }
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
        CardGroup("Updates") { SwitchLine("Update automatically", "Stand-in for the update section", auto, onAuto) }
    },
    updateBanner = {},
)

/** The app's own bubbles over a drawn map, because the native map can't run in tests. */
@Composable
private fun DrawnMap(s: MapScene, modifier: Modifier) {
    BubblePreview(
        modifier = modifier, me = s.me, members = s.members, places = s.places, sos = s.sos, unread = s.unread, selected = s.selected,
        center = s.me.fix?.point ?: s.members.firstNotNullOfOrNull { it.fix }?.point ?: GeoPoint(34.05, -77.9), zoom = 14.6, dark = s.dark, contentPadding = s.contentPadding,
    )
}

@Composable
private fun HomePreview(api: FakeRoam, selected: Long) = BubblePreview(
    modifier = Modifier.fillMaxSize(), me = api.me.value, members = api.members.value, places = api.places.value, sos = emptyList(), unread = emptySet(), selected = selected,
    center = api.members.value.first { it.node == selected }.fix!!.point, zoom = 15.5, dark = com.michael.roam.ui.theme.LocalRoamColors.current.dark, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
)
