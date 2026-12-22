package com.michael.roam.map

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.michael.roam.model.BaseMap
import com.michael.roam.model.CrewSos
import com.michael.roam.model.GeoPoint
import com.michael.roam.model.Me
import com.michael.roam.model.Member
import com.michael.roam.model.NodeNum
import com.michael.roam.model.Place
import com.michael.roam.model.ReachCell
import com.michael.roam.model.ThreadId
import com.michael.roam.ui.parts.Body
import com.michael.roam.ui.parts.DialogTitle
import com.michael.roam.ui.parts.Line
import com.michael.roam.ui.parts.LocalNow
import com.michael.roam.ui.parts.RoamDialog
import com.michael.roam.ui.parts.open
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.RotateGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/** The group on a map. Everything shown comes from memory or saved tiles, so it works with no signal. */
@Composable
fun RoamMap(
    modifier: Modifier,
    me: Me,
    members: List<Member>,
    places: List<Place>,
    sos: List<CrewSos>,
    /** People with a private message I haven't read. */
    unread: Set<NodeNum>,
    selected: NodeNum?,
    /** The range log, empty when it isn't shown. */
    reach: List<ReachCell>,
    /** Something left this phone for a person or the group. */
    sent: Flow<ThreadId>,
    baseMap: BaseMap,
    dark: Boolean,
    camera: MapCamera,
    onTapMember: (NodeNum) -> Unit,
    onTapPlace: (Long) -> Unit,
    onTapEmpty: () -> Unit,
    onTapMe: () -> Unit,
    onLongPress: (GeoPoint) -> Unit,
    contentPadding: PaddingValues,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val left = with(density) { contentPadding.calculateStartPadding(direction).toPx() }
    val top = with(density) { contentPadding.calculateTopPadding().toPx() }
    val right = with(density) { contentPadding.calculateEndPadding(direction).toPx() }
    val bottom = with(density) { contentPadding.calculateBottomPadding().toPx() }

    val tapEmpty by rememberUpdatedState(onTapEmpty)
    val longPress by rememberUpdatedState(onLongPress)
    val people by rememberUpdatedState(members)
    val meNow by rememberUpdatedState(me)
    val open by rememberUpdatedState { b: Pin ->
        when (b.b.kind) {
            Kind.PERSON -> onTapMember(b.b.id)
            Kind.PLACE -> onTapPlace(b.b.id)
            Kind.ME -> onTapMe()
            Kind.GROUP -> camera.partCrowd(b.members.map { it.b.point })
        }
    }

    val field = remember { BubbleField() }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    /** Counts camera changes. Only drawing reads it, so moving the map recomposes nothing. */
    val moves = remember { mutableIntStateOf(0) }
    var turned by remember { mutableStateOf(false) }

    LaunchedEffect(camera, left, top, right, bottom) { camera.pad(left.toDouble(), top.toDouble(), right.toDouble(), bottom.toDouble()) }

    Box(modifier) {
        BaseMapView(
            Modifier.fillMaxSize().onSizeChanged { camera.size(it.width, it.height, density.density) },
            baseMap, dark, rotate = true,
            onReady = { m ->
                camera.attach(m, camera.lastSeen() ?: opening(meNow, people))
                m.addOnCameraMoveListener {
                    camera.moved()
                    moves.intValue++
                }
                m.addOnCameraIdleListener {
                    camera.settled()
                    turned = abs(turn(0f, m.cameraPosition.bearing.toFloat())) > 1
                    moves.intValue++
                }
                m.addOnRotateListener(object : MapLibreMap.OnRotateListener {
                    override fun onRotateBegin(detector: RotateGestureDetector) { turned = true }
                    override fun onRotate(detector: RotateGestureDetector) = Unit
                    override fun onRotateEnd(detector: RotateGestureDetector) = Unit
                })
                m.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                    override fun onMoveBegin(detector: MoveGestureDetector) {
                        camera.touched()
                        // Two fingers means zooming, which is fine while following.
                        if (detector.pointersCount == 1) camera.following = false
                    }
                    override fun onMove(detector: MoveGestureDetector) {
                        if (detector.pointersCount == 1) camera.following = false
                    }
                    override fun onMoveEnd(detector: MoveGestureDetector) = Unit
                })
                // The map gets every touch, also one that starts on a bubble, so panning and zooming always work.
                m.addOnMapClickListener { at ->
                    val b = pick(m, field, at, density.density)
                    if (b != null) open(b) else tapEmpty()
                    true
                }
                m.addOnMapLongClickListener { at ->
                    if (pick(m, field, at, density.density) == null) longPress(GeoPoint(at.latitude, at.longitude))
                    true
                }
                map = m
            },
            onStyle = { moves.intValue++ },
            onGone = { camera.detach(); map = null },
        )
        val now = LocalNow.current
        val list = remember(me, members, places, sos, unread, selected, now) { bubbles(me, members, places, sos, unread, selected, now) }
        val projector = remember(map, density) { map?.let { MapProjector(it, density.density) } }
        BubbleLayer(Modifier.fillMaxSize(), field, list, me.headingDeg, sent, projector, moves, dark, reach) { open(it) }
        CreditLine(baseMap, dark, Modifier.align(Alignment.BottomStart).padding(contentPadding))
        if (turned) NorthButton(
            Modifier.align(Alignment.TopEnd).padding(contentPadding).padding(12.dp),
            degrees = { moves.intValue; -(map?.cameraPosition?.bearing ?: 0.0).toFloat() },
            onClick = camera::north,
        )
    }

    LaunchedEffect(camera.following, me.fix?.point, map) { if (camera.following) me.fix?.let { camera.recenter(it.point) } }
}

private fun pick(m: MapLibreMap, field: BubbleField, at: LatLng, density: Float): Pin? {
    val p = m.projection.toScreenLocation(at)
    return field.pick(p.x / density, p.y / density)
}

private class MapProjector(private val map: MapLibreMap, private val density: Float) : Projector {
    override fun project(geo: DoubleArray, out: DoubleArray) {
        map.projection.toScreenLocations(geo, out)
        for (i in out.indices) out[i] /= density.toDouble()
    }
    override val zoom get() = map.cameraPosition.zoom
    override val bearing get() = map.cameraPosition.bearing
}

/** Shown while the map is turned. Points north, and puts it back up. */
@Composable
private fun NorthButton(modifier: Modifier, degrees: () -> Float, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val pale = MaterialTheme.colorScheme.outline
    Surface(
        onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp,
        modifier = modifier.size(48.dp).semantics { contentDescription = "Turn the map north up" },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 5.dp.toPx()
            val h = 13.dp.toPx()
            rotate(degrees()) {
                drawPath(Path().apply { moveTo(center.x, center.y - h); lineTo(center.x + w, center.y); lineTo(center.x - w, center.y); close() }, ink)
                drawPath(Path().apply { moveTo(center.x, center.y + h); lineTo(center.x + w, center.y); lineTo(center.x - w, center.y); close() }, pale)
            }
        }
    }
}

private fun opening(me: Me, members: List<Member>): View =
    me.fix?.let { View(it.point, 15.0) } ?: fitView(members.mapNotNull { it.fix?.point }, 300.0, 300.0) ?: WIDE

/** A MapLibre view that follows the screen's lifecycle and the chosen base map. */
@Composable
internal fun BaseMapView(
    modifier: Modifier, baseMap: BaseMap, dark: Boolean, rotate: Boolean,
    onReady: (MapLibreMap) -> Unit, onStyle: (Style) -> Unit, onGone: () -> Unit,
) {
    val context = LocalContext.current
    val ready by rememberUpdatedState(onReady)
    val styled by rememberUpdatedState(onStyle)
    val gone by rememberUpdatedState(onGone)
    val view = remember {
        if (!MapSetup.start(context)) null
        else try {
            MapView(context, options(context, dark, rotate))
        } catch (_: Throwable) {
            null
        }
    }
    if (view == null) {
        Box(modifier, contentAlignment = Alignment.Center) { Body("The map can't be shown on this phone. Everything else still works.") }
        return
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(view, owner) {
        var started = false
        var resumed = false
        view.onCreate(null)
        // Adding the observer replays the events up to the current state.
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> { view.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { view.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { view.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { view.onStop(); started = false }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        view.getMapAsync { m -> map = m; ready(m) }
        onDispose {
            owner.lifecycle.removeObserver(observer)
            gone()
            map = null
            if (resumed) view.onPause()
            if (started) view.onStop()
            view.onDestroy()
        }
    }
    LaunchedEffect(map, baseMap, dark) {
        map?.setStyle(Style.Builder().fromJson(styleJson(baseMap, dark))) { styled(it) }
    }
    AndroidView(factory = { view }, modifier = modifier)
}

private fun options(context: Context, dark: Boolean, rotate: Boolean) = MapLibreMapOptions.createFromAttributes(context)
    // Drawn with the rest of the screen, so the red night filter covers it too.
    .textureMode(true)
    .foregroundLoadColor(if (dark) 0xFF151517.toInt() else 0xFFF1F2F3.toInt())
    .logoEnabled(false)
    // The credit is a line of our own, see CreditLine.
    .attributionEnabled(false)
    .tiltGesturesEnabled(false)
    .rotateGesturesEnabled(rotate)
    // The main map has a north button of its own.
    .compassEnabled(false)
    .minZoomPreference(1.0)
    .maxZoomPreference(19.0)

/** Who made the map. Required by the map's sources, so it's always on the map. */
@Composable
internal fun CreditLine(baseMap: BaseMap, dark: Boolean, modifier: Modifier = Modifier) {
    var showing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Box(
        modifier.clickable(onClickLabel = "show map credits", role = Role.Button) { showing = true }
            .heightIn(min = 40.dp).widthIn(max = 230.dp).padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        val halo = if (dark) Color.Black else Color.White
        val ink = if (dark) Color(0xFFB9B9C0) else Color(0xFF55555C)
        Text(
            baseMap.shortCredit(),
            style = MaterialTheme.typography.bodySmall.copy(shadow = Shadow(halo, blurRadius = 6f)),
            color = ink, textAlign = TextAlign.Start,
        )
    }
    if (showing) RoamDialog({ showing = false }) {
        DialogTitle("Map credits")
        baseMap.credits().forEach { c -> Line(c.text, onClick = { context.open(Intent(Intent.ACTION_VIEW, Uri.parse(c.url))) }) }
        Line("MapLibre", detail = "Draws the map", onClick = { context.open(Intent(Intent.ACTION_VIEW, Uri.parse("https://maplibre.org"))) })
    }
}
