package com.michael.roam.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.AddLocationAlt
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BatteryFull
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.HowToReg
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.map.about
import com.michael.roam.model.*
import com.michael.roam.model.Thread
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.LocalRoamColors
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The Map tab: a full map, the group's people in a sheet below, and a few floating controls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    api: RoamApi,
    slots: Slots,
    control: MapControl,
    store: UiStore,
    hold: SosHold,
    dark: Boolean,
    /** Another screen is on top, so Back isn't ours. */
    covered: Boolean,
    /** Changes when something should be shown on the map, which the open sheet would hide. */
    showMap: Int,
    open: (Route) -> Unit,
    onSos: () -> Unit,
    say: (String) -> Unit,
) {
    val me by api.me.collectAsStateWithLifecycle()
    val crew by api.crew.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    val members by api.members.collectAsStateWithLifecycle()
    val places by api.places.collectAsStateWithLifecycle()
    val sos by api.crewSos.collectAsStateWithLifecycle()
    val settings by api.settings.collectAsStateWithLifecycle()
    val threads by api.threads.collectAsStateWithLifecycle()
    val reach by api.reach.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val location = rememberAsk(Need.LOCATION) { api.permissionsChanged() }
    val density = LocalDensity.current
    var layers by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    val person = members.firstOrNull { it.node == selected }

    val sheet = rememberStandardBottomSheetState(initialValue = SheetValue.PartiallyExpanded)
    val scaffold = rememberBottomSheetScaffoldState(bottomSheetState = sheet)
    BackHandler(enabled = !covered && sheet.currentValue == SheetValue.Expanded) { scope.launch { sheet.partialExpand() } }
    BackHandler(enabled = !covered && person != null) { selected = null }
    LaunchedEffect(showMap) { if (showMap > 0) { selected = null; sheet.partialExpand() } }

    // Open on something useful once: me, or the group if my position isn't known.
    var placed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(me.fix != null, members.any { it.fix != null }) {
        val mine = me.fix
        val theirs = members.mapNotNull { it.fix?.point }
        if (!placed && mine != null) { control.goTo(mine.point); placed = true }
        else if (!placed && theirs.isNotEmpty()) control.fit(theirs)
    }

    val pick: (Member) -> Unit = { m ->
        selected = m.node
        m.fix?.let { control.following = false; control.goTo(it.point, 16.0) }
        scope.launch { sheet.partialExpand() }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val rowHeight = personRowHeight()
        val rows = if (maxHeight > 620.dp && !largeText()) 2 else 1
        val peek = 20.dp + 64.dp + rowHeight * rows.coerceAtMost(members.size.coerceAtLeast(1))
        var topPx by remember { mutableIntStateOf(0) }
        var cardPx by remember { mutableIntStateOf(0) }
        val top = with(density) { topPx.toDp() }
        val low = if (person != null && cardPx > 0) with(density) { cardPx.toDp() } else peek
        val sheetMax = (maxHeight - top - 24.dp).coerceAtLeast(peek)

        BottomSheetScaffold(
            scaffoldState = scaffold,
            sheetPeekHeight = peek,
            sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            sheetContainerColor = MaterialTheme.colorScheme.surface,
            sheetTonalElevation = 0.dp,
            sheetShadowElevation = 8.dp,
            sheetDragHandle = {
                Box(Modifier.padding(vertical = 8.dp).size(36.dp, 4.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), CircleShape))
            },
            sheetContent = {
                PeopleSheet(
                    api = api, me = me, members = members, units = settings.units,
                    modifier = Modifier.heightIn(max = sheetMax - 20.dp),
                    open = open, onPick = pick, say = say,
                )
            },
        ) {
            Box(Modifier.fillMaxSize()) {
                slots.map(
                    MapScene(
                        control = control, me = me, members = members, places = places, sos = sos,
                        unread = threads.filter { it.id != GROUP && it.unread > 0 }.map { it.id }.toSet(),
                        selected = person?.node, sent = api.sent,
                        baseMap = settings.baseMap, dark = dark,
                        onTapMember = { n -> members.firstOrNull { it.node == n }?.let(pick) },
                        onTapPlace = { open(Route.PlaceInfo(it)) },
                        onTapEmpty = { selected = null },
                        onTapMe = { open(Route.You) },
                        onLongPress = { open(Route.Mark(it)) },
                        contentPadding = PaddingValues(top = top, bottom = low),
                        reach = if (settings.rangeLog && settings.rangeOnMap) reach else emptyList(),
                    ),
                    Modifier.fillMaxSize(),
                )
                SosFab(hold, onTap = { open(Route.SosSend) }, onSend = onSos, live = !LocalPractice.current.on, modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = low + 44.dp))
                Column(Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = low + 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MapButton(Icons.Outlined.Layers, "Map type") { layers = true }
                    MapButton(Icons.Outlined.MyLocation, "Center on me", active = control.following) {
                        val fix = me.fix
                        when {
                            fix != null -> { selected = null; control.goTo(fix.point); control.following = true }
                            me.locationProblem == LocationProblem.NO_PERMISSION -> location.request()
                            me.locationProblem == LocationProblem.TURNED_OFF -> say("Location is turned off on this phone")
                            else -> say("Your phone hasn't found your position yet")
                        }
                    }
                }
            }
        }

        Column(Modifier.onSizeChanged { topPx = it.height }.statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                GroupPill(crew?.name.orEmpty(), Modifier.weight(1f, fill = false)) { open(Route.Group) }
                Spacer(Modifier.width(8.dp))
                // The card below already says it when something is wrong with the radio.
                if (radio.state == LinkState.READY || radio.state == LinkState.CONNECTING || radio.state == LinkState.SYNCING || !location.granted) RadioPill(radio) { open(Route.Radio) }
            }
            HomeNotice(api, me, members, threads, location, store, open)
            Surface(shape = MaterialTheme.shapes.large, shadowElevation = 3.dp, color = MaterialTheme.colorScheme.surface) { slots.updateBanner(Modifier.fillMaxWidth()) }
        }

        // The last person stays drawn while the card slides away.
        var last by remember { mutableStateOf<Member?>(null) }
        LaunchedEffect(person) { if (person != null) last = person }
        AnimatedVisibility(
            visible = person != null, modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
        ) {
            (person ?: last)?.let { m ->
                PersonCard(m, me, settings.units, radio.state == LinkState.READY, Modifier.onSizeChanged { cardPx = it.height }, onClose = { selected = null }, onAsk = { api.askLocation(m.node) }, open = open)
            }
        }
    }

    if (layers) MapTypeDialog(settings.baseMap, onDismiss = { layers = false }, onPick = { b -> api.changeSettings { it.copy(baseMap = b) }; layers = false }) {
        layers = false
        open(Route.OfflineMaps)
    }
}

@Composable
private fun MapButton(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, shape = CircleShape, color = LocalRoamColors.current.floating, contentColor = if (active) c.primary else c.onSurface, shadowElevation = 4.dp,
        modifier = Modifier.size(48.dp).semantics { contentDescription = label },
    ) { Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp)) } }
}

@Composable
private fun GroupPill(name: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = LocalRoamColors.current.floating, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 4.dp, modifier = modifier.heightIn(min = 48.dp)) {
        Row(Modifier.padding(start = 18.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            OneLine(name.ifBlank { "Your group" }, MaterialTheme.typography.titleMedium, Modifier.weight(1f, fill = false))
            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp).size(20.dp))
        }
    }
}

/** The radio at a glance: a dot for the connection and the battery. Words only when something's wrong. */
@Composable
private fun RadioPill(radio: RadioStatus, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val roam = LocalRoamColors.current
    val battery = radio.battery
    val ready = radio.state == LinkState.READY && radio.crewChannelActive && !radio.regionNeeded
    val words = when {
        ready -> battery?.let { "$it%" } ?: "On"
        radio.state == LinkState.CONNECTING || radio.state == LinkState.SYNCING -> "Connecting"
        else -> "Offline"
    }
    Surface(
        onClick = onClick, shape = CircleShape, color = roam.floating, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 4.dp,
        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = if (ready) "Radio connected, battery $words" else "Radio: $words" },
    ) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(if (ready) roam.good else c.outline, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(words, style = MaterialTheme.typography.titleSmall)
            if (ready && battery != null) Icon(
                if (battery <= LOW_BATTERY) Icons.Outlined.BatteryAlert else Icons.Outlined.BatteryFull, contentDescription = null,
                tint = if (battery <= LOW_BATTERY) roam.caution else c.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp).size(18.dp),
            )
        }
    }
}

/** Slides up when a bubble or a row is tapped: who, where, and the two things people do next. */
@Composable
fun PersonCard(m: Member, me: Me, units: Units, radioReady: Boolean, modifier: Modifier = Modifier, onClose: () -> Unit, onAsk: () -> Unit, open: (Route) -> Unit) {
    val now = LocalNow.current
    val c = MaterialTheme.colorScheme
    val fix = m.fix
    val where = whereIs(me.fix, fix, units)
    Surface(
        modifier.fillMaxWidth(), color = c.surface, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), shadowElevation = 12.dp,
    ) {
        Column(Modifier.padding(start = Gutter, end = Gutter, top = 20.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(m.name, m.color, 56.dp)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    OneLine(m.name, MaterialTheme.typography.titleLarge)
                    OneLine(m.status.ifBlank { seenWords(m, now) }, MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
                IconAction(Icons.Outlined.Close, "Close", tint = c.onSurfaceVariant, onClick = onClose)
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        when { where == null -> if (fix == null) "No location yet" else "On the map"; where.close -> "Close by"; else -> where.short },
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(if (fix != null) "Updated ${fixWords(fix, m.moving, now)}" else seenWords(m, now), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
                m.phoneBattery?.let { Stat(Icons.Outlined.PhoneAndroid, "$it%", "Phone battery $it percent", it <= LOW_BATTERY) }
                m.radioBattery?.let { Stat(Icons.Outlined.SignalCellularAlt, "$it%", "Radio battery $it percent", it <= LOW_BATTERY) }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Message", Icons.Outlined.ChatBubbleOutline, Modifier.weight(1f), main = true) { open(Route.Chat(m.node)) }
                PillButton("Find", Icons.Outlined.Explore, Modifier.weight(1f)) { open(Route.Person(m.node)) }
                Surface(
                    onClick = onAsk, enabled = radioReady, shape = CircleShape, color = c.secondaryContainer, contentColor = c.onSecondaryContainer.copy(alpha = if (radioReady) 1f else 0.4f),
                    modifier = Modifier.size(52.dp).semantics { contentDescription = "Ask for location" },
                ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Refresh, contentDescription = null) } }
            }
        }
    }
}

fun seenWords(m: Member, now: Long) = if (m.lastHeardMs > 0) "Last seen ${ageInSentence(m.lastHeardMs, now)}" else "Not seen yet"

@Composable
private fun Stat(icon: ImageVector, text: String, words: String, warn: Boolean) {
    val tint = if (warn) LocalRoamColors.current.caution else MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = words }, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = tint)
    }
}

@Composable
private fun PillButton(text: String, icon: ImageVector, modifier: Modifier, main: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = CircleShape, color = if (main) LocalRoamColors.current.action else c.secondaryContainer, contentColor = if (main) LocalRoamColors.current.onAction else c.onSecondaryContainer, modifier = modifier.heightIn(min = 52.dp)) {
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (!largeText()) { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
            OneLine(text, MaterialTheme.typography.titleMedium)
        }
    }
}

/** How many of my messages wait for the radio, over all threads. */
@Composable
fun waitingCount(api: RoamApi, threads: List<Thread>): Int {
    val ids = threads.map { it.id }
    val flow = remember(api, ids) {
        combine(ids.map { api.messages(it) }) { all -> all.sumOf { list -> list.count { it.mine && it.delivery == Delivery.WAITING } } }
    }
    val n by flow.collectAsStateWithLifecycle(initialValue = 0)
    return n
}

/** One thing at a time, most important first, on a card that floats over the map. */
@Composable
private fun HomeNotice(api: RoamApi, me: Me, members: List<Member>, threads: List<Thread>, location: Ask, store: UiStore, open: (Route) -> Unit) {
    val same by api.samePerson.collectAsStateWithLifecycle()
    val asked by api.checkIn.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val strip = stripFor(radio, members, waitingCount(api, threads), LocalNow.current)
    var askedNotifications by remember { mutableStateOf(store.askedNotifications) }
    val notify = rememberAsk(Need.NOTIFICATIONS) {
        store.askedNotifications = true
        askedNotifications = true
        api.permissionsChanged()
    }
    val pair = same
    val action = strip.action
    val ask = asked
    when {
        ask != null && !ask.mine && ask.myAnswer == null -> NoticeCard("${ask.byName} asks if you're OK", null, "I'm OK", { api.answerCheckIn(true) }, "Need a hand", { api.answerCheckIn(false) })
        !location.granted && context.hasOnlyRoughLocation() -> NoticeCard("Precise location is off", "ROAM can't show who's where without it.", if (location.blocked) "Open settings" else "Turn on", location.request)
        !location.granted -> NoticeCard(
            "Turn on location", if (location.blocked) "It's blocked for ROAM. Allow it in your phone's settings." else "To see your group, share where you are and send it with an SOS.",
            if (location.blocked) "Open settings" else "Allow location", location.request,
        )
        me.locationProblem == LocationProblem.TURNED_OFF -> NoticeCard("Location is off", "It's turned off on this phone.", "Turn on", { context.open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) })
        strip.attention && action != null -> NoticeCard(strip.text, strip.detail, action.label, {
            when (action) {
                StripAction.RECONNECT -> api.reconnect()
                StripAction.TURN_ON -> context.open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                StripAction.CONNECT, StripAction.ALLOW, StripAction.SET_REGION, StripAction.SET_UP -> open(Route.Radio)
            }
        })
        pair != null -> NoticeCard("Same person?", "${pair.second.name} looks like ${pair.first.name} on a different radio.", "Yes, combine", { api.mergeMembers(pair.first.node, pair.second.node) }, "No", { api.dismissSamePerson() })
        !notify.granted && !askedNotifications && radio.state == LinkState.READY -> NoticeCard(
            "Turn on notifications", "So you don't miss messages or an SOS.", "Allow", notify.request, "Not now", { store.askedNotifications = true; askedNotifications = true },
        )
        !me.sharing -> NoticeCard("Your location is hidden", "Your group can't see you.", "Change", { open(Route.You) })
    }
}

@Composable
private fun NoticeCard(title: String, detail: String?, action: String, onAction: () -> Unit, other: String? = null, onOther: () -> Unit = {}) {
    val stacked = largeText() || other != null
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = MaterialTheme.shapes.large, color = LocalRoamColors.current.floating, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.padding(start = 18.dp, end = 6.dp, top = 10.dp, bottom = if (stacked) 0.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = quiet)
                }
                if (!stacked) TextAction(action, onClick = onAction)
            }
            if (stacked) Row(Modifier.padding(start = 6.dp, bottom = 4.dp)) {
                TextAction(action, onClick = onAction)
                if (other != null) TextAction(other, color = quiet, onClick = onOther)
            }
        }
    }
}

@Composable
private fun MapTypeDialog(current: BaseMap, onDismiss: () -> Unit, onPick: (BaseMap) -> Unit, onOffline: () -> Unit) {
    RoamDialog(onDismiss) {
        DialogTitle("Map type")
        Options(BaseMap.entries, current, title = { baseMapName(it) }, detail = { it.about() }, onPick = onPick)
        Hairline(0.dp)
        Line("Save maps for offline use", onClick = onOffline)
    }
}

fun baseMapName(b: BaseMap) = when (b) {
    BaseMap.STREETS -> "Streets"
    BaseMap.TOPO -> "Topographic"
    BaseMap.SATELLITE -> "Satellite"
}

@Composable
private fun personRowHeight() = with(LocalDensity.current) { (if (largeText()) 62.sp else 42.sp).toDp() }.plus(24.dp).coerceAtLeast(68.dp)

@Composable
private fun PeopleSheet(
    api: RoamApi, me: Me, members: List<Member>, units: Units, modifier: Modifier,
    open: (Route) -> Unit, onPick: (Member) -> Unit, say: (String) -> Unit,
) {
    val request by api.request.collectAsStateWithLifecycle()
    val checkIn by api.checkIn.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    val now = LocalNow.current
    val sorted = remember(members, me.fix) { byDistance(members, me.fix) }
    LazyColumn(modifier.fillMaxWidth()) {
        item(key = "actions") {
            val r = request
            Row(Modifier.fillMaxWidth().height(64.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                if (members.isNotEmpty()) ActionChip(if (r != null) "${r.answered.size} of ${r.asked} replied" else "Ping group", Icons.Outlined.Radar, "Ask everyone for their location") {
                    if (r != null) Unit else if (radio.state == LinkState.READY) api.askEveryone() else say("Connect your radio first")
                }
                ActionChip(me.status.ifBlank { "Status" }, Icons.Outlined.Mood, "My status") { open(Route.You) }
                ActionChip("Add place", Icons.Outlined.AddLocationAlt, "Add a place") { open(Route.Mark(null)) }
            }
        }
        items(sorted, key = { it.node }) { m -> PersonRow(m, whereIs(me.fix, m.fix, units), now) { onPick(m) } }
        item(key = "you") {
            Line("${me.name.ifBlank { "You" }} (you)", detail = me.status.ifBlank { null }, leading = { Avatar(me.name, me.color, 44.dp) }, onClick = { open(Route.You) })
        }
        if (members.isNotEmpty()) item(key = "checkIn") {
            Line("Everyone OK?", detail = checkInWords(checkIn, members), leading = { RoundIcon(Icons.Outlined.HowToReg) }, onClick = { open(Route.CheckIn) })
        }
        item(key = "invite") {
            Line("Invite people", titleColor = MaterialTheme.colorScheme.primary, leading = { RoundIcon(Icons.Outlined.PersonAddAlt) }, onClick = { open(Route.Group) })
        }
    }
}

@Composable
private fun RoundIcon(icon: ImageVector) {
    Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun ActionChip(text: String, icon: ImageVector, words: String, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = CircleShape, color = c.secondaryContainer, contentColor = c.onSecondaryContainer, modifier = Modifier.heightIn(min = 48.dp).widthIn(max = 220.dp).semantics { contentDescription = "$words. $text" }) {
        Row(Modifier.padding(start = 12.dp, end = 15.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = c.primary)
            Spacer(Modifier.width(8.dp))
            OneLine(text, MaterialTheme.typography.labelLarge)
        }
    }
}

/** Who on the left, how far on the right. */
@Composable
fun PersonRow(m: Member, where: Where?, now: Long, onClick: () -> Unit) {
    val fix = m.fix
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val far = when {
        where != null && where.close -> "Close by"
        where != null -> where.distance.toString()
        else -> null
    }
    val seen = if (fix != null) age(fix.timeMs, now).replaceFirstChar { it.uppercase() } else if (m.lastHeardMs > 0) "No location yet" else "Not seen yet"
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = personRowHeight()).padding(horizontal = Gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(m.name, m.color, 44.dp)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            OneLine(m.name, MaterialTheme.typography.titleMedium)
            OneLine(listOfNotNull(m.status.ifBlank { null }, seen).joinToString(" \u00b7 "), MaterialTheme.typography.bodyMedium, color = quiet)
            if (largeText() && far != null) Text(far, style = MaterialTheme.typography.titleSmall)
        }
        if (!largeText() && far != null) Text(far, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp))
    }
}
