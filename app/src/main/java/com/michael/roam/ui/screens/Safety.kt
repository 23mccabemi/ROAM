package com.michael.roam.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.CHECK_AGAIN_MS
import com.michael.roam.engine.RoamApi
import com.michael.roam.map.RANGE_GOOD
import com.michael.roam.map.RANGE_MIXED
import com.michael.roam.map.RANGE_NONE
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.LocalRoamColors
import kotlin.math.abs

/** "Everyone OK?": ask, answer, and see who has. */
@Composable
fun CheckInScreen(api: RoamApi, open: (Route) -> Unit, onBack: () -> Unit) {
    val current by api.checkIn.collectAsStateWithLifecycle()
    val members by api.members.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    val now = LocalNow.current
    val ready = radio.state == LinkState.READY
    val c = current
    Page("Everyone OK?", onBack, bottom = {
        when {
            c == null -> MainButton("Ask everyone", enabled = ready && members.isNotEmpty(), onClick = api::startCheckIn)
            !c.mine && c.myAnswer == null -> {
                MainButton("I'm OK") { api.answerCheckIn(true) }
                Spacer(Modifier.height(8.dp))
                QuietButton("Need a hand") { api.answerCheckIn(false) }
            }
            else -> {
                if (c.mine && members.any { it.node !in c.answers }) {
                    // People need a moment, and every question costs radio time.
                    val wait = c.askedMs + CHECK_AGAIN_MS - now
                    QuietButton(if (wait > 0) "Ask again in ${remaining(now + wait, now)}" else "Ask again", enabled = ready && wait <= 0, onClick = api::startCheckIn)
                    Spacer(Modifier.height(8.dp))
                }
                MainButton("Done") { api.closeCheckIn(); onBack() }
            }
        }
    }) {
        if (c == null) {
            Body("Everyone gets a question they can answer with one tap. You see who's OK and who hasn't answered yet.")
            if (members.isEmpty()) Small("Nobody else is in your group yet.") else if (!ready) Small("Connect your radio first.")
            return@Page
        }
        Body(if (c.mine) "You asked ${ageInSentence(c.askedMs, now)}." else "${c.byName} asked ${ageInSentence(c.askedMs, now)}.")
        CardGroup {
            if (!c.mine) c.myAnswer?.let { a ->
                Line("You", detail = answerWords(a, now) + if (c.answerSent) "" else ". Waiting for the radio", trailing = { AnswerIcon(a) })
            }
            // Whoever needs something comes first, then those still open.
            members.sortedWith(compareBy({ when (c.answers[it.node]?.ok) { false -> 0; null -> 1; true -> 2 } }, { it.name.lowercase() })).forEach { m ->
                val a = c.answers[m.node]
                Line(
                    m.name, leading = { Avatar(m.name, m.color) },
                    detail = when { a != null && m.node == c.by -> "Asked"; a != null -> answerWords(a, now); else -> "No answer yet. ${lastSeen(m, now)}" },
                    trailing = { if (a != null) AnswerIcon(a) else Icon(Icons.Outlined.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    onClick = { open(Route.Person(m.node)) },
                )
            }
        }
        if (members.any { c.answers[it.node]?.ok == false }) Small("In an emergency, SOS reaches further and keeps repeating.", Modifier.padding(top = 8.dp))
        else if (members.any { it.node !in c.answers }) Small("No answer usually means out of range, or a phone that's in a pocket.", Modifier.padding(top = 8.dp))
    }
}

private fun answerWords(a: CheckAnswer, now: Long) = (if (a.ok) "OK, " else "Needs a hand, ") + ageInSentence(a.timeMs, now)

@Composable
private fun AnswerIcon(a: CheckAnswer) {
    val roam = LocalRoamColors.current
    if (a.ok) Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = roam.good) else Icon(Icons.Outlined.PanTool, contentDescription = null, tint = roam.caution)
}

// ---- Separation

/** Round numbers in both units. */
private fun distances(u: Units) = if (u == Units.FEET_MILES) listOf(152, 402, 805, 1609) else listOf(150, 400, 800, 1600)
private val Quiet = listOf(30, 60, 120)

@Composable
fun ApartScreen(api: RoamApi, onBack: () -> Unit) {
    val s by api.settings.collectAsStateWithLifecycle()
    val me by api.me.collectAsStateWithLifecycle()
    val notify = rememberAsk(Need.NOTIFICATIONS) { api.permissionsChanged() }
    fun set(change: (Settings) -> Settings) { api.changeSettings(change); if (!notify.granted) notify.request() }
    Page("Separation alert", onBack) {
        Small("Your phone tells you when someone drops away from the group. It only uses what your radio already hears, so it costs nobody any radio battery.")
        CardGroup {
            SwitchLine("Too far away", "When someone gets further from you than this", s.farMeters > 0) { on -> set { it.copy(farMeters = if (on) distances(it.units)[1] else 0) } }
            if (s.farMeters > 0) Options(
                distances(s.units), distances(s.units).minByOrNull { abs(it - s.farMeters) },
                title = { distance(it.toDouble(), s.units).toString() },
            ) { m -> set { it.copy(farMeters = m) } }
        }
        CardGroup {
            SwitchLine("Gone quiet", "When nothing has been heard from someone for this long", s.quietMinutes > 0) { on -> set { it.copy(quietMinutes = if (on) Quiet[0] else 0) } }
            if (s.quietMinutes > 0) Options(Quiet, s.quietMinutes, title = { if (it < 60) "$it minutes" else if (it == 60) "1 hour" else "${it / 60} hours" }) { m -> set { it.copy(quietMinutes = m) } }
        }
        if (s.quietMinutes > 0) Small("Someone standing still is only heard about every 15 minutes, so a shorter wait would mostly be wrong. Quiet often just means hills, distance or a radio that's off.", Modifier.padding(top = 8.dp))
        if (s.farMeters > 0 && !me.sharing) Small("Your location sharing is off, so ROAM only knows where you are while it's open. Distance alerts pause when you put it away.", Modifier.padding(top = 8.dp))
    }
}

// ---- Range log

@Composable
fun RangeScreen(api: RoamApi, onBack: () -> Unit) {
    val s by api.settings.collectAsStateWithLifecycle()
    val cells by api.reach.collectAsStateWithLifecycle()
    var clearing by rememberSaveable { mutableStateOf(false) }
    Page("Range log", onBack) {
        Small("Marks where your radio could reach the group and where it couldn't, as you move around. It stays on this phone, and nothing extra is sent.")
        CardGroup {
            SwitchLine("Keep a log", null, s.rangeLog) { on -> api.changeSettings { it.copy(rangeLog = on) } }
            if (s.rangeLog) SwitchLine("Show on the map", null, s.rangeOnMap) { on -> api.changeSettings { it.copy(rangeOnMap = on) } }
        }
        if (s.rangeLog || cells.isNotEmpty()) CardGroup("Spots so far") {
            fun count(r: Reach) = cells.count { it.reach == r }.toString()
            Line("Contact", detail = "Someone was heard, or heard you", value = count(Reach.GOOD), leading = { Dot(RANGE_GOOD, true) })
            Line("Patchy", detail = "Worked sometimes", value = count(Reach.MIXED), leading = { Dot(RANGE_MIXED, true) })
            Line("No contact", detail = "A message nobody passed on, or 16 minutes without hearing anyone", value = count(Reach.NONE), leading = { Dot(RANGE_NONE, false) })
        }
        if (cells.isNotEmpty()) CardGroup { Line("Clear the log", titleColor = LocalRoamColors.current.sosText, onClick = { clearing = true }) }
        if (s.rangeLog) Small("With only one other radio, no contact can also mean that theirs was off.", Modifier.padding(top = 8.dp))
    }
    if (clearing) Confirm("Clear the range log?", "This removes ${cells.size} ${if (cells.size == 1) "spot" else "spots"} from this phone. It can't be undone.", "Clear", { clearing = false }, api::clearReach)
}

@Composable
private fun Dot(color: Int, filled: Boolean) {
    val m = Modifier.padding(horizontal = 4.dp).size(16.dp)
    Box(if (filled) m.background(Color(color), CircleShape) else m.border(2.5.dp, Color(color), CircleShape))
}

// ---- Practice

/** On top of every screen while practicing, so nobody mistakes it for the group they came with. */
@Composable
fun PracticeStrip(onLeave: () -> Unit) {
    val c = LocalRoamColors.current
    Row(
        Modifier.fillMaxWidth().background(c.action).statusBarsPadding().heightIn(min = 48.dp).padding(start = Gutter, end = 8.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.School, contentDescription = null, tint = c.onAction, modifier = Modifier.size(20.dp))
        Text("Practice. Nothing is sent.", style = MaterialTheme.typography.titleSmall, color = c.onAction, modifier = Modifier.weight(1f))
        TextAction("Leave", color = c.onAction, onClick = onLeave)
    }
}

/** SOS isn't practiced. Someone who needs help must never end up in a pretend one. */
@Composable
fun PracticeSosScreen(onBack: () -> Unit) {
    val leave = LocalPractice.current.leave
    Page("SOS is off in practice", onBack, bottom = {
        MainButton("Leave practice", onClick = leave)
        Spacer(Modifier.height(8.dp))
        QuietButton("Keep practicing", onClick = onBack)
    }) {
        Body("Nothing was sent. If you need help now, leave practice first and then hold the SOS button.")
        Body("With your own group, holding it sends your name and location to everyone, and repeats until another radio picks it up.", Modifier.padding(top = 12.dp))
    }
}
