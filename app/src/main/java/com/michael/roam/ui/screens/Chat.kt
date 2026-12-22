package com.michael.roam.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.MAX_TEXT_BYTES
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.LocalRoamColors
import com.michael.roam.ui.theme.memberColor
import kotlinx.coroutines.launch

private val QuickReplies = listOf("On my way", "OK", "Where are you?", "Wait for me")

/** Reactions are message content, so these are the one place emoji appear. */
private val Reactions = listOf("👍", "❤️", "😂", "❓", "👀", "🙏")

@Composable
fun ChatScreen(
    api: RoamApi, thread: ThreadId, store: UiStore,
    /** Nothing covers the thread, so what arrives really is seen. */
    visible: Boolean,
    open: (Route) -> Unit, onBack: () -> Unit, showOnMap: (GeoPoint) -> Unit,
) {
    val messages by remember(api, thread) { api.messages(thread) }.collectAsStateWithLifecycle()
    val threads by api.threads.collectAsStateWithLifecycle()
    val members by api.members.collectAsStateWithLifecycle()
    val crew by api.crew.collectAsStateWithLifecycle()
    val me by api.me.collectAsStateWithLifecycle()
    val settings by api.settings.collectAsStateWithLifecycle()
    val member = members.firstOrNull { it.node == thread }
    val info = threads.firstOrNull { it.id == thread }
    val now = LocalNow.current
    val name = if (thread == GROUP) info?.title?.ifBlank { null } ?: crew?.name ?: "Group" else member?.name ?: info?.title ?: "Private message"
    val rows = remember(messages, now / 60_000) { threadRows(messages, now).asReversed() }
    val byPacket = remember(messages) { messages.filter { it.packetId != 0L }.associateBy { it.packetId } }

    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val atEnd by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 120 } }
    val newest = messages.lastOrNull()
    var lastSeen by remember { mutableStateOf(newest?.id) }
    LaunchedEffect(newest?.id) {
        // Follow the conversation, but never pull someone away from what they're reading further up.
        if (newest != null && newest.id != lastSeen && (newest.mine || list.firstVisibleItemIndex <= 2)) list.animateScrollToItem(0)
        lastSeen = newest?.id
    }
    val seen = visible && atEnd
    LifecycleResumeEffect(thread, seen, newest?.id) {
        if (seen) api.markRead(thread)
        onPauseOrDispose { }
    }

    var replyTo by rememberSaveable { mutableStateOf<Long?>(null) }
    var acting by remember { mutableStateOf<Message?>(null) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            ChatHeader(
                name,
                subtitle = when {
                    thread == GROUP -> if (members.isEmpty()) "Nobody else yet" else if (members.size == 1) "You and 1 other" else "You and ${members.size} others"
                    member == null -> null
                    else -> whereIs(me.fix, member.fix, settings.units)?.short ?: if (member.lastHeardMs > 0) "Heard ${ageInSentence(member.lastHeardMs, now)}" else null
                },
                muted = info?.muted ?: member?.muted ?: false,
                onTitle = { open(if (thread == GROUP) Route.Group else Route.Person(thread)) },
                onMute = { api.setMuted(thread, it) },
                onSos = { open(Route.SosSend) },
                onBack = onBack,
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (messages.isEmpty()) Small(
                    if (thread == GROUP) "Messages here go to everyone in the group." else "Only $name can read what you write here.",
                    Modifier.align(Alignment.Center),
                )
                LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true, contentPadding = PaddingValues(vertical = 12.dp)) {
                    items(rows, key = { it.key }) { row ->
                        when (row) {
                            is ThreadRow.Day -> Text(
                                row.label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = Gutter).padding(top = 24.dp, bottom = 4.dp).semantics { heading() },
                            )
                            is ThreadRow.Item -> MessageRow(
                                row, quoted = row.message.replyToPacket?.let { byPacket[it] }, isReply = row.message.replyToPacket != null,
                                recipient = member?.name,
                                onTap = {
                                    val m = row.message
                                    val point = m.point
                                    when {
                                        m.delivery == Delivery.FAILED && m.mine && m.kind != MessageKind.SOS -> api.retry(m)
                                        point != null -> showOnMap(point)
                                    }
                                },
                                onLongPress = { acting = row.message },
                                onPerson = { open(Route.Person(row.message.from)) },
                            )
                        }
                    }
                }
                if (!atEnd && (info?.unread ?: 0) > 0) Surface(
                    onClick = { scope.launch { list.animateScrollToItem(0) } },
                    shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primary, shadowElevation = 2.dp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).heightIn(min = 48.dp),
                ) {
                    Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text("New messages", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (thread != GROUP && member?.canMessagePrivately != true) NoPrivate(name) { open(Route.Chat(GROUP)) }
            else Composer(
                thread, store, replyTo = replyTo?.let { byPacket[it] }, onCancelReply = { replyTo = null },
                hint = if (thread == GROUP) "Message the group" else "Message $name",
            ) { text ->
                api.send(thread, text, replyTo)
                replyTo = null
            }
        }
    }

    acting?.let { m ->
        MessageActions(
            m, onDismiss = { acting = null },
            onReact = { api.react(m, it) },
            onReply = { replyTo = m.packetId },
            onRetry = { api.retry(m) },
            onDelete = { api.delete(m) },
        )
    }
}

@Composable
private fun ChatHeader(
    name: String, subtitle: String?, muted: Boolean,
    onTitle: () -> Unit, onMute: (Boolean) -> Unit, onSos: () -> Unit, onBack: () -> Unit,
) {
    Column(Modifier.background(MaterialTheme.colorScheme.surface).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(onBack)
            Column(
                Modifier.weight(1f).clickable(onClickLabel = "open details", role = Role.Button, onClick = onTitle).heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                OneLine(name, MaterialTheme.typography.titleMedium, Modifier.semantics { heading() })
                if (subtitle != null) OneLine(subtitle, MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconAction(if (muted) Icons.Outlined.NotificationsOff else Icons.Outlined.Notifications, if (muted) "Muted. Turn notifications on" else "Mute") { onMute(!muted) }
            TextAction("SOS", color = LocalRoamColors.current.sos, onClick = onSos)
        }
        Hairline(0.dp)
    }
}

/** Other people's words sit directly on the page beside their colour. Only my own get a tinted block. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    row: ThreadRow.Item, quoted: Message?, isReply: Boolean, recipient: String?,
    onTap: () -> Unit, onLongPress: () -> Unit, onPerson: () -> Unit,
) {
    val m = row.message
    val c = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val failed = m.mine && m.delivery == Delivery.FAILED && m.kind != MessageKind.SOS
    val tapLabel = if (failed) "try again" else if (m.point != null) "show on map" else null
    val press = Modifier.combinedClickable(
        onClickLabel = tapLabel, onLongClickLabel = "react, reply or copy",
        onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLongPress() },
        onClick = onTap,
    )
    val top = if (row.first) 14.dp else 2.dp
    if (m.mine) {
        Column(Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, top = top), horizontalAlignment = Alignment.End) {
            Column(Modifier.clip(MaterialTheme.shapes.medium).background(c.primaryContainer).then(press).padding(horizontal = 14.dp, vertical = 10.dp)) {
                MessageBody(m, quoted, isReply, c.onPrimaryContainer)
            }
            Reacted(m)
            if (row.showDelivery || row.last) Text(
                buildString {
                    append(clock(m.timeMs))
                    if (row.showDelivery) append("  ").append(deliveryWords(m, recipient))
                    if (failed) append(". Tap to try again")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (failed) LocalRoamColors.current.caution else c.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                modifier = Modifier.padding(top = 3.dp, end = 2.dp).then(if (failed) Modifier.clickable(onClick = onTap) else Modifier),
            )
        }
    } else {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 32.dp, top = top)) {
            if (row.first) Box(
                Modifier.size(48.dp).clickable(onClickLabel = "open", role = Role.Button, onClick = onPerson).semantics { contentDescription = m.fromName },
                contentAlignment = Alignment.TopCenter,
            ) { Avatar(m.fromName, m.fromColor, 36.dp) }
            else Spacer(Modifier.width(48.dp))
            Column(Modifier.weight(1f).clip(MaterialTheme.shapes.small).then(press).heightIn(min = if (row.first) 48.dp else 32.dp).padding(start = 8.dp, end = 8.dp, bottom = 4.dp)) {
                if (row.first) Row {
                    OneLine(m.fromName, MaterialTheme.typography.titleSmall, Modifier.weight(1f, fill = false).alignByBaseline())
                    Text(clock(m.timeMs), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, modifier = Modifier.padding(start = 10.dp).alignByBaseline())
                }
                MessageBody(m, quoted, isReply, c.onSurface)
                Reacted(m)
            }
        }
    }
}

@Composable
private fun MessageBody(m: Message, quoted: Message?, isReply: Boolean, ink: androidx.compose.ui.graphics.Color) {
    val roam = LocalRoamColors.current
    if (isReply) Row(Modifier.height(IntrinsicSize.Min).padding(bottom = 6.dp)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(quoted?.let { memberColor(it.fromColor).first } ?: MaterialTheme.colorScheme.outline))
        Column(Modifier.padding(start = 8.dp)) {
            if (quoted != null) OneLine(if (quoted.mine) "You" else quoted.fromName, MaterialTheme.typography.labelMedium, color = ink)
            OneLine(quoted?.text ?: "A message this phone doesn't have", MaterialTheme.typography.bodyMedium, color = ink)
        }
    }
    when (m.kind) {
        MessageKind.TEXT -> Text(m.text, style = MaterialTheme.typography.bodyLarge, color = ink)
        MessageKind.PLACE -> {
            Text(m.text.ifBlank { "Marked a place" }, style = MaterialTheme.typography.titleMedium, color = ink)
            if (m.point != null) Text("Show on map", style = MaterialTheme.typography.labelLarge, color = if (m.mine) ink else MaterialTheme.colorScheme.primary)
        }
        MessageKind.SOS -> {
            Text(if (m.mine) "You sent an SOS" else "SOS from ${m.fromName}", style = MaterialTheme.typography.titleMedium, color = if (m.mine) ink else roam.sos)
            Text(if (m.point != null) "Show on map" else "Sent without a position", style = MaterialTheme.typography.labelLarge, color = if (m.mine) ink else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        MessageKind.SAFE -> Text(if (m.mine) "You said you're safe" else "${m.fromName} is safe", style = MaterialTheme.typography.titleMedium, color = ink)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Reacted(m: Message) {
    if (m.reactions.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
        m.reactions.forEach { (emoji, names) ->
            Text("$emoji ${joinNames(names)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NoPrivate(name: String, onGroup: () -> Unit) {
    Hairline(0.dp)
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Small("Private messages to $name aren't possible yet. Their radio hasn't shared its key with yours.")
        TextAction("Message the group instead", Modifier.padding(horizontal = 8.dp), onClick = onGroup)
    }
}

@Composable
private fun Composer(
    thread: ThreadId, store: UiStore, replyTo: Message?, onCancelReply: () -> Unit, hint: String,
    onSend: (String) -> Unit,
) {
    var text by remember(thread) { mutableStateOf(store.draft(thread)) }
    fun change(t: String) {
        text = t
        store.setDraft(thread, t)
    }
    val room = roomLeft(text.trim(), MAX_TEXT_BYTES)
    val fits = utf8Size(text.trim()) <= MAX_TEXT_BYTES
    val c = MaterialTheme.colorScheme
    Column(Modifier.background(c.surface)) {
        HorizontalDivider(color = c.outlineVariant)
        if (replyTo != null) Row(Modifier.fillMaxWidth().padding(start = Gutter), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text("Reply to ${if (replyTo.mine) "yourself" else replyTo.fromName}", style = MaterialTheme.typography.titleSmall)
                OneLine(replyTo.text, MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            }
            IconAction(Icons.Outlined.Close, "Cancel reply", onClick = onCancelReply)
        } else if (text.isEmpty()) Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QuickReplies.forEach { q ->
                Choice(q) { onSend(q) }
            }
        }
        if (room != null) Text(
            room, style = MaterialTheme.typography.bodySmall,
            color = if (fits) c.onSurfaceVariant else LocalRoamColors.current.caution,
            modifier = Modifier.padding(horizontal = Gutter).padding(top = 6.dp),
        )
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(
                value = text, onValueChange = { change(it) },
                placeholder = { OneLine(hint, MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant) },
                textStyle = MaterialTheme.typography.bodyLarge, maxLines = 5, shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(4.dp))
            IconButton(
                onClick = {
                    val t = text.trim()
                    onSend(t)
                    change("")
                },
                enabled = text.isNotBlank() && fits,
                colors = IconButtonDefaults.iconButtonColors(contentColor = c.primary),
                modifier = Modifier.size(56.dp),
            ) { Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MessageActions(m: Message, onDismiss: () -> Unit, onReact: (String) -> Unit, onReply: () -> Unit, onRetry: () -> Unit, onDelete: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    RoamDialog(onDismiss) {
        Small(if (m.mine) "You, ${clock(m.timeMs)}. ${deliveryWords(m, null)}." else "${m.fromName}, ${clock(m.timeMs)}")
        // Both need the message's id on the air, which it gets when it's sent.
        if (m.packetId != 0L) {
            FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                Reactions.forEach { e ->
                    Box(Modifier.size(48.dp).clickable(onClickLabel = "react", role = Role.Button) { onReact(e); onDismiss() }, contentAlignment = Alignment.Center) {
                        Text(e, style = MaterialTheme.typography.headlineMedium)
                    }
                }
            }
            Line("Reply", onClick = { onReply(); onDismiss() })
        }
        if (m.mine && m.delivery == Delivery.FAILED && m.kind != MessageKind.SOS) Line("Try again", onClick = { onRetry(); onDismiss() })
        if (m.text.isNotEmpty()) Line("Copy", onClick = { clipboard.setText(AnnotatedString(m.text)); onDismiss() })
        Line("Delete from this phone", onClick = { onDelete(); onDismiss() })
    }
}
