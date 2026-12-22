package com.michael.roam.ui.screens

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.GROUP
import com.michael.roam.model.Member
import com.michael.roam.model.Thread
import com.michael.roam.ui.Route
import com.michael.roam.ui.UiStore
import com.michael.roam.ui.initials
import com.michael.roam.ui.isEvent
import com.michael.roam.ui.listTime
import com.michael.roam.ui.theme.LocalRoamColors
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.preview

/** Counts edits to drafts. The chat list stays alive under an open chat and has to notice them. */
internal val draftEdits = mutableIntStateOf(0)

/** The Chat tab: the group first, then everyone in it, whether or not you've talked yet. */
@Composable
fun MessagesScreen(api: RoamApi, store: UiStore, open: (Route) -> Unit, modifier: Modifier = Modifier) {
    val threads by api.threads.collectAsStateWithLifecycle()
    val members by api.members.collectAsStateWithLifecycle()
    val crew by api.crew.collectAsStateWithLifecycle()
    val rows = remember(threads, members, crew) {
        val group = threads.firstOrNull { it.id == GROUP } ?: Thread(GROUP, crew?.name ?: "Group", null, 0, false)
        val talking = threads.filter { it.id != GROUP && it.last != null }.sortedByDescending { it.last?.timeMs ?: 0L }
        val quiet = members.filter { m -> talking.none { it.id == m.node } }.sortedBy { it.name.lowercase() }
            .map { Thread(it.node, it.name, null, 0, it.muted) }
        listOf(group) + talking + quiet
    }
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).statusBarsPadding(),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            item(key = "title") { BigTitle("Chat") }
            items(rows, key = { it.id }) { t ->
                val draft = remember(t.id, draftEdits.intValue) { store.draft(t.id) }
                ThreadLine(t, members.firstOrNull { it.node == t.id }, draft) { open(Route.Chat(t.id)) }
            }
            if (members.isEmpty()) item(key = "invite") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("It's just you so far.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    MainButton("Invite people", Modifier.padding(top = 16.dp).widthIn(max = 280.dp)) { open(Route.Group) }
                }
            }
        }
    }
}

@Composable
private fun ThreadLine(t: Thread, member: Member?, draft: String, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val quiet = c.onSurfaceVariant
    val unread = t.unread > 0
    val last = t.last
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val name = member?.name ?: t.title
        if (t.id == GROUP) GroupAvatar(name, 52.dp) else Avatar(name, member?.color ?: last?.takeIf { !it.mine }?.fromColor ?: 0, 52.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OneLine(name, MaterialTheme.typography.titleMedium, Modifier.weight(1f))
                if (last != null) Text(
                    listTime(last.timeMs, LocalNow.current, DateFormat.is24HourFormat(LocalContext.current)),
                    style = MaterialTheme.typography.bodySmall, color = if (unread) c.primary else quiet, maxLines = 1, modifier = Modifier.padding(start = 10.dp),
                )
            }
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (draft.isEmpty() && last != null && last.mine && !last.isEvent) TickIcon(last, member?.name, quiet)
                Text(
                    if (draft.isNotEmpty()) buildAnnotatedString {
                        withStyle(SpanStyle(color = c.primary)) { append("Draft: ") }
                        append(draft)
                    } else buildAnnotatedString {
                        // Without their key, a private message can't be written yet.
                        append(if (last == null && member != null && !member.canMessagePrivately) "Private messages aren't ready yet" else preview(t))
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (unread) FontWeight.SemiBold else null,
                    color = if (unread) c.onSurface else quiet,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (t.muted) Icon(Icons.Outlined.NotificationsOff, contentDescription = "Muted", tint = quiet, modifier = Modifier.padding(start = 4.dp).size(18.dp))
                if (unread) Box(
                    Modifier.padding(start = 4.dp).heightIn(min = 22.dp).widthIn(min = 22.dp).clip(CircleShape).background(LocalRoamColors.current.action).padding(horizontal = 6.dp, vertical = 2.dp)
                        .clearAndSetSemantics { contentDescription = "${t.unread} unread" },
                    contentAlignment = Alignment.Center,
                ) { Text(if (t.unread > 99) "99+" else "${t.unread}", style = MaterialTheme.typography.labelSmall, color = LocalRoamColors.current.onAction, maxLines = 1) }
            }
        }
    }
}

/** The group's letters with a small "people" mark, so it isn't taken for a person. */
@Composable
internal fun GroupAvatar(name: String, size: Dp) {
    val c = MaterialTheme.colorScheme
    Box(Modifier.size(size).clearAndSetSemantics {}) {
        Box(Modifier.fillMaxSize().clip(CircleShape).background(c.primaryContainer), contentAlignment = Alignment.Center) {
            Text(initials(name), color = LocalRoamColors.current.onActionContainer, maxLines = 1, style = MaterialTheme.typography.titleSmall.copy(fontSize = with(LocalDensity.current) { (size * 0.36f).toSp() }))
        }
        Box(
            Modifier.align(Alignment.BottomEnd).size(size * 0.42f).clip(CircleShape).background(c.background).padding(2.dp).clip(CircleShape).background(LocalRoamColors.current.action),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.Group, contentDescription = null, tint = LocalRoamColors.current.onAction, modifier = Modifier.size(size * 0.26f)) }
    }
}
