package com.michael.roam.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.BuildConfig
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*

private enum class Pick { PACE, THEME, UNITS }

private fun themeName(t: ThemeChoice) = when (t) {
    ThemeChoice.AUTO -> "Same as phone"
    ThemeChoice.LIGHT -> "Light"
    ThemeChoice.DARK -> "Dark"
    ThemeChoice.RED -> "Red for night"
}

private fun paceName(p: LocationPace) = when (p) {
    LocationPace.CLOSE -> "Often"
    LocationPace.NORMAL -> "Normal"
    LocationPace.SAVER -> "Battery saver"
}

private fun paceDetail(p: LocationPace, units: Units): String {
    val time = when {
        p.minSeconds < 60 -> "${p.minSeconds} seconds"
        p.minSeconds == 60 -> "minute"
        else -> "${p.minSeconds / 60} minutes"
    }
    return "When you've moved ${distance(p.minMeters.toDouble(), units)}, at most every $time"
}

@Composable
fun SettingsScreen(api: RoamApi, slots: Slots, open: (Route) -> Unit, onBack: () -> Unit) {
    val s by api.settings.collectAsStateWithLifecycle()
    val me by api.me.collectAsStateWithLifecycle()
    val crew by api.crew.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    var pick by rememberSaveable { mutableStateOf<Pick?>(null) }

    Page("Settings", onBack) {
        Line(me.name.ifBlank { "You" }, detail = "Your name, color and status", leading = { Avatar(me.name, me.color) }, onClick = { open(Route.You) })
        Hairline()
        Line("Group", detail = crew?.name, onClick = { open(Route.Group) })
        Hairline()
        Line("Radio", detail = stripFor(radio, emptyList(), 0, 0L).text, onClick = { open(Route.Radio) })

        Section("Location")
        SwitchLine("Share my location", if (me.sharing) "Your group can see where you are." else "Only an SOS sends your position.", me.sharing) { api.setSharing(it) }
        Hairline()
        Line("How often", value = paceName(s.pace), detail = paceDetail(s.pace, s.units), onClick = { pick = Pick.PACE })

        val notify = rememberAsk(Need.NOTIFICATIONS) { api.permissionsChanged() }
        if (!notify.granted) {
            Section("Notifications")
            Line("Notifications are off", detail = "You won't see messages or who sent an SOS unless ROAM is open. Tap to allow them.", onClick = notify.request)
        }

        Section("Display")
        Line("Theme", value = themeName(s.theme), onClick = { pick = Pick.THEME })
        Hairline()
        Line("Units", value = unitsName(s.units), onClick = { pick = Pick.UNITS })

        Section("Maps")
        Line("Offline maps", detail = "Save an area before you lose signal", onClick = { open(Route.OfflineMaps) })

        slots.updateSection(s.autoUpdate) { on -> api.changeSettings { it.copy(autoUpdate = on) } }

        Section("About")
        Line("About ROAM", value = BuildConfig.VERSION_NAME, onClick = { open(Route.About) })
    }

    val close = { pick = null }
    when (pick) {
        Pick.PACE -> RoamDialog(close) {
            DialogTitle("How often to send your location")
            Options(LocationPace.entries, s.pace, title = { paceName(it) }, detail = { paceDetail(it, s.units) }) { p -> api.changeSettings { it.copy(pace = p) }; close() }
            Small("Sending more often uses more of the radio's battery and leaves less room for messages.")
        }
        Pick.THEME -> RoamDialog(close) {
            DialogTitle("Theme")
            Options(
                ThemeChoice.entries, s.theme, title = { themeName(it) },
                detail = { if (it == ThemeChoice.RED) "Keeps your eyes used to the dark" else null },
            ) { t -> api.changeSettings { it.copy(theme = t) }; close() }
        }
        Pick.UNITS -> RoamDialog(close) {
            DialogTitle("Units")
            Options(Units.entries, s.units, title = { unitsName(it) }) { u -> api.changeSettings { it.copy(units = u) }; close() }
        }
        null -> Unit
    }
}

private fun unitsName(u: Units) = when (u) {
    Units.FEET_MILES -> "Feet and miles"
    Units.METRIC -> "Meters and kilometers"
}

private class Credit(val name: String, val detail: String, val url: String)

/** Has to match the sources in the map package. */
private val MapCredits = listOf(
    Credit("Streets: OpenStreetMap contributors", "Map data, Open Database License", "https://www.openstreetmap.org/copyright"),
    Credit("Streets: OpenMapTiles", "Map tile design, CC BY 4.0", "https://www.openmaptiles.org/"),
    Credit("Streets: OpenFreeMap", "Map tile service", "https://openfreemap.org"),
    Credit(
        "Topographic and satellite: USGS", "Map services and data available from U.S. Geological Survey, National Geospatial Program.",
        "https://www.usgs.gov/programs/national-geospatial-program/national-map",
    ),
)

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    fun web(url: String) { context.open(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    Page("About ROAM", onBack) {
        Body("Messages, locations and SOS for a group, over Meshtastic radios. It works without phone signal or internet.")
        Line("Version", value = BuildConfig.VERSION_NAME)
        Hairline()
        Line("Source code", detail = "MIT license", onClick = { web("https://github.com/23mccabemi/ROAM") })

        Section("Map data")
        MapCredits.forEach { c -> Line(c.name, detail = c.detail, onClick = { web(c.url) }) }

        Section("Open source parts")
        Line("MapLibre Native", detail = "BSD 2-Clause license")
        Line("ZXing and ZXing Android Embedded", detail = "Apache 2.0 license")
        Line("AndroidX, Jetpack Compose and Kotlin", detail = "Apache 2.0 license")
        Line("Public Sans", detail = "SIL Open Font License 1.1")
        Small("ROAM isn't made or endorsed by Meshtastic. Meshtastic is a registered trademark of Meshtastic LLC.")
    }
}
