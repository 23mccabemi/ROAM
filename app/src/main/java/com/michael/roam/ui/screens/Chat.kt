package com.michael.roam.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.HowToReg
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.MAX_PLACE_NAME_BYTES
import com.michael.roam.engine.MAX_TEXT_BYTES
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.LocalRoamColors
import com.michael.roam.ui.theme.memberColor
import kotlin.math.ceil
import kotlinx.coroutines.launch

private val QuickReplies = listOf("On my way", "OK", "Where are you?", "Wait for me")

/** Reactions are message content, so these are the one place emoji appear. */
private val Reactions = listOf("👍", "❤️", "😂", "❓", "👀", "🙏")

/** A shared position is only useful for a while. After that it leaves the map by itself. */
private const val SHARED_HOURS = 1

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
    val radio by api.radio.collectAsStateWithLifecycle()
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
    var followed by remember { mutableStateOf(newest?.id) }
    LaunchedEffect(newest?.id) {
        // Follow the conversation, but never pull someone away from what they're reading further up.
        if (newest != null && newest.id != followed && (newest.mine || list.firstVisibleItemIndex <= 2)) list.animateScrollToItem(0)
        followed = newest?.id
    }
    val seen = visible && atEnd
    LifecycleResumeEffect(thread, seen, newest?.id) {
        if (seen) api.markRead(thread)
        onPauseOrDispose { }
    }

    var replyTo by rememberSaveable { mutableStateOf<Long?>(null) }
    var acting by remember { mutableStateOf<Message?>(null) }
    var attaching by rememberSaveable { mutableStateOf(false) }
    val send: (String) -> Unit = { text ->
        api.send(thread, text, replyTo)
        replyTo = null
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            ChatHeader(
                name,
                subtitle = if (thread == GROUP) peopleCount(members.size) else member?.let { lastSeen(it, now) },
                avatar = {
                    if (thread == GROUP) GroupAvatar(name, 40.dp)
                    else Avatar(name, member?.color ?: messages.lastOrNull { !it.mine }?.fromColor ?: 0, 40.dp)
                },
                muted = info?.muted ?: member?.muted ?: false,
                onTitle = { open(if (thread == GROUP) Route.Group else Route.Person(thread)) },
                onMute = { api.setMuted(thread, it) },
                onSos = { open(Route.SosSend) },
                onBack = onBack,
            )
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
                val widest = maxWidth * 0.78f
                if (messages.isEmpty()) Text(
                    if (thread == GROUP) "Messages here go to everyone in the group." else "Only $name can read what you write here.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 40.dp),
                )
                LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true, contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(rows, key = { it.key }) { row ->
                        when (row) {
                            is ThreadRow.Day -> DayChip(row.label)
                            is ThreadRow.Item -> {
                                val m = row.message
                                val point = m.point
                                val onTap: () -> Unit = { if (canRetry(m)) api.retry(m) else if (point != null) showOnMap(point) }
                                val onHold = { acting = m }
                                if (m.isEvent) EventRow(m, onTap, onHold)
                                else BubbleRow(
                                    row, quoted = m.replyToPacket?.let { byPacket[it] }, group = thread == GROUP, recipient = member?.name, widest = widest,
                                    onTap = onTap, onLongPress = onHold, onPerson = { open(Route.Person(m.from)) },
                                )
                            }
                        }
                    }
                }
                if (!atEnd) ToNewest(info?.unread ?: 0, Modifier.align(Alignment.BottomEnd).padding(12.dp)) { scope.launch { list.animateScrollToItem(0) } }
            }
            if (thread != GROUP && member?.canMessagePrivately != true) NoPrivate(name) { open(Route.Chat(GROUP)) }
            else Composer(
                thread, store, note = composerNote(radio), replyTo = replyTo?.let { byPacket[it] }, onCancelReply = { replyTo = null },
                onAttach = { attaching = true }, onSend = send,
            )
        }
    }

    acting?.let { held ->
        // The mark can change while the sheet is open.
        val m = messages.firstOrNull { it.id == held.id } ?: held
        MessageSheet(
            m, recipient = member?.name, onDismiss = { acting = null },
            onReact = { api.react(m, it) },
            onReply = { replyTo = m.packetId },
            onRetry = { api.retry(m) },
            onDelete = { api.delete(m) },
        )
    }
    if (attaching) AttachSheet(
        me.fix, group = thread == GROUP, onDismiss = { attaching = false },
        onShare = { fix ->
            api.addPlace(PlaceKind.MEET, myPlaceName(me.name, MAX_PLACE_NAME_BYTES), fix.point, SHARED_HOURS)
            // It always goes to the whole group, so that's where it shows up.
            if (thread != GROUP) open(Route.Chat(GROUP))
        },
        onMark = { open(Route.Mark(null)) },
        onCheckIn = { open(Route.CheckIn) },
        onQuick = send,
    )
}

@Composable
private fun ChatHeader(
    name: String, subtitle: String?, avatar: @Composable () -> Unit, muted: Boolean,
    onTitle: () -> Unit, onMute: (Boolean) -> Unit, onSos: () -> Unit, onBack: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.background(c.surface).windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).statusBarsPadding()
            .fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onBack)
        Row(
            Modifier.weight(1f).clip(MaterialTheme.shapes.small).clickable(onClickLabel = "open details", role = Role.Button, onClick = onTitle).heightIn(min = 52.dp).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            avatar()
            Column(Modifier.weight(1f)) {
                OneLine(name, MaterialTheme.typography.titleMedium, Modifier.semantics { heading() })
                if (subtitle != null) OneLine(subtitle, MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
        }
        Box {
            IconAction(Icons.Outlined.MoreVert, "More") { menu = true }
            DropdownMenu(
                expanded = menu, onDismissRequest = { menu = false }, shape = MaterialTheme.shapes.medium,
                // A menu is its own window, outside the red filter, so it gets a dark red of its own.
                containerColor = if (LocalRedNight.current) Color(0xFF2A0704) else c.surfaceContainerHigh,
            ) {
                val ink = if (LocalRedNight.current) Color(0xFFFF2A1A) else c.onSurface
                DropdownMenuItem(
                    text = { Text(if (muted) "Unmute" else "Mute", style = MaterialTheme.typography.bodyLarge, color = ink) },
                    leadingIcon = { Icon(if (muted) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff, contentDescription = null, tint = ink) },
                    onClick = { menu = false; onMute(!muted) },
                )
                val red = if (LocalRedNight.current) ink else LocalRoamColors.current.sosText
                DropdownMenuItem(
                    text = { Text("Emergency SOS", style = MaterialTheme.typography.bodyLarge, color = red) },
                    leadingIcon = { Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = red) },
                    onClick = { menu = false; onSos() },
                )
            }
        }
    }
}

@Composable
private fun DayChip(label: String) {
    Box(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
        Text(
            label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 5.dp).semantics { heading() },
        )
    }
}

@Composable
private fun ToNewest(unread: Int, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = CircleShape, color = c.surfaceContainerHigh, contentColor = c.onSurface, shadowElevation = 4.dp, modifier = modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = if (unread > 0) "New messages" else "Newest messages", modifier = Modifier.size(24.dp))
            if (unread > 0) Text("$unread", style = MaterialTheme.typography.labelLarge, color = c.primary, modifier = Modifier.padding(horizontal = 6.dp))
        }
    }
}

/** An SOS, or its end. It concerns everyone, so it runs across the chat. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EventRow(m: Message, onTap: () -> Unit, onLongPress: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val safe = m.kind == MessageKind.SAFE
    val fill = if (safe) LocalRoamColors.current.good.copy(alpha = 0.16f).compositeOver(c.background) else c.errorContainer
    val ink = if (safe) c.onSurface else c.onErrorContainer
    Box(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.clip(MaterialTheme.shapes.medium).background(fill)
                .combinedClickable(onClickLabel = if (m.point != null) "view on map" else null, onLongClickLabel = "show options", onLongClick = onLongPress, onClick = onTap)
                .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(if (safe) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(eventWords(m), style = MaterialTheme.typography.titleSmall, color = ink)
                // The official app's alerts carry their own words.
                if (!safe && !m.mine && m.text.isNotBlank() && m.text != "I need help.") Text(m.text, style = MaterialTheme.typography.bodyMedium, color = ink)
                Text(
                    buildString {
                        append(clock(m.timeMs))
                        if (!safe) append(if (m.point != null) ", view on map" else ", sent without a location")
                    },
                    style = MaterialTheme.typography.bodySmall, color = ink,
                )
                if (m.mine && tickFor(m) in setOf(Tick.CLOCK, Tick.FAILED)) Text(deliveryWords(m, null), style = MaterialTheme.typography.bodySmall, color = ink)
            }
        }
    }
}

/** Mine on the right, everyone else's on the left with their picture beside the last of a run. */
@Composable
private fun BubbleRow(
    row: ThreadRow.Item, quoted: Message?, group: Boolean, recipient: String?, widest: Dp,
    onTap: () -> Unit, onLongPress: () -> Unit, onPerson: () -> Unit,
) {
    val m = row.message
    val top = if (row.first) 8.dp else 2.dp
    if (m.mine) Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = top), horizontalAlignment = Alignment.End) {
        Bubble(row, quoted, named = false, recipient = recipient, onTap = onTap, onLongPress = onLongPress, modifier = Modifier.widthIn(max = widest))
        ReactionChip(m)
        if (canRetry(m)) Text(
            failedLine(m), style = MaterialTheme.typography.bodySmall, color = LocalRoamColors.current.sosText, textAlign = TextAlign.End,
            modifier = Modifier.clickable(role = Role.Button, onClick = onTap).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 6.dp),
        )
    } else Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = top), verticalAlignment = Alignment.Bottom) {
        if (group) {
            if (row.last) Box(Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onPerson).semantics { contentDescription = "Open ${m.fromName}" }) { Avatar(m.fromName, m.fromColor, 32.dp) }
            else Spacer(Modifier.width(32.dp))
        }
        Column(Modifier.padding(start = if (group) 6.dp else 4.dp)) {
            Bubble(row, quoted, named = group && row.first, recipient = recipient, onTap = onTap, onLongPress = onLongPress, modifier = Modifier.widthIn(max = widest))
            ReactionChip(m)
        }
    }
}

/** Someone's colour, adjusted so their name reads as small text on [on]. */
@Composable
private fun nameColor(index: Int, on: Color): Color = remember(index, on) { Color(readable(memberColor(index).toArgb(), on.toArgb())) }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    row: ThreadRow.Item, quoted: Message?, named: Boolean, recipient: String?,
    onTap: () -> Unit, onLongPress: () -> Unit, modifier: Modifier,
) {
    val m = row.message
    val roam = LocalRoamColors.current
    val c = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val fill = if (m.mine) roam.bubbleMine else roam.bubbleTheirs
    val ink = if (m.mine) roam.onBubbleMine else c.onSurface
    val quiet = if (m.mine) ink.copy(alpha = 0.75f) else c.onSurfaceVariant
    val tail = if (row.last) 5.dp else 18.dp
    val shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = if (m.mine) 18.dp else tail, bottomEnd = if (m.mine) tail else 18.dp)
    val lines = remember { arrayOfNulls<TextLayoutResult>(1) }
    BubbleLayout(
        modifier.clip(shape).background(fill).combinedClickable(
            onClickLabel = if (canRetry(m)) "try again" else if (m.point != null) "view on map" else null, onLongClickLabel = "react, reply or copy",
            onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLongPress() },
            onClick = onTap,
        ).padding(horizontal = 12.dp, vertical = 7.dp),
        lines,
        top = {
            if (named) OneLine(m.fromName, MaterialTheme.typography.labelMedium, Modifier.padding(bottom = 2.dp), color = nameColor(m.fromColor, fill))
            if (m.replyToPacket != null) Quote(quoted, ink, fill, Modifier.padding(bottom = 4.dp, top = 2.dp))
        },
        body = {
            if (m.kind == MessageKind.PLACE) Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(ink.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Place, contentDescription = "Place", tint = ink, modifier = Modifier.size(24.dp))
                }
                Column(Modifier.padding(start = 10.dp)) {
                    Text(m.text.ifBlank { "Marked place" }, style = MaterialTheme.typography.titleMedium, color = ink)
                    if (m.point != null && !canRetry(m)) Text("View on map", style = MaterialTheme.typography.labelLarge, color = if (m.mine) ink else c.primary)
                }
            } else Text(m.text, style = MaterialTheme.typography.bodyLarge, color = ink, onTextLayout = { lines[0] = it })
        },
        meta = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(clock(m.timeMs), style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1)
                if (m.mine) TickIcon(m, recipient, quiet)
            }
        },
    )
}

/** Puts the time after the last words when there's room, and under them when there isn't. [lines] is filled in as the text is measured. */
@Composable
private fun BubbleLayout(modifier: Modifier, lines: Array<TextLayoutResult?>, top: @Composable () -> Unit, body: @Composable () -> Unit, meta: @Composable () -> Unit) {
    Layout(contents = listOf(top, body, meta), modifier = modifier) { (tops, bodies, metas), constraints ->
        val max = constraints.maxWidth
        val text = bodies.first().measure(Constraints(maxWidth = max))
        val time = metas.first().measure(Constraints(maxWidth = max))
        // Wrapped text reports the full width it was given, so the bubble is fitted to the longest line.
        val laid = lines[0]?.takeIf { l -> (0 until l.lineCount).all { l.getLineLeft(it) <= 0f } }
        val textWidth = if (laid == null) text.width else ceil((0 until laid.lineCount).maxOf { laid.getLineRight(it) }).toInt().coerceAtMost(text.width)
        val besideWidth = if (laid == null) Int.MAX_VALUE else ceil(laid.getLineRight(laid.lineCount - 1)).toInt() + 10.dp.roundToPx() + time.width
        val beside = besideWidth <= max
        val wanted = maxOf(if (beside) maxOf(textWidth, besideWidth) else maxOf(textWidth, time.width), tops.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0)
        val width = wanted.coerceAtMost(max).coerceAtLeast(constraints.minWidth)
        val above = tops.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
        val textY = above.sumOf { it.height }
        val timeY = if (beside) textY + text.height - time.height + 3.dp.roundToPx() else textY + text.height + 1.dp.roundToPx()
        layout(width, maxOf(textY + text.height, timeY + time.height)) {
            var y = 0
            above.forEach { it.place(0, y); y += it.height }
            text.place(0, textY)
            time.place(width - time.width, timeY)
        }
    }
}

@Composable
private fun Quote(quoted: Message?, ink: Color, bubble: Color, modifier: Modifier) {
    val fill = ink.copy(alpha = 0.09f).compositeOver(bubble)
    val who = if (quoted == null) MaterialTheme.colorScheme.onSurfaceVariant else nameColor(quoted.fromColor, fill)
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(fill).height(IntrinsicSize.Min)) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(who))
        Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
            if (quoted != null) OneLine(if (quoted.mine) "You" else quoted.fromName, MaterialTheme.typography.labelMedium, color = who)
            OneLine(quoted?.let(::quoteText) ?: "A message this phone doesn't have", MaterialTheme.typography.bodyMedium, color = ink)
        }
    }
}

private fun quoteText(m: Message) = if (m.isEvent) eventWords(m) else m.text

/** What the radio proved about one of my messages, as a small mark. */
@Composable
internal fun TickIcon(m: Message, recipient: String?, tint: Color) {
    val tick = tickFor(m)
    Icon(
        when (tick) {
            Tick.CLOCK -> Icons.Outlined.Schedule
            Tick.ONE -> Icons.Outlined.Done
            Tick.TWO -> Icons.Outlined.DoneAll
            Tick.FAILED -> Icons.Outlined.ErrorOutline
        },
        contentDescription = deliveryWords(m, recipient),
        tint = if (tick == Tick.FAILED) LocalRoamColors.current.sosText else tint,
        modifier = Modifier.size(with(LocalDensity.current) { 15.sp.toDp() }),
    )
}

/** Sits on the bubble's lower edge. Who reacted is under Info. */
@Composable
private fun ReactionChip(m: Message) {
    if (m.reactions.isEmpty()) return
    val c = MaterialTheme.colorScheme
    val count = m.reactions.values.sumOf { it.size }
    val spoken = m.reactions.entries.joinToString(", ") { (emoji, names) -> "$emoji ${joinNames(names)}" }
    Surface(
        shape = CircleShape, color = c.surfaceContainerHigh, border = BorderStroke(2.dp, c.background),
        modifier = Modifier.padding(horizontal = 10.dp).offset(y = (-6).dp).clearAndSetSemantics { contentDescription = spoken },
    ) {
        Text(
            m.reactions.keys.joinToString("") + if (count > 1) " $count" else "",
            style = MaterialTheme.typography.labelMedium, color = c.onSurface, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun NoPrivate(name: String, onGroup: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "Private messages to $name aren't ready yet. Their radio hasn't shared its key with yours.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        TextAction("Message the group instead", onClick = onGroup)
    }
}

@Composable
private fun Composer(
    thread: ThreadId, store: UiStore, note: String?, replyTo: Message?, onCancelReply: () -> Unit,
    onAttach: () -> Unit, onSend: (String) -> Unit,
) {
    var text by remember(thread) { mutableStateOf(store.draft(thread)) }
    fun change(t: String) {
        text = t
        store.setDraft(thread, t)
        draftEdits.intValue++
    }
    val room = roomLeft(text.trim(), MAX_TEXT_BYTES)
    val fits = utf8Size(text.trim()) <= MAX_TEXT_BYTES
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).padding(bottom = 6.dp)) {
        if (note != null) Text(
            note, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (replyTo != null) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).height(IntrinsicSize.Min)) {
                Box(Modifier.width(4.dp).fillMaxHeight().clip(CircleShape).background(memberColor(replyTo.fromColor)))
                Column(Modifier.padding(start = 10.dp)) {
                    OneLine("Reply to ${if (replyTo.mine) "yourself" else replyTo.fromName}", MaterialTheme.typography.titleSmall)
                    OneLine(quoteText(replyTo), MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
            }
            IconAction(Icons.Outlined.Close, "Cancel reply", onClick = onCancelReply)
        }
        if (room != null) Text(
            room, style = MaterialTheme.typography.bodySmall, color = if (fits) c.onSurfaceVariant else LocalRoamColors.current.sosText, textAlign = TextAlign.End,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 72.dp, bottom = 2.dp),
        )
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.padding(bottom = 2.dp)) { IconAction(Icons.Outlined.Add, "Attach", tint = c.onSurfaceVariant, onClick = onAttach) }
            TextField(
                value = text, onValueChange = { change(it) },
                placeholder = { OneLine("Message", MaterialTheme.typography.bodyLarge) },
                textStyle = MaterialTheme.typography.bodyLarge, maxLines = 5, shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = c.surfaceContainerHigh, unfocusedContainerColor = c.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    focusedPlaceholderColor = c.onSurfaceVariant, unfocusedPlaceholderColor = c.onSurfaceVariant,
                ),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.weight(1f),
            )
            FilledIconButton(
                onClick = {
                    val t = text.trim()
                    onSend(t)
                    change("")
                },
                enabled = text.isNotBlank() && fits, shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = LocalRoamColors.current.action, contentColor = LocalRoamColors.current.onAction,
                    disabledContainerColor = c.surfaceContainerHigh, disabledContentColor = c.onSurfaceVariant,
                ),
                modifier = Modifier.padding(start = 8.dp, bottom = 4.dp).size(48.dp),
            ) { Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send", modifier = Modifier.size(22.dp)) }
        }
    }
}

/** A panel that slides up from the bottom, for a few choices about one thing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // The visible panel is drawn inside, where the red filter can cover it: a sheet is its own window.
        containerColor = Color.Transparent, dragHandle = null, contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth().clip(shape).nightRed(LocalRedNight.current)) {
            Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(top = 10.dp, bottom = 12.dp)) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp).size(32.dp, 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outline))
                content()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MessageSheet(
    m: Message, recipient: String?, onDismiss: () -> Unit,
    onReact: (String) -> Unit, onReply: () -> Unit, onRetry: () -> Unit, onDelete: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var info by remember { mutableStateOf(false) }
    Sheet(onDismiss) {
        if (info) {
            DialogTitle("Message info")
            if (m.mine) Row(Modifier.padding(horizontal = Gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TickIcon(m, recipient, MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tickMeaning(m, recipient), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            } else Line("From", value = m.fromName)
            Line("Time", value = "${dayLabel(m.timeMs, LocalNow.current)}, ${clock(m.timeMs)}")
            m.reactions.forEach { (emoji, names) -> Line("$emoji  ${names.joinToString(", ")}") }
            return@Sheet
        }
        // Both need the message's id on the air, which it gets when it's sent.
        if (m.packetId != 0L) {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Reactions.forEach { e ->
                    Box(Modifier.size(52.dp).clip(CircleShape).clickable(onClickLabel = "react", role = Role.Button) { onReact(e); onDismiss() }, contentAlignment = Alignment.Center) {
                        Text(e, style = MaterialTheme.typography.headlineMedium)
                    }
                }
            }
            Line("Reply", leading = { RowIcon(Icons.AutoMirrored.Outlined.Reply) }, onClick = { onReply(); onDismiss() })
        }
        if (canRetry(m)) Line("Try again", leading = { RowIcon(Icons.Outlined.Refresh) }, onClick = { onRetry(); onDismiss() })
        if (m.text.isNotEmpty()) Line("Copy", leading = { RowIcon(Icons.Outlined.ContentCopy) }, onClick = { clipboard.setText(AnnotatedString(m.text)); onDismiss() })
        Line("Info", leading = { RowIcon(Icons.Outlined.Info) }, onClick = { info = true })
        Line("Delete", detail = "Only from this phone", leading = { RowIcon(Icons.Outlined.Delete) }, onClick = { onDelete(); onDismiss() })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AttachSheet(fix: Fix?, group: Boolean, onDismiss: () -> Unit, onShare: (Fix) -> Unit, onMark: () -> Unit, onCheckIn: () -> Unit, onQuick: (String) -> Unit) {
    val now = LocalNow.current
    val audience = if (group) null else "Everyone in the group will see it"
    Sheet(onDismiss) {
        Line(
            "Share my location",
            detail = when {
                fix == null -> "Your phone hasn't found your location yet"
                now - fix.timeMs > 2 * 60_000L -> listOfNotNull("From ${ageInSentence(fix.timeMs, now)}", audience).joinToString(". ")
                else -> audience
            },
            leading = { RowIcon(Icons.Outlined.MyLocation) },
            onClick = if (fix == null) null else ({ onShare(fix); onDismiss() }),
        )
        Line("Mark a place", detail = audience, leading = { RowIcon(Icons.Outlined.Place) }, onClick = { onMark(); onDismiss() })
        if (group) Line("Everyone OK?", detail = "One tap to ask, one tap to answer", leading = { RowIcon(Icons.Outlined.HowToReg) }, onClick = { onCheckIn(); onDismiss() })
        Section("Quick replies")
        FlowRow(Modifier.padding(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickReplies.forEach { q -> Choice(q) { onQuick(q); onDismiss() } }
        }
    }
}
