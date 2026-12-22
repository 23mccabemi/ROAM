package com.michael.roam.map

import android.content.Context
import android.graphics.PointF
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.model.BaseMap
import com.michael.roam.model.Me
import com.michael.roam.ui.age
import com.michael.roam.ui.parts.BackButton
import com.michael.roam.ui.parts.Body
import com.michael.roam.ui.parts.Choice
import com.michael.roam.ui.parts.Confirm
import com.michael.roam.ui.parts.DialogButtons
import com.michael.roam.ui.parts.DialogTitle
import com.michael.roam.ui.parts.Gutter
import com.michael.roam.ui.parts.Hairline
import com.michael.roam.ui.parts.LocalNow
import com.michael.roam.ui.parts.MainButton
import com.michael.roam.ui.parts.Page
import com.michael.roam.ui.parts.RoamDialog
import com.michael.roam.ui.parts.Section
import com.michael.roam.ui.parts.Small
import com.michael.roam.ui.parts.TextAction
import com.michael.roam.ui.screens.baseMapName
import com.michael.roam.ui.theme.LocalRoamColors
import org.maplibre.android.maps.MapLibreMap

/** Saved map areas, and saving a new one. Needs neither a radio nor a position. */
@Composable
fun OfflineMapsScreen(baseMap: BaseMap, me: Me, onBack: () -> Unit) {
    val context = LocalContext.current
    val areas by OfflineMaps.areas.collectAsStateWithLifecycle()
    val problem by OfflineMaps.problem.collectAsStateWithLifecycle()
    val internet by rememberOnline()
    var adding by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { OfflineMaps.load(context) }

    if (adding) {
        BackHandler { adding = false }
        PickArea(
            baseMap, me, internet, taken = areas.orEmpty().map { it.name }, onBack = { adding = false },
            onSave = { name, map, box, detail -> OfflineMaps.save(context, name, map, box, detail); adding = false },
        )
    } else AreasPage(
        areas, problem, internet, onBack, onAdd = { adding = true },
        onStop = OfflineMaps::stop, onResume = OfflineMaps::resume, onDelete = OfflineMaps::delete,
    )
}

/** True while there's working internet. Changes by itself. */
@Composable
private fun rememberOnline(): State<Boolean> {
    val context = LocalContext.current
    return produceState(online(context)) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) { value = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) }
            override fun onLost(network: Network) { value = false }
        }
        cm.registerDefaultNetworkCallback(callback)
        awaitDispose { cm.unregisterNetworkCallback(callback) }
    }
}

@Composable
internal fun AreasPage(
    areas: List<Area>?, problem: String?, internet: Boolean, onBack: () -> Unit, onAdd: () -> Unit,
    onStop: (Long) -> Unit, onResume: (Long) -> Unit, onDelete: (Long) -> Unit,
) {
    var deleting by remember { mutableStateOf<Area?>(null) }
    Page("Offline maps", onBack, bottom = {
        if (!internet) Text(
            "No internet right now. Saved areas still work.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 10.dp),
        )
        MainButton("Save a map area", enabled = internet, onClick = onAdd)
    }) {
        Body("Save the places you're going while you have internet. The map then works there with no signal.")
        if (problem != null) Text(
            problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = Gutter, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (areas != null) {
            Section("Saved areas")
            if (areas.isEmpty()) Small("None yet.")
            areas.forEachIndexed { i, a ->
                if (i > 0) Hairline()
                AreaRow(a, internet, onStop, onResume) { deleting = a }
            }
        }
    }
    deleting?.let { a ->
        Confirm("Delete ${a.name}?", "The map won't work there without internet until you save it again.", "Delete", onDismiss = { deleting = null }) { onDelete(a.id) }
    }
}

@Composable
private fun AreaRow(a: Area, internet: Boolean, onStop: (Long) -> Unit, onResume: (Long) -> Unit, onDelete: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val size = megabytes(a.bytes)
    val detail = when (a.state) {
        AreaState.SAVED -> "${baseMapName(a.map)}, $size, saved ${savedWhen(a.createdMs, LocalNow.current)}"
        AreaState.SAVING -> if (!internet) "Waiting for internet" else a.problem ?: "${baseMapName(a.map)}, $size so far. Keep ROAM open until it's done."
        AreaState.STOPPED -> a.problem ?: "${baseMapName(a.map)}, $size. Not finished."
        AreaState.TOO_BIG -> "${baseMapName(a.map)}, $size. Partly saved: it reached the largest size allowed. Save the rest as a smaller area."
    }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
        Text(a.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = Gutter))
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, modifier = Modifier.padding(horizontal = Gutter))
        // Standing still at the known share: nothing here moves unless the download does.
        if (a.state == AreaState.SAVING || (a.state == AreaState.STOPPED && a.progress != null)) LinearProgressIndicator(
            progress = { a.progress ?: 0f }, color = if (a.state == AreaState.SAVING) c.primary else c.outline, trackColor = c.surfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 10.dp),
        )
        Row(Modifier.padding(horizontal = 8.dp)) {
            when (a.state) {
                AreaState.SAVING -> TextAction("Stop") { onStop(a.id) }
                AreaState.STOPPED -> TextAction("Continue") { onResume(a.id) }
                AreaState.SAVED, AreaState.TOO_BIG -> Unit
            }
            TextAction("Delete", color = c.onSurfaceVariant, onClick = onDelete)
        }
    }
}

private fun savedWhen(then: Long, now: Long) = age(then, now).let { if (it == "now") "just now" else if (it[0].isUpperCase()) "on $it" else it }

private val FRAME_INSET = 28.dp

@Composable
private fun PickArea(
    baseMap: BaseMap, me: Me, internet: Boolean, taken: List<String>, onBack: () -> Unit,
    onSave: (String, BaseMap, Bounds, Detail) -> Unit,
) {
    var map by rememberSaveable { mutableStateOf(baseMap) }
    var detail by rememberSaveable { mutableStateOf(Detail.MEDIUM) }
    var box by remember { mutableStateOf<Bounds?>(null) }
    var naming by rememberSaveable { mutableStateOf(false) }
    val camera = rememberMapCamera(keep = false)
    val density = LocalDensity.current
    val dark = LocalRoamColors.current.dark
    var size by remember { mutableStateOf(IntSize.Zero) }
    var native by remember { mutableStateOf<MapLibreMap?>(null) }
    val inset = with(density) { FRAME_INSET.toPx() }

    fun measure(m: MapLibreMap) {
        if (size.width <= 2 * inset || size.height <= 2 * inset) return
        val nw = m.projection.fromScreenLocation(PointF(inset, inset))
        val se = m.projection.fromScreenLocation(PointF(size.width - inset, size.height - inset))
        box = Bounds(
            south = se.latitude.coerceIn(-85.0, 85.0), west = nw.longitude.coerceIn(-180.0, 180.0),
            north = nw.latitude.coerceIn(-85.0, 85.0), east = se.longitude.coerceIn(-180.0, 180.0),
        ).takeIf { it.south < it.north && it.west < it.east }
    }
    LaunchedEffect(native, size) { native?.let { measure(it) } }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        val panelMax = maxHeight * 0.55f
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(onBack)
                Text("Save a map area", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            }
            Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { size = it; camera.size(it.width, it.height, density.density) }) {
                BaseMapView(
                    Modifier.fillMaxSize(), map, dark, rotate = false,
                    onReady = { m ->
                        val start = camera.lastSeen() ?: me.fix?.let { View(it.point, 12.0) } ?: WIDE
                        // The main map is usually closer in than a useful area.
                        camera.attach(m, start.copy(zoom = start.zoom.coerceAtMost(12.0)))
                        m.addOnCameraMoveListener { measure(m) }
                        m.addOnCameraIdleListener { measure(m) }
                        native = m
                    },
                    onStyle = {},
                    onGone = { native = null },
                )
                Frame(inset)
                CreditLine(map, dark, Modifier.align(Alignment.BottomStart))
                me.fix?.let { f ->
                    Box(Modifier.align(Alignment.TopEnd).padding(end = FRAME_INSET, top = FRAME_INSET).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), MaterialTheme.shapes.small)) {
                        TextAction("My location") { camera.goTo(f.point, 12.0) }
                    }
                }
            }
            Hairline(0.dp)
            Column(Modifier.fillMaxWidth().heightIn(max = panelMax).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                Picker("Map", BaseMap.entries, map, { baseMapName(it) }) { map = it }
                Small(map.about())
                Picker("Detail", Detail.entries, detail, { it.title }) { detail = it }
                val e = box?.let { estimate(it, map, detail) }
                Text(
                    when {
                        !internet -> "No internet. An area can only be saved while you're connected."
                        e == null -> "Move the map until the frame covers where you're going."
                        !e.fits -> "Too large to save in one go. Zoom in, or choose less detail."
                        else -> "About ${"%,d".format(e.tiles)} map tiles, ${e.megabytes} MB"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (e != null && !e.fits || !internet) LocalRoamColors.current.caution else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = Gutter, vertical = 10.dp),
                )
                MainButton("Save this area", Modifier.padding(horizontal = Gutter), enabled = internet && e?.fits == true) { naming = true }
            }
        }
    }

    if (naming) {
        var name by rememberSaveable { mutableStateOf("") }
        val fallback = remember(taken) { nextName(taken) }
        RoamDialog({ naming = false }) {
            DialogTitle("Name this area")
            OutlinedTextField(
                value = name, onValueChange = { name = it.take(40) }, singleLine = true, placeholder = { Text(fallback) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter),
            )
            DialogButtons("Save", { naming = false }) {
                naming = false
                box?.let { onSave(name.trim().ifEmpty { fallback }, map, it, detail) }
            }
        }
    }
}

@Composable
private fun <T> Picker(title: String, options: List<T>, selected: T, name: (T) -> String, onPick: (T) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Gutter, vertical = 4.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> Choice(name(o), o == selected) { onPick(o) } }
    }
}

/** What will be saved is inside. Doesn't take touches, so the map below still moves. */
@Composable
private fun Frame(inset: Float) {
    val edge = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width - 2 * inset
        val h = size.height - 2 * inset
        if (w <= 0 || h <= 0) return@Canvas
        val shade = Color.Black.copy(alpha = 0.28f)
        drawRect(shade, Offset.Zero, Size(size.width, inset))
        drawRect(shade, Offset(0f, size.height - inset), Size(size.width, inset))
        drawRect(shade, Offset(0f, inset), Size(inset, h))
        drawRect(shade, Offset(size.width - inset, inset), Size(inset, h))
        drawRoundRect(edge, Offset(inset, inset), Size(w, h), CornerRadius(2.dp.toPx()), style = Stroke(2.dp.toPx()))
    }
}
