package com.michael.roam.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.outlined.SignalCellularConnectedNoInternet0Bar
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.LocalRoamColors

private const val LIGHT_M = 300.0

@Composable
fun PersonScreen(api: RoamApi, node: NodeNum, open: (Route) -> Unit, onBack: () -> Unit) {
    val members by api.members.collectAsStateWithLifecycle()
    val me by api.me.collectAsStateWithLifecycle()
    val settings by api.settings.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    val now = LocalNow.current
    val m = members.firstOrNull { it.node == node }
    if (m == null) {
        Page("Not in the group", onBack) { Body("This person has been removed from your list, or now uses a different radio.") }
        return
    }
    var replacing by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val fix = m.fix
    val close = api.closeBy.collectAsStateWithLifecycle().value?.takeIf { it.node == node }
    val where = whereIs(me.fix, fix, settings.units)
    // Only while this screen is showing: listening and asking both cost battery.
    LifecycleStartEffect(api, node) {
        api.seek(node)
        onStopOrDispose { api.seek(null) }
    }

    // Far away a light can't be seen, so it isn't offered.
    val offerLight = close?.light != null || close?.strength != null || where == null || where.meters < LIGHT_M

    LifecycleResumeEffect(api, node) {
        api.setFinding(node)
        onPauseOrDispose { api.setFinding(null) }
    }
    val finding by api.finding.collectAsStateWithLifecycle()

    Page(m.name, onBack, bottom = {
        // The radio can't carry the question while it's away, and it isn't kept for later.
        val ask: @Composable (Modifier) -> Unit = { mod -> QuietButton("Ask for location", mod, enabled = radio.state == LinkState.READY) { api.askLocation(m.node) } }
        val write: @Composable (Modifier) -> Unit = { mod ->
            // One main button per screen: up close that's the light.
            if (offerLight) QuietButton("Message", mod) { open(Route.Chat(m.node)) } else MainButton("Message", mod) { open(Route.Chat(m.node)) }
        }
        if (largeText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { ask(Modifier); write(Modifier) }
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ask(Modifier.weight(1f)); write(Modifier.weight(1f)) }
    }) {
        if (useCloseBlock(where, close)) CloseBlock(m.name, m.color, close)
        else {
            WhereBlock(me, fix, settings.units, m.name, now, closely = true, moving = m.moving)
            finding?.takeIf { it.node == node }?.let { FindRow(it, m.name.trim().substringBefore(' ').ifEmpty { "they" }) }
        }
        if (offerLight) LightCard(m.name, m.color, close?.light, canAsk = radio.state == LinkState.READY && m.canMessagePrivately, onAsk = { api.askLight(m.node) }, onStop = api::stopLight)

        CardGroup {
            Line("Last seen", value = if (m.lastHeardMs > 0) age(m.lastHeardMs, now) else "Not yet")
            Line("Signal", value = when (val h = m.hops) {
                null -> "Unknown"
                0 -> "Direct"
                1 -> "Through 1 radio"
                else -> "Through $h radios"
            })
            m.phoneBattery?.let { Line("Phone battery", value = "$it%") }
            m.radioBattery?.let { Line("Radio battery", value = "$it%") }
            fix?.accuracyM?.let { Line("Accuracy", value = "Within ${distance(it.toDouble(), settings.units)}") }
            fix?.altitudeM?.let { a -> Line("Altitude", value = if (settings.units == Units.FEET_MILES) "${(a * 3.28084).toInt()} ft" else "$a m") }
        }
        CardGroup {
            SwitchLine("Mute messages", "An SOS still comes through", m.muted) { api.setMuted(m.node, it) }
            if (members.size > 1) Line("They got a new radio", detail = "Combine two entries for the same person", onClick = { replacing = true })
            Line("Remove", titleColor = LocalRoamColors.current.sosText, onClick = { removing = true })
        }
    }

    if (replacing) ReplaceDialog(m, members.filter { it.node != node }, onDismiss = { replacing = false }) { old ->
        replacing = false
        api.mergeMembers(old, m.node)
    }
    if (removing) Confirm("Remove ${m.name}?", "This removes ${m.name} from the list on this phone. They stay in the group.", "Remove", { removing = false }) {
        onBack()
        api.removeMember(m.node)
    }
}

/** One quiet line on what's being done about the position's age. */
@Composable
private fun FindRow(f: Finding, name: String) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val words = when (f.step) {
        FindStep.ASKING -> "Asking for a new position"
        FindStep.FRESH -> "Updates while you or $name move"
        FindStep.STILL -> "You're both standing still"
        FindStep.NO_ANSWER -> "No answer yet. $name may be out of range or not sharing. ROAM keeps trying."
        FindStep.STUCK -> "Can't update. ${f.problem.orEmpty()}"
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp).padding(bottom = 4.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = Modifier.size(16.dp)
        when {
            f.step == FindStep.ASKING && !LocalStill.current -> CircularProgressIndicator(icon, color = quiet, strokeWidth = 2.dp)
            f.step == FindStep.STILL -> Icon(Icons.Outlined.PauseCircleOutline, null, icon, tint = quiet)
            f.step == FindStep.NO_ANSWER || f.step == FindStep.STUCK -> Icon(Icons.Outlined.SignalCellularConnectedNoInternet0Bar, null, icon, tint = quiet)
            else -> Icon(Icons.Outlined.Sync, null, icon, tint = quiet)
        }
        Text(words, style = MaterialTheme.typography.bodyMedium, color = quiet, modifier = Modifier.weight(1f, fill = false).padding(start = 8.dp))
    }
}

@Composable
private fun ReplaceDialog(m: Member, others: List<Member>, onDismiss: () -> Unit, onPick: (NodeNum) -> Unit) {
    var old by remember { mutableStateOf<Member?>(null) }
    RoamDialog(onDismiss) {
        DialogTitle("Which one is the old radio?")
        Body("Its messages move to ${m.name} and the old entry goes away. This can't be undone.")
        Options(others, old, title = { it.name }, detail = { it.node.nodeId() }, onPick = { old = it })
        DialogButtons(if (old != null) "Replace" else null, onDismiss) { old?.let { onPick(it.node) } }
    }
}

/** Distance and direction, large enough to read at arm's length while walking. */
@Composable
fun WhereBlock(
    me: Me, fix: Fix?, units: Units, name: String, now: Long,
    ink: Color = MaterialTheme.colorScheme.onSurface,
    quiet: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    arrow: Color = MaterialTheme.colorScheme.primary,
    ring: Color = MaterialTheme.colorScheme.outlineVariant,
    dial: Dp = 220.dp,
    /** Counts the seconds, for a position that's being kept fresh. */
    closely: Boolean = false,
    moving: Boolean = false,
) {
    val where = whereIs(me.fix, fix, units)
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (where == null) {
            Text(if (fix == null) "No location yet" else "Distance unknown", style = MaterialTheme.typography.headlineMedium, color = ink, textAlign = TextAlign.Center)
            Text(
                if (fix == null) "Ask $name for it, or wait until they're in range." else "Your phone is still looking for your own position.",
                style = MaterialTheme.typography.bodyLarge, color = quiet, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
            )
            if (fix != null) Text("Updated ${ageInSentence(fix.timeMs, now)}", style = MaterialTheme.typography.bodyMedium, color = quiet)
            return@Column
        }
        val heading = me.headingDeg
        if (!where.close) {
            Dial(where.bearing, heading, dial, arrow = arrow, ring = ring, mark = quiet)
            Spacer(Modifier.height(20.dp))
        }
        Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (where.close) "Close by" else where.distance.toString(), style = MaterialTheme.typography.displayMedium, color = ink)
            Text(
                when {
                    where.close -> "Look around"
                    heading != null -> turnWords(relativeDeg(where.bearing, heading.toDouble())).replaceFirstChar { it.uppercase() }
                    else -> "To the ${compassWord(where.bearing)}"
                },
                style = MaterialTheme.typography.titleLarge, color = ink, textAlign = TextAlign.Center,
            )
            if (fix != null) Text("Updated ${if (closely && now - fix.timeMs < 60_000) ageClosely(fix.timeMs, now) else fixWords(fix, moving, now)}", style = MaterialTheme.typography.bodyMedium, color = quiet, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
