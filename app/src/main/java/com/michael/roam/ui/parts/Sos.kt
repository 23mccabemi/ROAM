package com.michael.roam.ui.parts

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.michael.roam.ui.theme.LocalRoamColors
import kotlinx.coroutines.launch

const val HOLD_MS = 1500L

/** How far a press on an SOS button has got, 0 when nobody is pressing. */
@Stable
class SosHold {
    var progress by mutableFloatStateOf(0f)
}

/**
 * Sends after a full hold. A short tap opens the SOS page instead, which explains and offers a way
 * in for people who can't hold a button. Timed by the clock and not by an animation: phones with
 * animations switched off finish those at once, and a touch would then send an SOS.
 */
@Composable
fun Modifier.holdToSend(hold: SosHold, onTap: () -> Unit, onSend: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val tap by rememberUpdatedState(onTap)
    val send by rememberUpdatedState(onSend)
    return pointerInput(hold) {
        detectTapGestures(onPress = {
            var held = 0L
            val run = scope.launch {
                val start = withFrameMillis { it }
                var buzzed = 0
                while (held < HOLD_MS) {
                    held = withFrameMillis { it } - start
                    hold.progress = (held.toFloat() / HOLD_MS).coerceIn(0.001f, 1f)
                    val step = (held / 300).toInt()
                    if (step > buzzed) {
                        buzzed = step
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                }
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                hold.progress = 0f
                send()
            }
            val lifted = try {
                tryAwaitRelease()
            } finally {
                if (run.isActive) {
                    run.cancel()
                    hold.progress = 0f
                }
            }
            if (lifted && held < 350) tap()
        })
    }.semantics {
        role = Role.Button
        contentDescription = "SOS"
        onClick(label = "open SOS") { tap(); true }
    }
}

/** Floats over the map. Quiet until it's pressed, then fills with red from the bottom as it's held. */
@Composable
fun SosFab(hold: SosHold, onTap: () -> Unit, onSend: () -> Unit, modifier: Modifier = Modifier, /** False in practice: a tap still explains, and holding does nothing. */ live: Boolean = true) {
    val c = LocalRoamColors.current
    // Measured in dp, so the letters stay inside the circle at any text size.
    val letters = with(LocalDensity.current) { 16.dp.toSp() }
    Box(
        modifier.size(56.dp).shadow(6.dp, CircleShape).background(LocalRoamColors.current.floating)
            .drawBehind {
                val top = size.height * (1f - hold.progress)
                drawRect(c.sos, topLeft = Offset(0f, top), size = Size(size.width, size.height - top))
            }
            .then(if (live) Modifier.holdToSend(hold, onTap, onSend) else Modifier.clickable(role = Role.Button, onClickLabel = "open SOS", onClick = onTap).semantics { contentDescription = "SOS" }),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "SOS", style = MaterialTheme.typography.titleMedium.copy(fontSize = letters, fontWeight = FontWeight.Bold), maxLines = 1,
            color = if (hold.progress > 0.45f) c.onSos else c.sosText, modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
fun HoldRing(progress: Float, modifier: Modifier = Modifier, track: Color, fill: Color) {
    Canvas(modifier) {
        val w = 12.dp.toPx()
        val box = Size(size.width - w, size.height - w)
        val at = Offset(w / 2, w / 2)
        drawArc(track, 0f, 360f, false, at, box, style = Stroke(w))
        if (progress > 0f) drawArc(fill, -90f, 360f * progress, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** While the small SOS button is held, the finger hides it, so the ring is drawn large in the middle. The SOS page has its own. */
@Composable
fun HoldOverlay(hold: SosHold, enabled: Boolean) {
    val p = hold.progress
    if (!enabled || p <= 0f) return
    val c = LocalRoamColors.current
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = Gutter)) {
            Box(contentAlignment = Alignment.Center) {
                HoldRing(p, Modifier.size(200.dp), track = MaterialTheme.colorScheme.outlineVariant, fill = c.sos)
                Text("SOS", style = MaterialTheme.typography.displayMedium, color = c.sosText)
            }
            Spacer(Modifier.height(28.dp))
            Text("Keep holding to send", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text("Let go to cancel", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}
