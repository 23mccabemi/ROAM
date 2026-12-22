package com.michael.roam.map

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.RectF
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.michael.roam.model.BaseMap
import com.michael.roam.model.CrewSos
import com.michael.roam.model.GeoPoint
import com.michael.roam.model.Me
import com.michael.roam.model.Member
import com.michael.roam.model.NodeNum
import com.michael.roam.model.Place
import com.michael.roam.ui.parts.Body
import com.michael.roam.ui.parts.DialogTitle
import com.michael.roam.ui.parts.Line
import com.michael.roam.ui.parts.LocalNow
import com.michael.roam.ui.parts.RoamDialog
import com.michael.roam.ui.parts.open
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlinx.coroutines.delay
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Point

/** The group on a map. Everything shown comes from memory or saved tiles, so it works with no signal. */
@Composable
fun RoamMap(
    modifier: Modifier,
    me: Me,
    members: List<Member>,
    places: List<Place>,
    sos: List<CrewSos>,
    baseMap: BaseMap,
    dark: Boolean,
    camera: MapCamera,
    onTapMember: (NodeNum) -> Unit,
    onTapPlace: (Long) -> Unit,
    onLongPress: (GeoPoint) -> Unit,
    contentPadding: PaddingValues,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val left = with(density) { contentPadding.calculateStartPadding(direction).toPx() }
    val top = with(density) { contentPadding.calculateTopPadding().toPx() }
    val right = with(density) { contentPadding.calculateEndPadding(direction).toPx() }
    val bottom = with(density) { contentPadding.calculateBottomPadding().toPx() }

    val tapMember by rememberUpdatedState(onTapMember)
    val tapPlace by rememberUpdatedState(onTapPlace)
    val longPress by rememberUpdatedState(onLongPress)
    val people by rememberUpdatedState(members)
    val meNow by rememberUpdatedState(me)

    val layers = remember { GroupLayers() }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    // Rounded, because pins only regroup when the zoom has really changed.
    var zoom by remember { mutableDoubleStateOf(WIDE.zoom) }

    LaunchedEffect(camera, left, top, right, bottom) { camera.pad(left.toDouble(), top.toDouble(), right.toDouble(), bottom.toDouble()) }

    Box(modifier) {
        BaseMapView(
            Modifier.fillMaxSize().onSizeChanged { camera.size(it.width, it.height, density.density) },
            baseMap, dark, rotate = true,
            onReady = { m ->
                camera.attach(m, camera.lastSeen() ?: opening(meNow, people))
                zoom = camera.zoom
                m.addOnCameraMoveListener {
                    camera.moved()
                    if (abs(camera.zoom - zoom) > 0.2) zoom = camera.zoom
                }
                m.addOnCameraIdleListener { camera.settled(); zoom = camera.zoom }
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
                m.addOnMapClickListener { at ->
                    val p = m.projection.toScreenLocation(at)
                    when (val t = layers.hit(m, p.x, p.y, 12 * density.density)) {
                        is Target.Person -> tapMember(t.node)
                        is Target.Spot -> tapPlace(t.id)
                        is Target.Group -> camera.fit(t.points)
                        null -> Unit
                    }
                    true
                }
                m.addOnMapLongClickListener { at -> longPress(GeoPoint(at.latitude, at.longitude)); true }
                map = m
            },
            onStyle = { s -> layers.install(s, MarkerArt(context, dark), dark); style = s },
            onGone = { camera.detach(); layers.forget(); map = null; style = null },
        )
        CreditLine(baseMap, dark, Modifier.align(Alignment.BottomStart).padding(contentPadding))
    }

    val m = map
    if (m != null) LaunchedEffect(m, top, right) {
        val edge = 12 * density.density
        m.uiSettings.setCompassMargins(0, (top + edge).toInt(), (right + edge).toInt(), 0)
    }

    LaunchedEffect(camera.following, me.fix?.point, map) { if (camera.following) me.fix?.let { camera.recenter(it.point) } }

    val now = LocalNow.current
    // A small turn of the phone isn't worth a new frame.
    val turn = me.headingDeg?.let { (it / 3).toInt() * 3f }
    val scene = remember(me.fix, turn, members, places, sos, zoom, now) { overlay(me.copy(headingDeg = turn), members, places, sos, zoom, now) }
    LaunchedEffect(style, scene) { style?.let { layers.show(it, scene) } }

    val owner = LocalLifecycleOwner.current
    LaunchedEffect(style, scene.sosShown) {
        val s = style ?: return@LaunchedEffect
        if (scene.sosShown) owner.repeatOnLifecycle(Lifecycle.State.STARTED) { layers.pulse(s, context) }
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
    .foregroundLoadColor(if (dark) 0xFF151C1F.toInt() else 0xFFF5F5F1.toInt())
    .logoEnabled(false)
    // The credit is a line of our own, see CreditLine.
    .attributionEnabled(false)
    .tiltGesturesEnabled(false)
    .rotateGesturesEnabled(rotate)
    .compassEnabled(rotate)
    .compassGravity(Gravity.TOP or Gravity.END)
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
        val ink = if (dark) Color(0xFFC6D0D3) else Color(0xFF29343A)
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

/** The app's own layers on top of a style. A new style starts empty, so [install] runs for each one. */
private class GroupLayers {
    private var targets: Map<String, Target> = emptyMap()
    private var art: MarkerArt? = null
    private val drawn = HashSet<Art>()

    fun forget() { targets = emptyMap(); art = null; drawn.clear() }

    fun install(s: Style, a: MarkerArt, dark: Boolean) {
        art = a
        drawn.clear()
        s.transition = TransitionOptions(0, 0)
        listOf(ACCURACY, TRUTH, PLACES, PEOPLE, SOS, ME).forEach { s.addSource(GeoJsonSource(it)) }
        val accent = if (dark) 0xFF8CC7DC.toInt() else 0xFF14566E.toInt()
        val soft = if (dark) 0xFFA9B6BA.toInt() else 0xFF4A575C.toInt()

        s.addLayer(FillLayer("roam-accuracy", ACCURACY).withProperties(PropertyFactory.fillColor(accent), PropertyFactory.fillOpacity(0.12f)))
        s.addLayer(LineLayer("roam-accuracy-edge", ACCURACY).withProperties(PropertyFactory.lineColor(accent), PropertyFactory.lineOpacity(0.5f), PropertyFactory.lineWidth(1f)))
        s.addLayer(LineLayer("roam-truth-line", TRUTH).withProperties(PropertyFactory.lineColor(soft), PropertyFactory.lineWidth(1.5f)))
        s.addLayer(CircleLayer("roam-truth-dot", TRUTH).withFilter(Expression.eq(Expression.geometryType(), "Point"))
            .withProperties(PropertyFactory.circleColor(soft), PropertyFactory.circleRadius(2.5f), PropertyFactory.circleStrokeColor(if (dark) AndroidColor.BLACK else AndroidColor.WHITE), PropertyFactory.circleStrokeWidth(1f)))
        // Space is given out from the top layer down: pins always show, and a name gives way to a pin.
        s.addLayer(names("roam-place-names", PLACES, 17f))
        s.addLayer(names("roam-names", PEOPLE, 19f))
        s.addLayer(CircleLayer(PULSE, SOS).withProperties(PropertyFactory.circleColor(MarkerArt.SOS_RED), PropertyFactory.circleRadius(34f), PropertyFactory.circleOpacity(0.25f)))
        s.addLayer(pins(PLACE_PINS, PLACES))
        s.addLayer(pins(PEOPLE_PINS, PEOPLE))
        s.addLayer(pins("roam-me", ME).withProperties(
            PropertyFactory.iconRotate(Expression.get("turn")), PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP), PropertyFactory.iconIgnorePlacement(true),
        ))
        s.addLayer(names("roam-sos-names", SOS, 24f).withProperties(PropertyFactory.iconAllowOverlap(true)))
        s.addLayer(pins(SOS_PINS, SOS))
    }

    private fun pins(id: String, source: String) = SymbolLayer(id, source).withProperties(
        PropertyFactory.iconImage(Expression.get("img")), PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconPadding(0f),
    )

    private fun names(id: String, source: String, below: Float) = SymbolLayer(id, source).withFilter(Expression.has("label")).withProperties(
        PropertyFactory.iconImage(Expression.get("label")), PropertyFactory.iconAnchor(Property.ICON_ANCHOR_TOP),
        PropertyFactory.iconOffset(arrayOf(0f, below)), PropertyFactory.iconPadding(0f),
    )

    fun show(s: Style, o: Overlay) {
        val a = art ?: return
        // A style that has been replaced throws on every call.
        if (!s.isFullyLoaded) return
        // Pictures first: a layer that asks for a missing one draws nothing.
        (o.art - drawn).forEach { s.addImage(it.id(), a.draw(it)); drawn += it }
        targets = o.targets
        set(s, ACCURACY, o.accuracy)
        set(s, TRUTH, o.truth)
        set(s, PLACES, o.places)
        set(s, PEOPLE, o.people)
        set(s, SOS, o.sos)
        set(s, ME, o.me)
        // Ages in labels make new pictures over time. Clear out now and then.
        if (drawn.size > 150) {
            val unused = drawn - o.art
            unused.forEach { s.removeImage(it.id()) }
            drawn -= unused
        }
    }

    private fun set(s: Style, source: String, json: String) = s.getSourceAs<GeoJsonSource>(source)?.setGeoJson(json)

    /** The nearest thing to a tap, or null. SOS wins over people, and people over places. */
    fun hit(m: MapLibreMap, x: Float, y: Float, reach: Float): Target? {
        val area = RectF(x - reach, y - reach, x + reach, y + reach)
        for (layer in listOf(SOS_PINS, PEOPLE_PINS, PLACE_PINS)) {
            val best = m.queryRenderedFeatures(area, layer).mapNotNull { f ->
                val at = f.geometry() as? Point ?: return@mapNotNull null
                val target = f.getStringProperty("key")?.let { targets[it] } ?: return@mapNotNull null
                val p = m.projection.toScreenLocation(LatLng(at.latitude(), at.longitude()))
                target to hypot(p.x - x, p.y - y)
            }.minByOrNull { it.second }
            if (best != null) return best.first
        }
        return null
    }

    /** Runs until cancelled. Still, but visible, when the phone has animations turned off. */
    suspend fun pulse(s: Style, context: Context) {
        if (Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) return
        val begin = System.nanoTime()
        while (s.isFullyLoaded) {
            val t = ((System.nanoTime() - begin) / 1e9 % PERIOD_S) / PERIOD_S
            val wave = (0.5 - 0.5 * sin(PI / 2 + 2 * PI * t)).toFloat()
            s.getLayer(PULSE)?.setProperties(PropertyFactory.circleRadius(26f + 16f * wave), PropertyFactory.circleOpacity(0.38f - 0.26f * wave))
            delay(66)
        }
    }

    private companion object {
        const val PERIOD_S = 2.6
        const val ACCURACY = "roam-accuracy-src"
        const val TRUTH = "roam-truth-src"
        const val PLACES = "roam-places-src"
        const val PEOPLE = "roam-people-src"
        const val SOS = "roam-sos-src"
        const val ME = "roam-me-src"
        const val PULSE = "roam-sos-pulse"
        const val PLACE_PINS = "roam-places"
        const val PEOPLE_PINS = "roam-people"
        const val SOS_PINS = "roam-sos"
    }
}
