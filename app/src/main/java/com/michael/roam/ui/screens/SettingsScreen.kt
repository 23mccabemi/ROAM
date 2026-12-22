package com.michael.roam.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.SocialDistance
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.BuildConfig
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.LocalRoamColors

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

/** The Settings tab. */
@Composable
fun SettingsScreen(api: RoamApi, slots: Slots, open: (Route) -> Unit) {
    val s by api.settings.collectAsStateWithLifecycle()
    val me by api.me.collectAsStateWithLifecycle()
    val crew by api.crew.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    var pick by rememberSaveable { mutableStateOf<Pick?>(null) }
    val notify = rememberAsk(Need.NOTIFICATIONS) { api.permissionsChanged() }

    val practice = LocalPractice.current
    var starting by rememberSaveable { mutableStateOf(false) }

    Page("Settings", null) {
        CardGroup {
            Line(me.name.ifBlank { "You" }, detail = me.status.ifBlank { "Name, color and status" }, leading = { Avatar(me.name, me.color, 52.dp) }, onClick = { open(Route.You) })
        }
        CardGroup {
            Line("Group", detail = crew?.name, leading = { RowIcon(Icons.Outlined.Group) }, onClick = { open(Route.Group) })
            Line("Radio", detail = stripFor(radio, emptyList(), 0, 0L).text, leading = { RowIcon(Icons.Outlined.Sensors) }, onClick = { open(Route.Radio) })
            if (!notify.granted) Line("Notifications are off", detail = "Tap to turn them on", leading = { RowIcon(Icons.Outlined.NotificationsOff, LocalRoamColors.current.caution) }, onClick = notify.request)
        }
        CardGroup("Location") {
            SwitchLine("Share my location", if (me.sharing) "Your group can see you" else "Only an SOS sends where you are", me.sharing) { api.setSharing(it) }
            SwitchLine("Loud find requests", "Rings when someone nearby is looking for you", s.loudLight) { on -> api.changeSettings { it.copy(loudLight = on) } }
            Line("How often", value = paceName(s.pace), onClick = { pick = Pick.PACE })
        }
        if (!practice.on) CardGroup("Staying together") {
            Line("Separation alert", value = if (s.farMeters == 0 && s.quietMinutes == 0) "Off" else "On", leading = { RowIcon(Icons.Outlined.SocialDistance) }, onClick = { open(Route.Apart) })
            Line("Range log", value = if (s.rangeLog) "On" else "Off", leading = { RowIcon(Icons.Outlined.CellTower) }, onClick = { open(Route.Range) })
        }
        CardGroup("App") {
            if (!practice.on) Line("Offline maps", detail = "Save an area before you lose signal", leading = { RowIcon(Icons.Outlined.DownloadForOffline) }, onClick = { open(Route.OfflineMaps) })
            Line("Theme", value = themeName(s.theme), leading = { RowIcon(Icons.Outlined.DarkMode) }, onClick = { pick = Pick.THEME })
            Line("Units", value = unitsName(s.units), leading = { RowIcon(Icons.Outlined.Straighten) }, onClick = { pick = Pick.UNITS })
            if (practice.start != null) Line("Practice mode", detail = "Try ROAM with a pretend group", leading = { RowIcon(Icons.Outlined.School) }, onClick = { starting = true })
        }
        if (!practice.on) slots.updateSection(s.autoUpdate) { on -> api.changeSettings { it.copy(autoUpdate = on) } }
        CardGroup {
            Line("About ROAM", value = BuildConfig.VERSION_NAME, leading = { RowIcon(Icons.Outlined.Info) }, onClick = { open(Route.About) })
        }
    }

    if (starting) Confirm(
        "Start practice mode?", "You get a pretend group on the map, and nothing you do is sent to anyone. Your own group keeps running, and an SOS from them ends practice.",
        "Start", { starting = false },
    ) { practice.start?.invoke() }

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
    Units.FEET_MILES -> "Miles"
    Units.METRIC -> "Kilometers"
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
        Small("ROAM isn't made or endorsed by Meshtastic. Meshtastic is a registered trademark of Meshtastic LLC.")
    }
}
