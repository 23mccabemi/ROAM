package com.michael.roam.ui.screens

import android.content.Intent
import android.provider.Settings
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddLocationAlt
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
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
    val members by api.members.collectAsStateWithLifecycle()
    val places by api.places.collectAsStateWithLifecycle()
    val sos by api.crewSos.collectAsStateWithLifecycle()
    val settings by api.settings.collectAsStateWithLifecycle()
    val threads by api.threads.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val location = rememberAsk(Need.LOCATION) { api.permissionsChanged() }
    var layers by rememberSaveable { mutableStateOf(false) }

    val sheet = rememberStandardBottomSheetState(initialValue = SheetValue.PartiallyExpanded)
    val scaffold = rememberBottomSheetScaffoldState(bottomSheetState = sheet)
    BackHandler(enabled = !covered && sheet.currentValue == SheetValue.Expanded) { scope.launch { sheet.partialExpand() } }
    LaunchedEffect(showMap) { if (showMap > 0) sheet.partialExpand() }

    // Open on something useful once: me, or the group if my position isn't known.
    var placed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(me.fix != null, members.any { it.fix != null }) {
        val mine = me.fix
        val theirs = members.mapNotNull { it.fix?.point }
        if (!placed && mine != null) { control.goTo(mine.point); placed = true }
        else if (!placed && theirs.isNotEmpty()) control.fit(theirs)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val rowHeight = personRowHeight()
            val shown = if (maxHeight > 620.dp && !largeText()) 2 else 1
            val peek = 76.dp + rowHeight * shown.coerceAtMost(members.size.coerceAtLeast(1))
            val density = LocalDensity.current
            var topPx by remember { mutableIntStateOf(0) }
            val top = with(density) { topPx.toDp() }
            val sheetMax = (maxHeight - top - 24.dp).coerceAtLeast(peek)

            BottomSheetScaffold(
                scaffoldState = scaffold,
                sheetPeekHeight = peek,
                sheetShape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                sheetContainerColor = MaterialTheme.colorScheme.surface,
                sheetTonalElevation = 0.dp,
                sheetShadowElevation = 6.dp,
                sheetDragHandle = {
                    Box(Modifier.padding(top = 8.dp, bottom = 8.dp).size(32.dp, 4.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)))
                },
                sheetContent = {
                    PeopleSheet(
                        api = api, me = me, members = members, units = settings.units,
                        modifier = Modifier.heightIn(max = sheetMax - 20.dp),
                        open = open,
                        onHeader = { scope.launch { if (sheet.currentValue == SheetValue.Expanded) sheet.partialExpand() else sheet.expand() } },
                        say = say,
                    )
                },
            ) {
                Box(Modifier.fillMaxSize()) {
                    slots.map(
                        MapScene(
                            control = control, me = me, members = members, places = places, sos = sos,
                            baseMap = settings.baseMap, dark = dark,
                            onTapMember = { open(Route.Person(it)) },
                            onTapPlace = { open(Route.PlaceInfo(it)) },
                            onLongPress = { open(Route.Mark(it)) },
                            contentPadding = PaddingValues(top = top, bottom = peek),
                        ),
                        Modifier.fillMaxSize(),
                    )
                    Column(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = peek + 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MapButton(Icons.Outlined.AddLocationAlt, "Mark a place") { open(Route.Mark(null)) }
                        MapButton(Icons.Outlined.Layers, "Map type") { layers = true }
                        MapButton(Icons.Outlined.MyLocation, "Center on me", active = control.following) {
                            val fix = me.fix
                            when {
                                fix != null -> { control.goTo(fix.point); control.following = true }
                                me.locationProblem == LocationProblem.NO_PERMISSION -> location.request()
                                me.locationProblem == LocationProblem.TURNED_OFF -> say("Location is turned off on this phone")
                                else -> say("Your phone hasn't found your position yet")
                            }
                        }
                    }
                }
            }

            Column(Modifier.onSizeChanged { topPx = it.height }) {
                StatusStrip(api, members, threads, open)
                HomeNotice(api, me, location, store, open)
                slots.updateBanner(Modifier.fillMaxWidth())
            }
        }
        BottomBar(hold, onSosTap = { open(Route.SosSend) }, onSos = onSos) {
            MessagesButton(threads, Modifier.weight(1f)) {
                open(if (threads.none { it.id != GROUP }) Route.Chat(GROUP) else Route.Messages)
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
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = c.surface,
        contentColor = if (active) c.primary else c.onSurface,
        shadowElevation = 2.dp,
        modifier = Modifier.size(52.dp).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null) }
    }
}

@Composable
private fun MessagesButton(threads: List<Thread>, modifier: Modifier, onClick: () -> Unit) {
    val unread = threads.filter { !it.muted }.sumOf { it.unread }
    val c = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (unread > 0) c.primary else c.secondaryContainer,
            contentColor = if (unread > 0) c.onPrimary else c.onSecondaryContainer,
        ),
        modifier = modifier.heightIn(min = 56.dp),
    ) {
        Text(
            when (unread) {
                0 -> "Messages"
                1 -> "1 new message"
                else -> "$unread new messages"
            },
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
        )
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

@Composable
private fun StatusStrip(api: RoamApi, members: List<Member>, threads: List<Thread>, open: (Route) -> Unit) {
    val radio by api.radio.collectAsStateWithLifecycle()
    val strip = stripFor(radio, members, waitingCount(api, threads), LocalNow.current)
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    val roam = LocalRoamColors.current
    val back = if (strip.attention) roam.cautionContainer else c.surface
    val ink = if (strip.attention) roam.onCautionContainer else c.onSurface
    Column(Modifier.background(back).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).clickable(onClickLabel = "open radio", role = Role.Button) { open(Route.Radio) }
                    .heightIn(min = 56.dp).padding(start = Gutter, top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    strip.text, style = MaterialTheme.typography.titleSmall, color = ink,
                    // Read out when something goes wrong, but not every time an age ticks over.
                    modifier = if (strip.attention) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                )
                strip.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (strip.attention) ink else c.onSurfaceVariant) }
            }
            strip.action?.let { a ->
                TextAction(a.label, color = ink) {
                    when (a) {
                        StripAction.RECONNECT -> api.reconnect()
                        StripAction.TURN_ON -> context.open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        StripAction.CONNECT, StripAction.ALLOW, StripAction.SET_REGION, StripAction.SET_UP -> open(Route.Radio)
                    }
                }
            }
            IconAction(Icons.Outlined.Settings, "Settings", tint = ink) { open(Route.Settings) }
        }
        Hairline(0.dp)
    }
}

/** One question at a time, most important first. */
@Composable
private fun HomeNotice(api: RoamApi, me: Me, location: Ask, store: UiStore, open: (Route) -> Unit) {
    val same by api.samePerson.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var askedNotifications by remember { mutableStateOf(store.askedNotifications) }
    val notify = rememberAsk(Need.NOTIFICATIONS) {
        store.askedNotifications = true
        askedNotifications = true
        api.permissionsChanged()
    }
    val pair = same
    when {
        !location.granted && context.hasOnlyRoughLocation() -> NoticeBar(
            "ROAM only has your approximate location, which is too rough to find anyone. Choose Precise.",
            if (location.blocked) "Open settings" else "Change", location.request,
        )
        !location.granted -> NoticeBar(
            if (location.blocked) "Location is blocked for ROAM. Turn it on in system settings to see distances and send your position with an SOS."
            else "ROAM uses your location to show distances, share it with your group and send it with an SOS.",
            if (location.blocked) "Open settings" else "Allow location", location.request,
        )
        me.locationProblem == LocationProblem.TURNED_OFF -> NoticeBar("Location is turned off on this phone.", "Turn on", {
            context.open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        })
        pair != null -> NoticeBar(
            "Is ${pair.second.name} the same person as ${pair.first.name}, on a different radio?",
            "Same person", { api.mergeMembers(pair.first.node, pair.second.node) },
            "No", { api.dismissSamePerson() },
        )
        !notify.granted && !askedNotifications && radio.state == LinkState.READY -> NoticeBar(
            "Notifications tell you about messages and SOS calls when ROAM isn't open.",
            "Allow", notify.request,
            "Not now", { store.askedNotifications = true; askedNotifications = true },
        )
        !me.sharing -> NoticeBar("Your location is hidden from your group.", "Change", { open(Route.You) })
    }
}

@Composable
private fun NoticeBar(text: String, action: String, onAction: () -> Unit, other: String? = null, onOther: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = Gutter, end = Gutter, top = 12.dp))
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextAction(action, onClick = onAction)
            if (other != null) TextAction(other, color = MaterialTheme.colorScheme.onSurfaceVariant, onClick = onOther)
        }
        Hairline(0.dp)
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

/** Two lines of text plus padding, or three when the text is large and the distance moves under the name. */
@Composable
private fun personRowHeight() = with(LocalDensity.current) { (if (largeText()) 72.sp else 45.sp).toDp() }.plus(20.dp).coerceAtLeast(68.dp)

@Composable
private fun PeopleSheet(
    api: RoamApi, me: Me, members: List<Member>, units: Units, modifier: Modifier,
    open: (Route) -> Unit, onHeader: () -> Unit, say: (String) -> Unit,
) {
    val request by api.request.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    val now = LocalNow.current
    val sorted = remember(members, me.fix) { byDistance(members, me.fix) }
    LazyColumn(modifier.fillMaxWidth()) {
        item(key = "header") {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.weight(1f).height(56.dp).clickable(onClickLabel = "show everyone", role = Role.Button, onClick = onHeader).padding(start = Gutter),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val r = request
                    OneLine(
                        when {
                            r != null -> "${r.answered.size} of ${r.asked} answered"
                            members.isEmpty() -> "Just you so far"
                            members.size == 1 -> "1 other person"
                            else -> "${members.size} people"
                        },
                        MaterialTheme.typography.titleMedium,
                    )
                }
                if (members.isNotEmpty() && request == null) TextAction(
                    if (largeText()) "Ask all" else "Ask everyone for location",
                    Modifier.padding(end = 8.dp).semantics { contentDescription = "Ask everyone for location" },
                ) {
                    if (radio.state == LinkState.READY) api.askEveryone() else say("Connect the radio first")
                }
            }
        }
        items(sorted, key = { it.node }) { m ->
            PersonRow(m, whereIs(me.fix, m.fix, units), now) { open(Route.Person(m.node)) }
            Hairline(76.dp)
        }
        item(key = "you") {
            Line(
                "${me.name.ifBlank { "You" }} (you)",
                detail = me.status.ifBlank { "Set a status, such as camp or heading back" },
                leading = { Avatar(me.name, me.color) },
                onClick = { open(Route.You) },
            )
            Hairline(76.dp)
        }
        item(key = "invite") {
            Line("Invite someone", titleColor = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 56.dp), onClick = { open(Route.Group) })
        }
    }
}

/** Laid out like a trail sign: who on the left, how far and which way on the right. */
@Composable
fun PersonRow(m: Member, where: Where?, now: Long, onClick: () -> Unit) {
    val fix = m.fix
    val old = fix != null && now - fix.timeMs > 60 * 60_000L
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val far = when {
        where != null && where.close -> "Close by"
        where != null -> where.distance.toString()
        fix != null -> "Located"
        else -> "No position"
    }
    val when_ = when {
        fix != null -> listOfNotNull(where?.takeIf { !it.close }?.let { compassShort(it.bearing) }, age(fix.timeMs, now)).joinToString(", ")
        m.lastHeardMs > 0 -> "Heard ${ageInSentence(m.lastHeardMs, now)}"
        else -> "Not heard yet"
    }
    val low = m.phoneBattery?.takeIf { it <= LOW_BATTERY }?.let { "Phone at $it%" }
    val status = listOfNotNull(m.status.ifBlank { null }, low).joinToString(". ")
    val farStyle = if (fix != null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium
    val farColor = if (old || fix == null) quiet else Color.Unspecified

    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = personRowHeight()).padding(horizontal = Gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(m.name, m.color)
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            OneLine(m.name, MaterialTheme.typography.titleMedium)
            if (largeText()) {
                Text(far, style = farStyle, color = farColor)
                Text(when_, style = MaterialTheme.typography.bodySmall, color = quiet)
            }
            if (status.isNotEmpty()) OneLine(status, MaterialTheme.typography.bodyMedium, color = quiet)
        }
        if (!largeText()) Column(Modifier.padding(start = 12.dp), horizontalAlignment = Alignment.End) {
            Text(far, style = farStyle, color = farColor)
            Text(when_, style = MaterialTheme.typography.bodySmall, color = quiet)
        }
    }
}
