package com.michael.roam.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*
import kotlinx.coroutines.delay

/** Codes from Meshtastic's LoRa config. */
private val Regions = listOf(1 to "United States") + listOf(
    6 to "Australia and New Zealand, 915 MHz", 22 to "Australia and New Zealand, 433 MHz", 26 to "Brazil, 902 MHz", 4 to "China",
    3 to "Europe, 868 MHz", 2 to "Europe, 433 MHz", 10 to "India", 5 to "Japan",
    23 to "Kazakhstan, 433 MHz", 24 to "Kazakhstan, 863 MHz", 7 to "Korea",
    16 to "Malaysia, 433 MHz", 17 to "Malaysia, 919 MHz", 25 to "Nepal", 11 to "New Zealand, 865 MHz",
    19 to "Philippines, 433 MHz", 20 to "Philippines, 868 MHz", 21 to "Philippines, 915 MHz",
    9 to "Russia", 18 to "Singapore", 8 to "Taiwan", 12 to "Thailand",
    14 to "Ukraine, 433 MHz", 15 to "Ukraine, 868 MHz", 13 to "Worldwide, 2.4 GHz radios",
)

private val ScreenTimes = listOf(10 to "10 seconds", 30 to "30 seconds", 60 to "1 minute", 300 to "5 minutes")

@Composable
fun RadioScreen(api: RoamApi, onBack: () -> Unit) {
    val radio by api.radio.collectAsStateWithLifecycle()
    Page("Radio", onBack) { RadioSteps(api, radio, full = true) }
}

/** Everything about the radio, in the order it needs doing. [full] adds the settings of a working one. */
@Composable
fun ColumnScope.RadioSteps(api: RoamApi, radio: RadioStatus, full: Boolean) {
    val context = LocalContext.current
    val bluetooth = rememberAsk(Need.RADIO) { api.permissionsChanged() }
    var disconnecting by rememberSaveable { mutableStateOf(false) }
    val name = radio.deviceName ?: "the radio"

    when (radio.state) {
        LinkState.NO_RADIO, LinkState.NEEDS_PERMISSION -> if (bluetooth.granted) FindRadio(api) else {
            Body(
                when {
                    bluetooth.blocked -> "Bluetooth access is blocked for ROAM. Turn it on in system settings to find your radio."
                    Need.RADIO.permissions.any { it.endsWith("FINE_LOCATION") } -> "ROAM finds your radio over Bluetooth. On this version of Android that needs the location permission."
                    else -> "ROAM talks to your radio over Bluetooth, so it needs permission to find and connect to it."
                },
            )
            MainButton(if (bluetooth.blocked) "Open settings" else "Allow Bluetooth", Modifier.padding(horizontal = Gutter, vertical = 16.dp), onClick = bluetooth.request)
        }
        LinkState.BLUETOOTH_OFF -> {
            Body("Bluetooth is off. ROAM needs it to reach your radio.")
            MainButton("Turn on Bluetooth", Modifier.padding(horizontal = Gutter, vertical = 16.dp)) { context.open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        }
        LinkState.CONNECTING -> {
            BigState("Connecting to $name")
            radio.note?.let { Body(it) }
            Section("If your phone asks for a code")
            Body("Type the six numbers shown on the radio's screen. If the radio has no screen, the code is usually 123456.")
            Section("If nothing happens")
            Body("Keep the radio next to your phone. Close the Meshtastic app if it's open, because a radio talks to one phone at a time.")
            QuietButton("Stop", Modifier.padding(horizontal = Gutter, vertical = 16.dp)) { api.disconnect() }
        }
        LinkState.SYNCING -> {
            BigState("Reading $name")
            Body(radio.note ?: "This takes a few seconds.")
        }
        LinkState.LOST -> {
            BigState("Out of reach")
            Body(radio.note ?: "ROAM keeps trying to reach $name. Check that it's switched on, charged and close to you.")
            MainButton("Reconnect", Modifier.padding(horizontal = Gutter, vertical = 16.dp)) { api.reconnect() }
            if (full) Line("Use a different radio", onClick = { disconnecting = true })
        }
        LinkState.READY -> {
            BigState(radio.battery?.let { "$it% battery" } ?: "Connected")
            Small(listOfNotNull(radio.deviceName, if (radio.charging) "charging" else null).joinToString(", ").ifEmpty { "Connected" })
            radio.note?.let { Body(it) }
            when {
                radio.regionNeeded -> ChooseRegion(api)
                !radio.crewChannelActive -> SetUpChannel(api)
                else -> Body("Set up for your group. Messages and locations are encrypted, and only your group can read them.", Modifier.padding(top = 8.dp))
            }
            if (full) RadioSettings(api, radio) { disconnecting = true }
        }
    }
    if (disconnecting) Confirm("Disconnect ${radio.deviceName ?: "this radio"}?", "You won't send or receive anything, including an SOS, until a radio is connected again.", "Disconnect", { disconnecting = false }) { api.disconnect() }
}

@Composable
private fun BigState(text: String) {
    Text(text, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = Gutter, vertical = 4.dp))
}

@Composable
private fun FindRadio(api: RoamApi) {
    val found by api.found.collectAsStateWithLifecycle()
    val scanning by api.scanning.collectAsStateWithLifecycle()
    // Scanning costs battery, so it only runs while the list is on screen.
    LifecycleResumeEffect(Unit) {
        api.startScan()
        onPauseOrDispose { api.stopScan() }
    }
    Body("Turn your radio on and keep it close.")
    when {
        LocalStill.current -> Hairline()
        scanning -> LinearProgressIndicator(
            Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 16.dp),
            color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.outlineVariant,
        )
        else -> QuietButton("Look again", Modifier.padding(horizontal = Gutter, vertical = 16.dp)) { api.startScan() }
    }
    if (found.isEmpty()) Small(
        if (scanning) "Looking for Meshtastic radios. If yours is connected to another phone or the Meshtastic app, disconnect it there first."
        else "No radio found. Check that it's on and close by, and that it isn't connected to another phone or the Meshtastic app.",
    )
    found.sortedWith(compareByDescending<FoundRadio> { it.paired }.thenByDescending { it.rssi }).forEach { f ->
        Line(f.name, detail = if (f.paired) "Used with this phone before" else signalWords(f.rssi), onClick = { api.connect(f.address) })
        Hairline()
    }
}

@Composable
private fun SetUpChannel(api: RoamApi) {
    val crew by api.crew.collectAsStateWithLifecycle()
    var working by remember { mutableStateOf(false) }
    // The screen changes by itself when the radio confirms. This only covers the case where it never does.
    LaunchedEffect(working) { if (working) { delay(60_000); working = false } }
    Section("Set it up for ${crew?.name?.ifBlank { null } ?: "your group"}")
    Body("ROAM replaces the radio's main channel with your group's private one. Until then, nothing you send reaches the group.")
    Body("The old channel is saved on this phone and put back when you leave the group. If the group's radios use different radio settings, yours is matched to them, and it may restart.")
    MainButton(if (working) "Setting up" else "Set up this radio", Modifier.padding(horizontal = Gutter, vertical = 16.dp), enabled = !working) {
        working = true
        api.setUpRadio()
    }
}

@Composable
private fun ChooseRegion(api: RoamApi) {
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    var working by remember { mutableStateOf(false) }
    LaunchedEffect(working) { if (working) { delay(45_000); working = false } }
    Section("Where are you using it?")
    Body("The radio can't send until it knows which country's radio rules to follow. Choose the place you're in now.")
    Options(Regions.map { it.first }, picked, title = { code -> Regions.first { it.first == code }.second }, onPick = { picked = it })
    Small("The radio may restart, which takes about half a minute. ROAM reconnects by itself.")
    MainButton(if (working) "Saving" else "Use this region", Modifier.padding(horizontal = Gutter, vertical = 16.dp), enabled = picked != null && !working) {
        picked?.let { working = true; api.setRegion(it) }
    }
}

private const val RESTARTS = "The radio restarts to apply this and is away for about half a minute. ROAM reconnects by itself. Messages sent to you in that time can be missed."

@Composable
private fun RadioSettings(api: RoamApi, radio: RadioStatus, onDisconnect: () -> Unit) {
    val me by api.me.collectAsStateWithLifecycle()
    var renaming by rememberSaveable { mutableStateOf(false) }
    var screen by rememberSaveable { mutableStateOf(false) }
    var seconds by rememberSaveable { mutableStateOf<Int?>(null) }
    Section("Radio settings")
    Line("Put my name on the radio", detail = "Shows ${me.name.ifBlank { "your name" }} on its screen and in other Meshtastic apps", onClick = { renaming = true })
    Hairline()
    Line("Screen turns off after", detail = "Shorter saves the radio's battery", onClick = { screen = true })
    radio.firmware?.let { Hairline(); Line("Firmware", value = it) }
    radio.node?.let { Hairline(); Line("Radio ID", value = it.nodeId()) }
    Hairline()
    Line("Disconnect", onClick = onDisconnect)

    if (renaming) Confirm("Rename the radio to ${me.name}?", RESTARTS, "Rename", { renaming = false }) { api.setRadioName() }
    if (screen) RoamDialog({ screen = false }) {
        DialogTitle("Screen turns off after")
        Options(ScreenTimes.map { it.first }, seconds, title = { s -> ScreenTimes.first { it.first == s }.second }, onPick = { seconds = it })
        Small(RESTARTS)
        DialogButtons(if (seconds != null) "Save" else null, { screen = false }) { seconds?.let { api.setScreenSeconds(it) }; screen = false }
    }
}
