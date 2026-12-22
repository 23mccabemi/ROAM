package com.michael.roam.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.LocalRoamColors
import com.michael.roam.ui.theme.RoamTheme
import kotlinx.coroutines.delay

/** Opens the dialler with the number filled in. The person still has to press call. */
private fun Context.dialEmergency(number: String) = open(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))

@Composable
private fun emergencyNumberHere(): String {
    val locale = LocalContext.current.resources.configuration.locales[0]
    return emergencyNumber(locale?.country ?: "")
}

/** What a tap on SOS opens: one big button to hold. */
@Composable
fun SosSendScreen(api: RoamApi, hold: SosHold, onBack: () -> Unit, onSend: () -> Unit) {
    val me by api.me.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    val crewSos by api.mySos.collectAsStateWithLifecycle()
    val c = LocalRoamColors.current
    val context = LocalContext.current
    val number = emergencyNumberHere()
    var confirming by rememberSaveable { mutableStateOf(false) }
    val now = LocalNow.current
    val fix = me.fix

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // The button stays outside the scrolling part, or a shaky hold would turn into a scroll.
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(onBack)
                Text("Send an SOS", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() })
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                Centered(if (fix == null) "Sends your name to everyone in your group." else "Sends your name and location to everyone in your group.")
                when {
                    fix == null -> Centered("Your location isn't known yet. It follows when your phone finds it.", quiet = true)
                    now - fix.timeMs > 5 * 60_000L -> Centered("Your location is from ${ageInSentence(fix.timeMs, now)}.", quiet = true)
                }
                if (radio.state != LinkState.READY) Centered("Your radio isn't connected. The SOS goes out as soon as it is.", quiet = true)
            }
            if (crewSos == null) {
                Box(
                    Modifier.padding(vertical = 16.dp).size(216.dp).clip(CircleShape).holdToSend(hold, onTap = { confirming = true }, onSend = onSend),
                    contentAlignment = Alignment.Center,
                ) {
                    HoldRing(hold.progress, Modifier.size(216.dp), track = MaterialTheme.colorScheme.surfaceContainerHighest, fill = c.sos)
                    Box(Modifier.size(176.dp).clip(CircleShape).background(c.sos), contentAlignment = Alignment.Center) {
                        Text("SOS", style = MaterialTheme.typography.displayMedium, color = c.onSos, modifier = Modifier.clearAndSetSemantics {})
                    }
                }
                Text("Hold to send", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                TextAction("Send without holding", color = MaterialTheme.colorScheme.onSurfaceVariant) { confirming = true }
            }
            Column(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 16.dp)) {
                Text(
                    "An SOS isn't sure to reach anyone. If you have signal, call.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                )
                QuietButton("Call $number") { context.dialEmergency(number) }
            }
        }
    }
    if (confirming) Confirm("Send an SOS now?", "Everyone in your group gets it.", "Send SOS", { confirming = false }, onSend)
}

@Composable
private fun Centered(text: String, quiet: Boolean = false) {
    Text(
        text, style = if (quiet) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
        color = if (quiet) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp),
    )
}

@Composable
fun MySosScreen(api: RoamApi, onBack: () -> Unit, onEnded: () -> Unit) {
    val current by api.mySos.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    val me by api.me.collectAsStateWithLifecycle()
    val now = LocalNow.current
    val context = LocalContext.current
    val number = emergencyNumberHere()
    var ending by rememberSaveable { mutableStateOf(false) }
    val sos = current
    if (sos == null) {
        // Starting one takes a moment, and "nothing is being sent" is the wrong thing to flash up then.
        var settled by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { delay(3000); settled = true }
        Page("Your SOS", onBack) { Body(if (settled) "No SOS is active. Nothing is being sent." else "One moment.") }
        return
    }
    val report = sosReport(sos, radio.state == LinkState.READY, now)
    Page("Your SOS is on", onBack, bottom = {
        MainButton("I'm safe", Modifier.heightIn(min = 60.dp)) { ending = true }
        Spacer(Modifier.height(8.dp))
        QuietButton("Call $number") { context.dialEmergency(number) }
    }) {
        // Reads out the newest result, which is shown in the steps below.
        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) { SosBadge(report.headline) }
        sos.problem?.let {
            Text(
                it, style = MaterialTheme.typography.bodyLarge, color = LocalRoamColors.current.sosText, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 8.dp),
            )
        }
        CardGroup {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                report.steps.forEachIndexed { i, step -> Step(step, report.steps.getOrNull(i + 1)) }
            }
        }
        val fix = me.fix ?: sos.fix
        Spacer(Modifier.height(12.dp))
        Small(
            if (fix == null) "Your location isn't known yet. Move to where your phone can see the sky, if that's safe."
            else "Your location is from ${ageInSentence(fix.timeMs, now)}.",
        )
        if (sos.problem == null) Small("Repeats for about an hour, or until you tap I'm safe. Keep your phone near the radio.")
    }
    if (ending) Confirm("Are you safe?", if (sos.timesSent == 0) "This stops the SOS. Nothing has been sent yet." else "This stops the SOS and tells your group. Use it too if the SOS was a mistake.", "I'm safe", { ending = false }) {
        api.endSos()
        onEnded()
    }
}

@Composable
private fun SosBadge(words: String) {
    val c = LocalRoamColors.current
    Box(
        Modifier.size(84.dp).clip(CircleShape).background(c.sos).clearAndSetSemantics { contentDescription = words; liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) {
        Text("SOS", style = MaterialTheme.typography.titleLarge.copy(fontSize = with(LocalDensity.current) { 24.dp.toSp() }), color = c.onSos, maxLines = 1)
    }
}

/** One step, joined to the next by a line down the left. */
@Composable
private fun Step(step: SosStep, next: SosStep?) {
    val c = MaterialTheme.colorScheme
    val good = LocalRoamColors.current.good
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics(mergeDescendants = true) {}) {
        Column(Modifier.width(24.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (step.done) Icon(Icons.Filled.CheckCircle, contentDescription = "Done", tint = good, modifier = Modifier.size(24.dp))
            else Box(Modifier.size(24.dp).padding(3.dp).border(2.dp, c.outline, CircleShape))
            if (next != null) Box(Modifier.padding(vertical = 2.dp).width(2.dp).weight(1f).background(if (next.done) good else c.outlineVariant))
        }
        Column(Modifier.weight(1f).padding(start = 14.dp, bottom = if (next != null) 20.dp else 4.dp).heightIn(min = 24.dp)) {
            Text(step.text, style = MaterialTheme.typography.titleMedium, fontWeight = if (step.done) null else FontWeight.Normal, color = if (step.done) c.onSurface else c.onSurfaceVariant)
            if (step.detail != null) Text(step.detail, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
    }
}

/** Takes over the whole screen, over everything, until it's answered. Dark in every theme, so it stands apart from the app. */
@Composable
fun IncomingSosScreen(api: RoamApi, sos: CrewSos, onComing: () -> Unit, onShowOnMap: (() -> Unit)?, onSilence: () -> Unit) {
    val me by api.me.collectAsStateWithLifecycle()
    val settings by api.settings.collectAsStateWithLifecycle()
    val members by api.members.collectAsStateWithLifecycle()
    val now = LocalNow.current
    RoamTheme(if (LocalRedNight.current) ThemeChoice.RED else ThemeChoice.DARK) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.border(5.dp, LocalRoamColors.current.sos, CircleShape).padding(11.dp)) {
                        Avatar(sos.name, members.firstOrNull { it.node == sos.node }?.color ?: (sos.node % 10).toInt(), 108.dp)
                    }
                    Text(
                        "${sos.name} needs help", style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 20.dp).semantics { heading(); liveRegion = LiveRegionMode.Assertive },
                    )
                    Centered("Last heard ${ageInSentence(sos.lastHeardMs, now)}", quiet = true)
                    if (sos.fix == null) Centered("No location yet. It shows here if it arrives.")
                    else WhereBlock(me, sos.fix, settings.units, sos.name, now, dial = 132.dp)
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MainButton("I'm coming", Modifier.heightIn(min = 60.dp), onClick = onComing)
                    if (largeText()) {
                        if (onShowOnMap != null) QuietButton("View on map", onClick = onShowOnMap)
                        QuietButton("Silence", onClick = onSilence)
                    } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (onShowOnMap != null) QuietButton("View on map", Modifier.weight(1f), onClick = onShowOnMap)
                        QuietButton("Silence", Modifier.weight(1f), onClick = onSilence)
                    }
                }
            }
        }
    }
}

/** After it's been answered: the same facts on an ordinary page, until it's over. */
@Composable
fun SosFromScreen(api: RoamApi, node: NodeNum, open: (Route) -> Unit, onBack: () -> Unit, showOnMap: (GeoPoint) -> Unit) {
    val all by api.crewSos.collectAsStateWithLifecycle()
    val me by api.me.collectAsStateWithLifecycle()
    val settings by api.settings.collectAsStateWithLifecycle()
    val now = LocalNow.current
    var closing by rememberSaveable { mutableStateOf(false) }
    val sos = all.firstOrNull { it.node == node }
    if (sos == null) {
        Page("This SOS is over", onBack) { Body("They said they're safe, or it was closed on this phone.") }
        return
    }
    Page("${sos.name} needs help", onBack, bottom = {
        if (!sos.iAmComing) {
            MainButton("I'm coming") { api.respondToSos(node) }
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            sos.fix?.let { f -> QuietButton("View on map", Modifier.weight(1f)) { showOnMap(f.point) } }
            QuietButton("Message", Modifier.weight(1f)) { open(Route.Chat(node)) }
        }
    }) {
        Centered("Started ${ageInSentence(sos.startedMs, now)}, last heard ${ageInSentence(sos.lastHeardMs, now)}", quiet = true)
        if (sos.iAmComing) Centered("You said you're coming.")
        if (sos.fix == null) Centered("No location yet. It shows here if it arrives.")
        else WhereBlock(me, sos.fix, settings.units, sos.name, now)
        CardGroup { Line("Close this SOS", detail = "Only on this phone, if you know it's over", onClick = { closing = true }) }
    }
    if (closing) Confirm("Close ${sos.name}'s SOS?", "Only do this if you know they're safe. It stays open on other phones.", "Close", { closing = false }) {
        onBack()
        api.closeSos(node)
    }
}

/** Stays on every screen until the SOS is over. */
@Composable
fun SosBanner(text: String, onClick: () -> Unit) {
    val c = LocalRoamColors.current
    Row(
        Modifier.fillMaxWidth().background(c.sos).clickable(role = Role.Button, onClickLabel = "open SOS", onClick = onClick)
            .heightIn(min = 56.dp).padding(horizontal = Gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = c.onSos, modifier = Modifier.weight(1f))
        Text("Open", style = MaterialTheme.typography.labelLarge, color = c.onSos, modifier = Modifier.padding(start = 16.dp))
    }
}
