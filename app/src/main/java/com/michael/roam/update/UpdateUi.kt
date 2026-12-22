package com.michael.roam.update

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.BuildConfig
import com.michael.roam.ui.ageInSentence
import com.michael.roam.ui.parts.Gutter
import com.michael.roam.ui.parts.Hairline
import com.michael.roam.ui.parts.Line
import com.michael.roam.ui.parts.LocalNow
import com.michael.roam.ui.parts.MainButton
import com.michael.roam.ui.parts.CardGroup
import com.michael.roam.ui.parts.SwitchLine
import com.michael.roam.ui.parts.TextAction

/** The updates part of Settings. */
@Composable
fun UpdateSection(auto: Boolean, onAuto: (Boolean) -> Unit) {
    val context = LocalContext.current
    val state by Updates.state.collectAsStateWithLifecycle()
    val last by Updates.lastCheck.collectAsStateWithLifecycle()
    // The updater runs without the engine, so it keeps its own copy of the switch. This keeps the two alike.
    LaunchedEffect(auto) { Updates.setAuto(context, auto) }
    UpdatePanel(
        BuildConfig.VERSION_NAME, state, last, auto,
        onAuto = { on -> Updates.setAuto(context, on); onAuto(on) },
        onCheck = { Updates.checkSoon(context, byHand = true) },
        onInstall = { Updates.install(context) },
    )
}

@Composable
internal fun UpdatePanel(version: String, state: UpdateState, lastCheck: Long, auto: Boolean, onAuto: (Boolean) -> Unit, onCheck: () -> Unit, onInstall: () -> Unit) {
    CardGroup("Updates") {
        val checked = if (lastCheck == 0L) "Not checked yet" else "Last checked ${inSentence(ageInSentence(lastCheck, LocalNow.current))}"
        val idle = state !is UpdateState.Checking && state !is UpdateState.Downloading && state !is UpdateState.Installing
        Line("Version $version", detail = if (state is UpdateState.UpToDate) "Up to date. $checked" else checked, trailing = {
            if (idle) TextAction("Check now", onClick = onCheck)
        })
        when (state) {
            UpdateState.Idle, UpdateState.UpToDate -> Unit
            UpdateState.Checking -> Say("Checking")
            is UpdateState.Offered -> {
                Say("Version ${state.version} is available. ROAM only downloads by itself on Wi-Fi.")
                Notes(state.notes)
                MainButton("Download, ${state.megabytes} MB", Modifier.padding(horizontal = Gutter, vertical = 8.dp), onClick = onCheck)
            }
            is UpdateState.Downloading -> {
                Say("Downloading version ${state.version}")
                LinearProgressIndicator(
                    progress = { state.progress }, trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 10.dp),
                )
            }
            is UpdateState.Ready -> {
                Say("Version ${state.version} is ready.")
                Notes(state.notes)
                if (state.problem != null) Say(state.problem)
                MainButton("Install", Modifier.padding(horizontal = Gutter, vertical = 8.dp), onClick = onInstall)
                Quiet("ROAM closes while it installs. Open it again afterwards so your radio reconnects.")
            }
            is UpdateState.Installing -> Say("Installing version ${state.version}. ROAM will close.")
            is UpdateState.Failed -> Say(state.reason)
        }
        SwitchLine("Update automatically", "Downloads on Wi-Fi. You choose when to install.", auto, onAuto)
    }
}

/** "Last checked Dec 3" needs an "on". */
private fun inSentence(s: String) = if (s.firstOrNull()?.isUpperCase() == true) "on $s" else s

@Composable
private fun Say(text: String) = Text(
    text, style = MaterialTheme.typography.bodyLarge,
    modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
)

@Composable
private fun Quiet(text: String) = Text(
    text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp),
)

@Composable
private fun Notes(notes: String) {
    if (notes.isNotEmpty()) Quiet("What's new: $notes")
}

/** One quiet line at the top of the home screen, only while a new version waits. */
@Composable
fun UpdateBanner(modifier: Modifier) {
    val context = LocalContext.current
    val state by Updates.state.collectAsStateWithLifecycle()
    (state as? UpdateState.Ready)?.let { UpdateStrip(it, modifier) { Updates.install(context) } }
}

@Composable
internal fun UpdateStrip(state: UpdateState.Ready, modifier: Modifier = Modifier, onInstall: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(modifier.background(c.surface)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = Gutter, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(state.problem ?: "ROAM ${state.version} is ready", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            TextAction("Install", onClick = onInstall)
        }
    }
}
