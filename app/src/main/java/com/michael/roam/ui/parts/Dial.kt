package com.michael.roam.ui.parts

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.michael.roam.ui.compassWord
import com.michael.roam.ui.relativeDeg
import com.michael.roam.ui.turnWords

/**
 * Points at someone. With a compass reading, the arrow is relative to the way the phone faces and
 * the N mark swings round with it. Without one, north stays at the top, which still can be read
 * like a map.
 */
@Composable
fun Dial(
    bearing: Double,
    heading: Float?,
    size: Dp,
    modifier: Modifier = Modifier,
    arrow: Color = MaterialTheme.colorScheme.primary,
    ring: Color = MaterialTheme.colorScheme.outlineVariant,
    mark: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val north = swing(-(heading ?: 0f))
    val aim = swing((bearing - (heading ?: 0f)).toFloat())
    val measurer = rememberTextMeasurer()
    // Sized from the dial, not the system font: it's a mark on an instrument.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val n = measurer.measure("N", MaterialTheme.typography.titleSmall.copy(color = mark, fontSize = with(density) { 16.dp.toSp() }))
    val words = if (heading == null) "Arrow pointing ${compassWord(bearing)}, north is up" else "Arrow pointing ${turnWords(relativeDeg(bearing, heading.toDouble()))}"

    Canvas(modifier.size(size).semantics { contentDescription = words }) {
        val r = this.size.minDimension / 2
        val c = center
        val line = 1.5.dp.toPx()
        drawCircle(ring, r - line, c, style = Stroke(line))
        rotate(north, c) {
            for (i in 1..7) rotate(i * 45f, c) {
                val long = if (i % 2 == 0) 10.dp.toPx() else 5.dp.toPx()
                drawLine(ring, Offset(c.x, c.y - r + line), Offset(c.x, c.y - r + line + long), line)
            }
            rotate(-north, Offset(c.x, c.y - r + 18.dp.toPx())) {
                drawText(n, topLeft = Offset(c.x - n.size.width / 2f, c.y - r + 18.dp.toPx() - n.size.height / 2f))
            }
        }
        rotate(aim, c) {
            // Long and narrow, with the tip near the rim, so there's no doubt which end points.
            val tip = r * 0.8f
            val wing = r * 0.24f
            val p = Path().apply {
                moveTo(c.x, c.y - tip)
                lineTo(c.x + wing, c.y + r * 0.42f)
                lineTo(c.x, c.y + r * 0.28f)
                lineTo(c.x - wing, c.y + r * 0.42f)
                close()
            }
            drawPath(p, arrow)
            drawPath(p, arrow, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Follows an angle the short way round, so passing north doesn't spin the arrow through a full turn. */
@Composable
private fun swing(target: Float): Float {
    val total = remember { floatArrayOf(target) }
    total[0] += relativeDeg(target.toDouble(), total[0].toDouble()).toFloat()
    val shown by animateFloatAsState(total[0], tween(180), label = "swing")
    return shown
}
