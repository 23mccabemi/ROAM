package com.michael.roam.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.CrewSos
import com.michael.roam.model.GeoPoint
import com.michael.roam.model.LinkState
import com.michael.roam.model.ThemeChoice
import com.michael.roam.ui.parts.HoldOverlay
import com.michael.roam.ui.parts.LocalNow
import com.michael.roam.ui.parts.LocalPractice
import com.michael.roam.ui.parts.Practice
import com.michael.roam.ui.parts.LocalRedNight
import com.michael.roam.ui.parts.SosHold
import com.michael.roam.ui.parts.nightRed
import com.michael.roam.ui.parts.tickingNow
import com.michael.roam.ui.screens.AboutScreen
import com.michael.roam.ui.screens.ApartScreen
import com.michael.roam.ui.screens.CheckInScreen
import com.michael.roam.ui.screens.PracticeSosScreen
import com.michael.roam.ui.screens.PracticeStrip
import com.michael.roam.ui.screens.RangeScreen
import com.michael.roam.ui.screens.ChatScreen
import com.michael.roam.ui.screens.GroupScreen
import com.michael.roam.ui.screens.GroupStep
import com.michael.roam.ui.screens.HomeScreen
import com.michael.roam.ui.screens.IncomingSosScreen
import com.michael.roam.ui.screens.LightRequestScreen
import com.michael.roam.ui.screens.LitScreen
import com.michael.roam.ui.screens.MarkScreen
import com.michael.roam.ui.screens.MessagesScreen
import com.michael.roam.ui.screens.MySosScreen
import com.michael.roam.ui.screens.NameStep
import com.michael.roam.ui.screens.PersonScreen
import com.michael.roam.ui.screens.PlaceScreen
import com.michael.roam.ui.screens.RadioScreen
import com.michael.roam.ui.screens.RadioStep
import com.michael.roam.ui.screens.SettingsScreen
import com.michael.roam.ui.screens.SosBanner
import com.michael.roam.ui.screens.SosFromScreen
import com.michael.roam.ui.screens.SosSendScreen
import com.michael.roam.ui.screens.YouScreen
import com.michael.roam.ui.theme.LocalRoamColors
import com.michael.roam.ui.theme.RoamTheme
import com.michael.roam.ui.theme.isDark
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** An SOS nobody on this phone has reacted to yet. */
fun List<CrewSos>.unanswered(): CrewSos? = firstOrNull { !it.silenced && !it.iAmComing }

private const val KEEP_LIT_MS = 10 * 60_000L

/**
 * The whole app below the activity. [link] is a notification's "open" value, handled once.
 * [onDarkBars] says whether what's behind the system bars is dark.
 */
@Composable
fun RoamRoot(api: RoamApi, slots: Slots, link: String?, onLinkHandled: () -> Unit, onDarkBars: (status: Boolean, navigation: Boolean) -> Unit, practice: Practice = Practice()) {
    val settings by api.settings.collectAsStateWithLifecycle()
    val red = settings.theme == ThemeChoice.RED
    val dark = isDark(settings.theme)
    // A red filter would hide the color they were told to look for.
    val lit = api.lightRequest.collectAsStateWithLifecycle().value?.accepted == true
    RoamTheme(settings.theme) {
        CompositionLocalProvider(LocalNow provides tickingNow(), LocalRedNight provides red, LocalPractice provides practice) {
            Surface(Modifier.fillMaxSize().nightRed(red && !lit), color = MaterialTheme.colorScheme.background) {
                // Entering or leaving practice starts from a clean slate: nothing open, nothing half typed.
                key(practice.on) { App(api, slots, dark, link, onLinkHandled, onDarkBars) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun App(api: RoamApi, slots: Slots, dark: Boolean, link: String?, onLinkHandled: () -> Unit, onDarkBars: (Boolean, Boolean) -> Unit) {
    val me by api.me.collectAsStateWithLifecycle()
    val crew by api.crew.collectAsStateWithLifecycle()
    val radio by api.radio.collectAsStateWithLifecycle()
    val mySos by api.mySos.collectAsStateWithLifecycle()
    val crewSos by api.crewSos.collectAsStateWithLifecycle()
    val units = api.settings.collectAsStateWithLifecycle().value.units
    val context = LocalContext.current
    val practice = LocalPractice.current
    val store = remember { UiStore(context, practice.on) }
    val stack = rememberSaveable(saver = BackStack.Saver) { BackStack() }
    val states = rememberSaveableStateHolder()
    val control = slots.control()
    val hold = remember { SosHold() }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val now = LocalNow.current
    var tab by rememberSaveable { mutableStateOf(Tab.MAP) }
    var showMap by remember { mutableIntStateOf(0) }
    /** Set by joining or starting a group here, so an existing user never sees the radio step. */
    var radioStep by rememberSaveable { mutableStateOf(false) }

    val setup = me.name.isBlank() || crew == null || radioStep
    val route = stack.top?.route
    val incoming = crewSos.unanswered()
    val light = api.lightRequest.collectAsStateWithLifecycle().value?.takeIf { incoming == null && !setup }

    val say: (String) -> Unit = { text ->
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            snack.showSnackbar(text)
        }
    }
    LaunchedEffect(api) { api.notices.collectLatest { snack.showSnackbar(it) } }

    val showOnMap: (GeoPoint) -> Unit = { p ->
        stack.home()
        tab = Tab.MAP
        control.following = false
        control.goTo(p, 16.0)
        showMap++
    }
    /** Chat and Settings are tabs, so opening one switches to it. */
    val toTab: (Route) -> Boolean = { r ->
        val t = when (r) { Route.Messages -> Tab.CHAT; Route.Settings -> Tab.SETTINGS; else -> null }
        if (t != null) { stack.home(); tab = t }
        t != null
    }
    val open: (Route) -> Unit = { r -> if (!toTab(r)) stack.open(if (r == Route.SosSend && api.mySos.value != null) Route.MySos else r) }
    val sendSos = {
        api.startSos()
        stack.drop(Route.SosSend)
        stack.open(Route.MySos)
    }

    LaunchedEffect(crew == null) {
        if (crew == null) {
            stack.home()
            tab = Tab.MAP
            store.clearDrafts()
        }
    }
    LaunchedEffect(link, setup) {
        if (link != null && !setup) {
            if (link == "home") { stack.home(); tab = Tab.MAP } else Route.decode(link)?.let { if (!toTab(it)) stack.jump(it) }
            onLinkHandled()
        }
    }

    // The compass costs power, so it runs only while an arrow or my beam is on screen.
    val aiming = (route == null && tab == Tab.MAP && !setup) || incoming != null || route is Route.Person || route is Route.SosFrom
    LifecycleResumeEffect(aiming) {
        if (aiming) api.setCompass(true)
        onPauseOrDispose { if (aiming) api.setCompass(false) }
    }

    // During my own SOS the battery matters more than a lit screen, so it's only kept on at the start.
    val sos = mySos
    val view = LocalView.current
    val lit = incoming != null || light != null || route is Route.Person || (sos != null && route == Route.MySos && sos.seenBy.isEmpty() && now - sos.startedMs < KEEP_LIT_MS)
    DisposableEffect(view, lit) {
        view.keepScreenOn = lit
        onDispose { view.keepScreenOn = false }
    }

    val banners = buildList<Pair<String, Route>> {
        if (sos != null && route != Route.MySos) add("Your SOS is on. ${sosReport(sos, radio.state == LinkState.READY, now).headline}" to Route.MySos)
        crewSos.filter { it.silenced || it.iAmComing }.forEach { s ->
            val to = Route.SosFrom(s.node)
            if (route != to) add("SOS from ${s.name}${whereIs(me.fix, s.fix, units)?.let { ", ${it.short.replaceFirstChar { c -> c.lowercase() }}" } ?: ""}" to to)
        }
    }
    val redTop = banners.isNotEmpty() || incoming != null
    LaunchedEffect(dark, redTop, practice.on, incoming != null, light != null) { onDarkBars(dark || redTop || practice.on || light != null, dark || incoming != null || light != null) }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().then(if (incoming != null || light != null) Modifier.clearAndSetSemantics {} else Modifier)) {
            if (practice.on) PracticeStrip(practice.leave)
            if (banners.isNotEmpty()) Column(Modifier.background(LocalRoamColors.current.sos).statusBarsPadding()) {
                banners.forEach { (text, to) -> SosBanner(text) { stack.open(to) } }
            }
            Box(Modifier.weight(1f).fillMaxWidth().then(if (banners.isNotEmpty() || practice.on) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
                when {
                    me.name.isBlank() -> NameStep(api)
                    crew == null -> GroupStep(api) { radioStep = true }
                    radioStep -> RadioStep(api) { radioStep = false }
                    else -> {
                        Column(Modifier.fillMaxSize().then(if (route != null) Modifier.clearAndSetSemantics {} else Modifier)) {
                            Box(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.navigationBars)) {
                                // The map stays alive under everything else, so coming back is instant.
                                Box(Modifier.fillMaxSize().then(if (tab != Tab.MAP) Modifier.clearAndSetSemantics {} else Modifier)) {
                                    HomeScreen(api, slots, control, store, hold, dark, covered = route != null || incoming != null || tab != Tab.MAP, showMap = showMap, open = open, onSos = sendSos, say = say)
                                }
                                BackHandler(enabled = tab != Tab.MAP) { tab = Tab.MAP }
                                if (tab != Tab.MAP) states.SaveableStateProvider(tab.name) {
                                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                                        if (tab == Tab.CHAT) MessagesScreen(api, store, open) else SettingsScreen(api, slots, open)
                                    }
                                }
                            }
                            Tabs(tab, api) { tab = it }
                        }
                        BackHandler(enabled = route != null) { stack.back() }
                        AnimatedContent(
                            targetState = stack.top,
                            contentKey = { it?.key },
                            label = "screen",
                            transitionSpec = {
                                // Keys only go up, so a higher one means going deeper.
                                val deeper = (targetState?.key ?: 0) > (initialState?.key ?: 0)
                                if (deeper) ContentTransform(fadeIn(tween(160)) + slideInHorizontally(tween(200)) { it / 12 }, fadeOut(tween(160)), 1f, null)
                                else ContentTransform(fadeIn(tween(160)), fadeOut(tween(140)) + slideOutHorizontally(tween(180)) { it / 12 }, -1f, null)
                            },
                            modifier = Modifier.fillMaxSize(),
                        ) { entry ->
                            if (entry == null) Box(Modifier.fillMaxSize())
                            else states.SaveableStateProvider(entry.key) {
                                Screen(entry.route, api, slots, store, hold, open, back = stack::back, visible = entry == stack.top && incoming == null && light == null, showOnMap = showOnMap, sendSos = sendSos)
                            }
                        }
                    }
                }
            }
        }
        HoldOverlay(hold, route != Route.SosSend)
        if (light != null) {
            BackHandler { }
            if (light.accepted) LitScreen(light.name, me.name, me.color) { api.answerLight(false) }
            else LightRequestScreen(light, me.color) { api.answerLight(it) }
        }
        if (incoming != null) {
            BackHandler { }
            IncomingSosScreen(
                api, incoming,
                onComing = { api.respondToSos(incoming.node); stack.jump(Route.SosFrom(incoming.node)) },
                onShowOnMap = incoming.fix?.let { f -> { api.silenceSos(incoming.node); showOnMap(f.point) } },
                onSilence = { api.silenceSos(incoming.node) },
            )
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = 88.dp)) { data ->
            Snackbar(data, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface)
        }
    }
}

@Composable
private fun Screen(
    route: Route, api: RoamApi, slots: Slots, store: UiStore, hold: SosHold, open: (Route) -> Unit, back: () -> Unit, visible: Boolean,
    showOnMap: (GeoPoint) -> Unit, sendSos: () -> Unit,
) {
    if (LocalPractice.current.on && route == Route.SosSend) return PracticeSosScreen(back)
    when (route) {
        // These two are tabs and never reach the stack.
        Route.Messages, Route.Settings -> Unit
        is Route.Chat -> ChatScreen(api, route.id, store, visible, open, back, showOnMap)
        is Route.Person -> PersonScreen(api, route.node, open, back)
        Route.You -> YouScreen(api, back)
        is Route.Mark -> MarkScreen(api, route.point, back, onDone = showOnMap)
        is Route.PlaceInfo -> PlaceScreen(api, route.id, back, showOnMap)
        Route.SosSend -> SosSendScreen(api, hold, back, sendSos)
        Route.MySos -> MySosScreen(api, back, onEnded = back)
        is Route.SosFrom -> SosFromScreen(api, route.node, open, back, showOnMap)
        Route.Group -> GroupScreen(api, open, back, onLeave = api::leaveCrew)
        Route.Radio -> RadioScreen(api, back)
        Route.OfflineMaps -> {
            val settings by api.settings.collectAsStateWithLifecycle()
            val me by api.me.collectAsStateWithLifecycle()
            // The page behind has to be ours to stop touches reaching the map underneath.
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { slots.offlineMaps(settings.baseMap, me, back) }
        }
        Route.About -> AboutScreen(back)
        Route.CheckIn -> CheckInScreen(api, open, back)
        Route.Apart -> ApartScreen(api, back)
        Route.Range -> RangeScreen(api, back)
    }
}

private enum class Tab(val label: String, val icon: ImageVector, val on: ImageVector) {
    MAP("Map", Icons.Outlined.Map, Icons.Filled.Map),
    CHAT("Chat", Icons.Outlined.ChatBubbleOutline, Icons.Filled.ChatBubble),
    SETTINGS("Settings", Icons.Outlined.Settings, Icons.Filled.Settings),
}

@Composable
private fun Tabs(current: Tab, api: RoamApi, onPick: (Tab) -> Unit) {
    val threads by api.threads.collectAsStateWithLifecycle()
    val unread = threads.filter { !it.muted }.sumOf { it.unread }
    val c = MaterialTheme.colorScheme
    NavigationBar(containerColor = c.surface, tonalElevation = 0.dp) {
        Tab.entries.forEach { t ->
            NavigationBarItem(
                selected = t == current, onClick = { onPick(t) },
                icon = {
                    BadgedBox(badge = {
                        if (t == Tab.CHAT && unread > 0) Badge(containerColor = LocalRoamColors.current.action, contentColor = LocalRoamColors.current.onAction) { Text(if (unread > 99) "99+" else "$unread") }
                    }) { Icon(if (t == current) t.on else t.icon, contentDescription = null) }
                },
                label = { Text(t.label, style = MaterialTheme.typography.labelMedium) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = c.primary, selectedTextColor = c.primary, indicatorColor = Color.Transparent,
                    unselectedIconColor = c.onSurfaceVariant, unselectedTextColor = c.onSurfaceVariant,
                ),
            )
        }
    }
}
