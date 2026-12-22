package com.michael.roam.map

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.michael.roam.model.CrewSos
import com.michael.roam.model.GeoPoint
import com.michael.roam.model.Me
import com.michael.roam.model.Member
import com.michael.roam.model.NodeNum
import com.michael.roam.model.Place
import com.michael.roam.model.ReachCell
import com.michael.roam.model.ThreadId
import com.michael.roam.ui.parts.LocalNow
import com.michael.roam.ui.parts.LocalStill
import com.michael.roam.ui.theme.LocalRoamColors
import com.michael.roam.ui.theme.MemberPalette
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Where a screen reader finds a bubble. */
private data class Spot(val key: String, val words: String, val at: IntOffset)

/**
 * The bubbles, drawn over the map. It takes no touches: the map gets them all and asks [field] what was hit.
 * [moves] changes whenever the camera does. It's read while drawing, so a moving map only redraws this layer.
 */
@Composable
internal fun BubbleLayer(
    modifier: Modifier, field: BubbleField, bubbles: List<Bubble>, headingDeg: Float?, sent: Flow<ThreadId>,
    projector: Projector?, moves: MutableIntState, dark: Boolean, reach: List<ReachCell>, onOpen: (Pin) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val still = LocalStill.current || remember { animationsOff(context) }
    val roam = LocalRoamColors.current
    val paint = remember(dark, roam, density.fontScale) {
        BubblePaint(
            BubbleColors(
                dark, IntArray(MemberPalette.size) { MemberPalette[it].toArgb() }, good = roam.good.toArgb(),
                caution = if (dark) roam.caution.toArgb() else 0xFFE09A1A.toInt(), quiet = if (dark) 0xFF8A8A93.toInt() else 0xFF9A9AA3.toInt(),
                sos = roam.sos.toArgb(), onSos = roam.onSos.toArgb(), ground = if (dark) 0xFF151517.toInt() else 0xFFF1F2F3.toInt(),
            ),
            density.fontScale,
        )
    }
    val open by rememberUpdatedState(onOpen)
    val range = remember(reach) { RangeDots(reach) }

    val frame = remember { mutableIntStateOf(0) }
    // Drawing finds out that something has to move, and these pass it on.
    val wake = remember { Channel<Unit>(Channel.CONFLATED) }
    val moved = remember { Channel<Unit>(Channel.CONFLATED) }
    var spots by remember { mutableStateOf(emptyList<Spot>()) }

    SideEffect {
        if (field.show(bubbles, headingDeg, still, System.currentTimeMillis())) {
            frame.intValue++
            moved.trySend(Unit)
        }
    }
    LaunchedEffect(field) {
        for (go in wake) {
            var last = 0L
            while (field.moving) {
                // A pulsing SOS alone doesn't need every frame.
                if (!field.restless) delay(40)
                withFrameNanos { t ->
                    field.step(if (last == 0L) 0.016f else (t - last) / 1e9f)
                    last = t
                    frame.intValue++
                }
            }
        }
    }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(field, sent, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) { sent.collect { field.sent(it); frame.intValue++ } }
    }

    Box(
        modifier.clipToBounds().drawBehind {
            moves.intValue
            frame.intValue
            val p = projector ?: return@drawBehind
            field.width = size.width / this.density
            field.height = size.height / this.density
            field.place(p)
            if (field.moving) wake.trySend(Unit)
            if (field.takeMoved()) moved.trySend(Unit)
            drawIntoCanvas { canvas ->
                val c = canvas.nativeCanvas
                val save = c.save()
                c.scale(this.density, this.density)
                range.draw(c, p, field.width, field.height)
                paint.draw(c, field, p.zoom, p.bearing)
                c.restoreToCount(save)
            }
        },
    ) {
        LaunchedEffect(field, still, density) {
            for (change in moved) {
                // Not worth keeping up with a map that's still sliding.
                if (!still) do delay(300) while (moved.tryReceive().isSuccess)
                val half = 24 * density.density
                spots = field.drawn.filter { it.x in 0f..field.width && it.y in 0f..field.height }.map { b ->
                    Spot(b.b.key, b.b.words, IntOffset((b.x * density.density - half).roundToInt(), (b.y * density.density - half).roundToInt()))
                }
            }
        }
        spots.forEach { s ->
            key(s.key) {
                Box(
                    Modifier.offset { s.at }.size(48.dp).semantics {
                        contentDescription = s.words
                        role = Role.Button
                        onClick { field.drawn.firstOrNull { it.b.key == s.key }?.let { open(it) }; true }
                    },
                )
            }
        }
    }
}

private fun animationsOff(context: Context) = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** The same bubbles over a drawn neighbourhood, for pictures of the app where MapLibre can't run. */
@Composable
fun BubblePreview(
    modifier: Modifier, me: Me, members: List<Member>, places: List<Place>, sos: List<CrewSos>, unread: Set<NodeNum>, selected: NodeNum?,
    center: GeoPoint, zoom: Double, dark: Boolean, contentPadding: PaddingValues,
    reach: List<ReachCell> = emptyList(),
    onTapMember: (NodeNum) -> Unit = {}, onTapPlace: (Long) -> Unit = {}, onTapEmpty: () -> Unit = {}, onTapMe: () -> Unit = {},
) {
    val now = LocalNow.current
    val dp = LocalDensity.current.density
    val direction = LocalLayoutDirection.current
    val field = remember { BubbleField() }
    val moves = remember { mutableIntStateOf(0) }
    val list = remember(me, members, places, sos, unread, selected, now) { bubbles(me, members, places, sos, unread, selected, now) }
    val projector = remember(center, zoom) { FlatProjector(center, zoom) }
    val open by rememberUpdatedState { b: Pin ->
        when (b.b.kind) {
            Kind.PERSON -> onTapMember(b.b.id)
            Kind.PLACE -> onTapPlace(b.b.id)
            Kind.ME -> onTapMe()
            Kind.GROUP -> Unit
        }
    }
    val empty by rememberUpdatedState(onTapEmpty)
    val left = contentPadding.calculateStartPadding(direction).value
    val right = contentPadding.calculateEndPadding(direction).value
    val top = contentPadding.calculateTopPadding().value
    val bottom = contentPadding.calculateBottomPadding().value
    Box(
        modifier.clipToBounds().drawBehind {
            val w = size.width / this.density
            val h = size.height / this.density
            projector.middleX = (left + w - right) / 2
            projector.middleY = (top + h - bottom) / 2
            drawIntoCanvas { canvas ->
                val c = canvas.nativeCanvas
                val save = c.save()
                c.scale(this.density, this.density)
                quietMap(c, w, h, dark)
                c.restoreToCount(save)
            }
        }.pointerInput(field, dp) {
            detectTapGestures { at -> field.pick(at.x / dp, at.y / dp)?.let { open(it) } ?: empty() }
        },
    ) { BubbleLayer(Modifier.fillMaxSize(), field, list, me.headingDeg, remember { emptyFlow() }, projector, moves, dark, reach) { open(it) } }
}

private class FlatProjector(private val center: GeoPoint, override val zoom: Double) : Projector {
    /** The middle of what isn't covered, known once it's drawn. */
    var middleX = 0f
    var middleY = 0f
    override val bearing = 0.0
    override fun project(geo: DoubleArray, out: DoubleArray) {
        val scale = worldDp(zoom)
        for (i in geo.indices step 2) {
            out[i] = (worldX(geo[i + 1]) - worldX(center.lon)) * scale + middleX
            out[i + 1] = (worldY(geo[i]) - worldY(center.lat)) * scale + middleY
        }
    }
}
