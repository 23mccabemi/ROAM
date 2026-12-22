package com.michael.roam.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*

@Composable
fun PersonScreen(api: RoamApi, node: NodeNum, open: (Route) -> Unit, onBack: () -> Unit, showOnMap: (GeoPoint) -> Unit) {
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

    Page(m.name, onBack, bottom = {
        MainButton("Message") { open(Route.Chat(m.node)) }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (fix != null) QuietButton("Show on map", Modifier.weight(1f)) { showOnMap(fix.point) }
            // The radio can't carry the question while it's away, and it isn't kept for later.
            QuietButton("Ask for location", Modifier.weight(1f), enabled = radio.state == LinkState.READY) { api.askLocation(m.node) }
        }
    }) {
        if (m.status.isNotBlank()) Body(m.status, Modifier.padding(bottom = 12.dp))
        WhereBlock(me, fix, settings.units, m.name, now)

        Section("Details")
        Line("Last heard", value = if (m.lastHeardMs > 0) age(m.lastHeardMs, now) else "Not yet")
        Line("Reached through", value = when (val h = m.hops) {
            null -> "Unknown"
            0 -> "Directly"
            1 -> "1 other radio"
            else -> "$h other radios"
        })
        Line("Phone battery", value = m.phoneBattery?.let { "$it%" } ?: "Unknown")
        Line("Radio battery", value = m.radioBattery?.let { "$it%" } ?: "Unknown")
        fix?.accuracyM?.let { Line("Position accuracy", value = "Within ${distance(it.toDouble(), settings.units)}") }
        fix?.altitudeM?.let { a -> Line("Altitude", value = if (settings.units == Units.FEET_MILES) "${(a * 3.28084).toInt()} ft" else "$a m") }
        Line("Radio ID", value = m.node.nodeId())
        Hairline()
        SwitchLine("Mute messages", "An SOS from ${m.name} still comes through.", m.muted) { api.setMuted(m.node, it) }
        if (members.size > 1) Line("Replace an old radio", detail = "If ${m.name} switched radios and is listed twice", onClick = { replacing = true })
        Line("Remove from this phone", detail = "They come back if their radio is heard again", onClick = { removing = true })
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
    dial: Dp = 200.dp,
) {
    val where = whereIs(me.fix, fix, units)
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter)) {
        if (where == null) {
            Text(if (fix == null) "No position yet" else "Distance unknown", style = MaterialTheme.typography.headlineMedium, color = ink)
            Text(
                if (fix == null) "$name hasn't shared a position that reached your radio."
                else "Your phone hasn't found your own position yet, so there's nothing to measure from.",
                style = MaterialTheme.typography.bodyLarge, color = quiet,
            )
            if (fix != null) Text("Their position is from ${ageInSentence(fix.timeMs, now)}.", style = MaterialTheme.typography.bodyLarge, color = quiet)
            return@Column
        }
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            if (where.close) Text("Close by", style = MaterialTheme.typography.displayMedium, color = ink)
            else Row {
                Text(where.distance.value, style = MaterialTheme.typography.displayLarge, color = ink, modifier = Modifier.alignByBaseline())
                Text(" ${where.distance.unit}", style = MaterialTheme.typography.headlineMedium, color = ink, modifier = Modifier.alignByBaseline())
            }
            val heading = me.headingDeg
            val direction = when {
                where.close -> "Too close for an arrow to be reliable"
                heading != null -> "${compassWord(where.bearing).replaceFirstChar { it.uppercase() }}, ${turnWords(relativeDeg(where.bearing, heading.toDouble()))}"
                else -> compassWord(where.bearing).replaceFirstChar { it.uppercase() }
            }
            Text(direction, style = MaterialTheme.typography.titleLarge, color = ink)
            if (fix != null) Text("Position from ${ageInSentence(fix.timeMs, now)}", style = MaterialTheme.typography.bodyLarge, color = quiet)
        }
        if (!where.close) {
            Spacer(Modifier.height(20.dp))
            Dial(where.bearing, me.headingDeg, dial, Modifier.align(Alignment.CenterHorizontally), arrow = arrow, ring = ring, mark = quiet)
        }
    }
}
