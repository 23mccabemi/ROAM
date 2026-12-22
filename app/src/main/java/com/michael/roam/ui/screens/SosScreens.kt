package com.michael.roam.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.LocalRoamColors
import kotlinx.coroutines.delay

private const val NO_PROMISE = "Radios can miss each other, so ROAM can't promise that anyone gets it."

/** Opens the dialler with the number filled in. The person still has to press call. */
private fun Context.dialEmergency(number: String) = open(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))

@Composable
private fun emergencyNumberHere(): String {
    val locale = LocalContext.current.resources.configuration.locales[0]
    return emergencyNumber(locale?.country ?: "")
}

/** What a tap on SOS opens: the same button, much larger, with what it does. */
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
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.padding(4.dp)) { BackButton(onBack) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text("Send an SOS", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(horizontal = Gutter).padding(bottom = 8.dp).semantics { heading() })
                Body(
                    when {
                        fix == null -> "Tells everyone in your group that you need help. Your phone hasn't found your position yet, so it goes out without one and is updated when it does."
                        now - fix.timeMs > 5 * 60_000L -> "Sends your name and your last position, from ${ageInSentence(fix.timeMs, now)}, to everyone in your group."
                        else -> "Sends your name and position to everyone in your group."
                    } + " It repeats for about an hour, or until you say you're safe.",
                )
                if (radio.state != LinkState.READY) Body("Your radio isn't connected. The SOS goes out as soon as it is.", Modifier.padding(top = 8.dp))
                Small(NO_PROMISE, Modifier.padding(top = 8.dp))
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = Gutter), horizontalAlignment = Alignment.CenterHorizontally) {
                if (crewSos == null) {
                    Box(
                        Modifier.padding(vertical = 12.dp).size(208.dp).clip(CircleShape).holdToSend(hold, onTap = { confirming = true }, onSend = onSend),
                        contentAlignment = Alignment.Center,
                    ) {
                        HoldRing(hold.progress, Modifier.size(208.dp), track = MaterialTheme.colorScheme.outlineVariant, fill = c.sos)
                        Column(Modifier.size(168.dp).clip(CircleShape).background(c.sos), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("SOS", style = MaterialTheme.typography.displayMedium, color = c.onSos)
                        }
                    }
                    Text("Hold until the ring is full", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    TextAction("Send without holding") { confirming = true }
                }
                QuietButton("Call $number", Modifier.padding(top = 4.dp, bottom = 12.dp)) { context.dialEmergency(number) }
            }
        }
    }
    if (confirming) Confirm("Send an SOS now?", "Everyone in your group gets it.", "Send SOS", { confirming = false }, onSend)
}

@Composable
fun MySosScreen(api: RoamApi, onBack: () -> Unit, onEnded: () -> Unit) {
    val current by api.mySos.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    val me by api.me.collectAsStateWithLifecycle()
    val now = LocalNow.current
    val context = LocalContext.current
    val number = emergencyNumberHere()
    val settings by api.settings.collectAsStateWithLifecycle()
    val c = LocalRoamColors.current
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
        MainButton("I'm safe") { ending = true }
        Spacer(Modifier.height(8.dp))
        QuietButton("Call emergency services ($number)") { context.dialEmergency(number) }
    }) {
        Text(
            report.headline, style = MaterialTheme.typography.displaySmall, color = c.sos,
            modifier = Modifier.padding(horizontal = Gutter).semantics { liveRegion = LiveRegionMode.Polite },
        )
        sos.problem?.let { Body(it, Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(20.dp))
        report.steps.forEach { step ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = Gutter, vertical = 8.dp).semantics(mergeDescendants = true) {}) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    if (step.done) Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(24.dp))
                    else Box(Modifier.size(12.dp, 2.dp).background(MaterialTheme.colorScheme.outline))
                }
                Text(
                    step.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp),
                    color = if (step.done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        val fix = me.fix ?: sos.fix
        Body(
            if (fix == null) "Your phone hasn't found your position yet. Move to where it can see the sky if that's safe."
            else "Your position is from ${ageInSentence(fix.timeMs, now)}" + (fix.accuracyM?.let { ", within ${distance(it.toDouble(), settings.units)}" } ?: "") + ".",
        )
        Body("ROAM repeats it for about an hour, or until you tap I'm safe. Keep your phone near the radio.")
        Small(NO_PROMISE)
    }
    if (ending) Confirm("Are you safe?", if (sos.timesSent == 0) "This stops the SOS. Nothing has been sent yet." else "This stops the SOS and lets your group know. Use it too if the SOS was a mistake.", "I'm safe", { ending = false }) {
        api.endSos()
        onEnded()
    }
}

/** Takes over the whole screen, over everything, until it's answered. */
@Composable
fun IncomingSosScreen(api: RoamApi, sos: CrewSos, onComing: () -> Unit, onShowOnMap: (() -> Unit)?, onSilence: () -> Unit) {
    val me by api.me.collectAsStateWithLifecycle()
    val settings by api.settings.collectAsStateWithLifecycle()
    val c = LocalRoamColors.current
    val quiet = c.onSos.copy(alpha = 0.92f)
    Surface(Modifier.fillMaxSize(), color = c.sos, contentColor = c.onSos) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 28.dp, bottom = 16.dp)) {
                Text(
                    "${sos.name} sent an SOS", style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.padding(horizontal = Gutter).semantics { heading(); liveRegion = LiveRegionMode.Assertive },
                )
                Text("Last heard ${ageInSentence(sos.lastHeardMs, LocalNow.current)}", style = MaterialTheme.typography.bodyLarge, color = quiet, modifier = Modifier.padding(horizontal = Gutter))
                Spacer(Modifier.height(24.dp))
                WhereBlock(me, sos.fix, settings.units, sos.name, LocalNow.current, ink = c.onSos, quiet = quiet, arrow = c.onSos, ring = c.onSos.copy(alpha = 0.55f), dial = 170.dp)
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OnRedButton("I'm coming", filled = true, onClick = onComing)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onShowOnMap != null) OnRedButton("Show on map", Modifier.weight(1f), onClick = onShowOnMap)
                    OnRedButton("Silence", Modifier.weight(1f), onClick = onSilence)
                }
            }
        }
    }
}

@Composable
private fun OnRedButton(text: String, modifier: Modifier = Modifier, filled: Boolean = false, onClick: () -> Unit) {
    val c = LocalRoamColors.current
    Button(
        onClick = onClick, shape = MaterialTheme.shapes.medium, modifier = modifier.fillMaxWidth().heightIn(min = 60.dp),
        // The darker tint keeps white text readable on the brighter red of the dark theme too.
        colors = if (filled) ButtonDefaults.buttonColors(containerColor = c.onSos, contentColor = if (c.sos == Color.White) Color.White else Color(0xFF7A150D))
        else ButtonDefaults.buttonColors(containerColor = Color.Black.copy(alpha = if (c.sos == Color.White) 0.12f else 0.28f), contentColor = c.onSos),
    ) { Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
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
    Page("${sos.name} sent an SOS", onBack, bottom = {
        if (!sos.iAmComing) {
            MainButton("I'm coming") { api.respondToSos(node) }
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            sos.fix?.let { f -> QuietButton("Show on map", Modifier.weight(1f)) { showOnMap(f.point) } }
            QuietButton("Message", Modifier.weight(1f)) { open(Route.Chat(node)) }
        }
    }) {
        Small("Started ${ageInSentence(sos.startedMs, now)}, last heard ${ageInSentence(sos.lastHeardMs, now)}")
        if (sos.iAmComing) Body("You said you're coming.")
        Spacer(Modifier.height(16.dp))
        WhereBlock(me, sos.fix, settings.units, sos.name, now, arrow = LocalRoamColors.current.sos)
        Spacer(Modifier.height(16.dp))
        Hairline()
        Line("Close this SOS", detail = "Only on this phone, if you know it's over", onClick = { closing = true })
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
