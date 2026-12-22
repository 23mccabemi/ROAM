package com.michael.roam.map

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.michael.roam.model.BaseMap
import com.michael.roam.model.CrewSos
import com.michael.roam.model.Fix
import com.michael.roam.model.GeoPoint
import com.michael.roam.model.Me
import com.michael.roam.model.Member
import com.michael.roam.model.Place
import com.michael.roam.model.PlaceKind
import com.michael.roam.model.ThemeChoice
import com.michael.roam.ui.parts.LocalNow
import com.michael.roam.ui.parts.LocalStill
import com.michael.roam.ui.theme.RoamTheme
import com.michael.roam.update.UpdatePanel
import com.michael.roam.update.UpdateState
import com.michael.roam.update.UpdateStrip
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures of the parts that don't need MapLibre's native code: bubbles, saved areas and updates. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class MapScreensTest {
    private val out = File("build/outputs/roborazzi").apply { mkdirs() }
    private val now = System.currentTimeMillis()

    private fun both(name: String, content: @Composable () -> Unit) = listOf(ThemeChoice.LIGHT, ThemeChoice.DARK).forEach { t ->
        captureRoboImage(filePath = File(out, "${name}_${t.name.lowercase()}.png").path) {
            RoamTheme(t) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } }
        }
    }

    private val middle = GeoPoint(34.2257, -77.9447)

    /** [x] and [y] in dp from the middle of the screen at zoom 16. */
    private fun at(x: Int, y: Int, minAgo: Int = 0) =
        Fix(fromWorld(worldX(middle.lon) + x / worldDp(16.0), worldY(middle.lat) + y / worldDp(16.0)), now - minAgo * 60_000L, 18f)

    private fun member(node: Long, name: String, color: Int, x: Int, y: Int, minAgo: Int = 1) =
        Member(node, name, color = color, fix = at(x, y, minAgo), lastHeardMs = now - minAgo * 60_000L)

    private val places = listOf(
        Place(1, PlaceKind.MEET, "Main stage", at(120, -70).point, 1, "Ana", now), Place(2, PlaceKind.WARNING, "Washed-out steps", at(-70, 190).point, 1, "Ana", now),
        Place(3, PlaceKind.CAMP, "Camp", at(-140, -260).point, 1, "Ana", now),
    )
    private val me = Me("Michael", 4, fix = at(0, 50), headingDeg = 35f)

    private fun map(name: String, members: List<Member>, sos: List<CrewSos> = emptyList(), unread: Set<Long> = emptySet(), selected: Long? = null) =
        listOf(false, true).forEach { dark ->
            captureRoboImage(filePath = File(out, "map_${name}_${if (dark) "dark" else "light"}.png").path) {
                RoamTheme(if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT) {
                    CompositionLocalProvider(LocalStill provides true, LocalNow provides now) {
                        BubblePreview(Modifier.fillMaxSize(), me, members, places, sos, unread, selected, middle, 16.0, dark, PaddingValues(top = 24.dp))
                    }
                }
            }
        }

    @Test fun bubblesSpreadOut() = map(
        "spread",
        listOf(
            member(1, "Ana Whitfield", 1, -120, -120), member(2, "Dev", 2, 60, -210, 12), member(3, "Wren Okonkwo", 3, 130, 90),
            member(5, "Luis M", 5, -120, 60, 45), member(6, "Theo", 6, 70, 230, 8), member(7, "Priya", 7, 20, -70),
        ),
        unread = setOf(1), selected = 3,
    )

    @Test fun bubblesAtAFestival() = map(
        "crowd",
        listOf("Jules", "Jo", "Kit", "Marisol Vega", "Big Steve").mapIndexed { i, n -> member(10L + i, n, i + 5, -10 + i * 9, 20 + i % 3 * 8, i * 4) },
        sos = listOf(CrewSos(12, "Kit", now - 60_000, now, null)),
    )

    @Test fun accuracyCircle() = map(
        "accuracy",
        listOf(member(1, "Ana Whitfield", 1, -110, -140).let { it.copy(fix = it.fix!!.copy(accuracyM = 60f)) }, member(2, "Dev", 2, 60, -210, 7).copy(moving = true), member(3, "Wren", 3, 120, 90, 7)),
        selected = 1,
    )

    @Test fun bubblesInOneSpot() = map("group", (1L..12L).map { member(it, "Person $it", it.toInt(), it.toInt(), -90) } + member(20, "Priya", 7, 90, 120))

    @Test fun savedAreas() {
        val areas = listOf(
            Area(3, "Uwharrie weekend", BaseMap.TOPO, now, AreaState.SAVING, 0.4f, 21_000_000),
            Area(2, "Festival grounds", BaseMap.STREETS, now - 86_400_000, AreaState.SAVED, null, 9_300_000),
            Area(1, "Croatan", BaseMap.SATELLITE, now - 9 * 86_400_000L, AreaState.STOPPED, 0.7f, 48_000_000),
        )
        both("offline_areas") { AreasPage(areas, null, true, {}, {}, {}, {}, {}) }
        both("offline_none") { AreasPage(emptyList(), null, false, {}, {}, {}, {}, {}) }
    }

    @Test fun updates() {
        val notes = "Pins no longer cover each other when people stand close together."
        listOf(
            "current" to UpdateState.UpToDate, "offered" to UpdateState.Offered("2.0.58", notes, 31), "loading" to UpdateState.Downloading("2.0.58", 0.35f),
            "ready" to UpdateState.Ready("2.0.58", notes), "problem" to UpdateState.Failed("GitHub is busy. Try again in 10 minutes."),
        ).forEach { (name, state) ->
            both("update_$name") { Column(Modifier.statusBarsPadding()) { UpdatePanel("2.0.57", state, now - 7_200_000, true, {}, {}, {}) } }
        }
        both("update_strip") { Column { UpdateStrip(UpdateState.Ready("2.0.58", notes), Modifier.fillMaxWidth()) {} } }
    }

    /** Runs the real parser on GitHub's shape of answer. */
    @Test fun releaseJson() {
        val o = org.json.JSONObject("""{"tag_name":"v2.0.58","body":null,"assets":[{"name":"roam.apk","size":5,"browser_download_url":"https://github.com/23mccabemi/ROAM/releases/download/v2.0.58/roam.apk"}]}""")
        assertTrue(o.isNull("body"))
        assertEquals("roam.apk", o.getJSONArray("assets").getJSONObject(0).optString("name"))
    }
}
