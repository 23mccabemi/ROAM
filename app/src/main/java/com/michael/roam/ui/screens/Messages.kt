package com.michael.roam.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.GROUP
import com.michael.roam.model.Member
import com.michael.roam.model.Thread
import com.michael.roam.ui.Route
import com.michael.roam.ui.UiStore
import com.michael.roam.ui.age
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.preview

@Composable
fun MessagesScreen(api: RoamApi, store: UiStore, hold: SosHold, open: (Route) -> Unit, onBack: () -> Unit, onSos: () -> Unit) {
    val threads by api.threads.collectAsStateWithLifecycle()
    val members by api.members.collectAsStateWithLifecycle()
    val sorted = threads.sortedWith(compareByDescending<Thread> { it.id == GROUP }.thenByDescending { it.last?.timeMs ?: 0L })
    val rest = members.filter { m -> threads.none { it.id == m.node } }.sortedBy { it.name.lowercase() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
                item(key = "title") {
                    Row(Modifier.padding(4.dp)) { BackButton(onBack) }
                    Text("Messages", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(horizontal = Gutter).padding(bottom = 12.dp).semantics { heading() })
                }
                items(sorted, key = { "t${it.id}" }) { t ->
                    ThreadLine(t, members.firstOrNull { it.node == t.id }, store.draft(t.id)) { open(Route.Chat(t.id)) }
                    Hairline()
                }
                if (rest.isNotEmpty()) {
                    item(key = "others") { Section("Start a private message") }
                    items(rest, key = { "m${it.node}" }) { m ->
                        Line(m.name, leading = { Avatar(m.name, m.color, 36.dp) }, onClick = { open(Route.Chat(m.node)) })
                    }
                }
            }
            BottomBar(hold, onSosTap = { open(Route.SosSend) }, onSos = onSos) {
                QuietButton("Message the group", Modifier.weight(1f)) { open(Route.Chat(GROUP)) }
            }
        }
    }
}

@Composable
private fun ThreadLine(t: Thread, member: Member?, draft: String, onClick: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val unread = t.unread > 0
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 76.dp).padding(horizontal = Gutter, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OneLine(member?.name ?: t.title, MaterialTheme.typography.titleMedium, Modifier.weight(1f, fill = false))
                if (t.muted) Icon(Icons.Outlined.NotificationsOff, contentDescription = "Muted", tint = quiet, modifier = Modifier.padding(start = 8.dp).heightIn(max = 18.dp))
            }
            Text(
                if (draft.isNotEmpty()) "Draft: $draft" else preview(t),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (unread) FontWeight.SemiBold else null,
                color = if (unread) MaterialTheme.colorScheme.onSurface else quiet,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Column(Modifier.padding(start = 16.dp), horizontalAlignment = Alignment.End) {
            t.last?.let { Text(age(it.timeMs, LocalNow.current), style = MaterialTheme.typography.bodySmall, color = quiet) }
            if (unread) Text(
                "${t.unread} new",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { contentDescription = "${t.unread} unread" },
            )
        }
    }
}
