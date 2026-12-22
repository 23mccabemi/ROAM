package com.michael.roam.map

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.michael.roam.model.BaseMap
import com.michael.roam.model.PlaceKind
import com.michael.roam.model.ThemeChoice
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

/** Pictures of the parts that don't need MapLibre's native code: pins, saved areas and updates. */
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

    @Test fun pins() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (dark in listOf(false, true)) {
            val art = MarkerArt(context, dark)
            val rows = listOf(
                Freshness.entries.flatMap { f -> listOf(Art.Person("A", 0, f), Art.Person("DW", 1, f), Art.Person("MW", 5, f)) },
                listOf(Art.Sos, Art.Count(12), Art.Heading, Art.MyDot(false), Art.MyDot(true)) + PlaceKind.entries.map { Art.Spot(it) },
                listOf(Art.Label("Ana", null), Art.Label("Bartholomew the…", "45 min ago"), Art.Label("Camp", null)),
            ).map { row -> row.map { art.draw(it) } }
            val sheet = Bitmap.createBitmap(1400, 520, Bitmap.Config.ARGB_8888)
            val c = Canvas(sheet).apply { drawColor(if (dark) 0xFF1A2A21.toInt() else 0xFFDBE8D2.toInt()) }
            var y = 20f
            rows.forEach { row ->
                var x = 20f
                row.forEach { b -> c.drawBitmap(b, x, y, null); x += b.width + 15 }
                y += row.maxOf { it.height } + 15
            }
            assertTrue(rows.flatten().all { it.width > 1 && it.density == context.resources.displayMetrics.densityDpi })
            File(out, "map_pins_${if (dark) "dark" else "light"}.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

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
