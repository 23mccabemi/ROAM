package com.michael.roam.map

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.michael.roam.model.PlaceKind
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Colours for the bubbles, as ARGB. [ground] is the map's own background, so rings around small marks look cut out. */
internal class BubbleColors(
    val dark: Boolean, val people: IntArray, val good: Int, val caution: Int, val quiet: Int, val sos: Int, val onSos: Int, val ground: Int,
)

/** Draws a [BubbleField]. Lengths are in dp: the canvas is scaled. Nothing is created while drawing, except when my colour changes. */
internal class BubblePaint(private val colors: BubbleColors, textScale: Float) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val beam = Paint(Paint.ANTI_ALIAS_FLAG)
    private var beamColor = 0
    private val one = letters(20f)
    private val two = letters(17f)
    private val small = letters(8.5f)

    private val nameSize = 12f * textScale.coerceIn(1f, 1.4f)
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD; textSize = nameSize; color = if (colors.dark) 0xFFF2F2F4.toInt() else 0xFF26262A.toInt()
    }
    private val halo = Paint(name).apply { style = Paint.Style.STROKE; strokeWidth = 3.5f; strokeJoin = Paint.Join.ROUND; color = if (colors.dark) 0xE0131316.toInt() else 0xF0FFFFFF.toInt() }

    private val corners = FloatArray(6)
    private val tailPath = Path()
    private val box = RectF()
    private val names = FloatArray(4 * MAX_NAMES)
    private var namesDrawn = 0
    /** 46 degrees wide, pointing up. */
    private val wedge = Path().apply { moveTo(0f, 0f); arcTo(RectF(-BEAM, -BEAM, BEAM, BEAM), -113f, 46f); close() }

    private val neutral = if (colors.dark) 0xFF55555D.toInt() else 0xFFFFFFFF.toInt()
    private val neutralInk = if (colors.dark) 0xFFFFFFFF.toInt() else 0xFF3A3A40.toInt()
    // White darkened as much as a colour would look dirty.
    private val neutralRim = if (colors.dark) darker(neutral) else 0xFFC9CACF.toInt()

    private fun letters(size: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textSize = size; textAlign = Paint.Align.CENTER }

    private fun colorOf(b: Bubble) = when {
        b.place == PlaceKind.WARNING -> AMBER
        b.kind == Kind.PLACE || b.kind == Kind.GROUP -> neutral
        else -> colors.people[Math.floorMod(b.color, colors.people.size)]
    }
    private fun rimOf(b: Bubble, color: Int) = if (color == neutral) neutralRim else darker(color)

    fun draw(c: Canvas, f: BubbleField, zoom: Double, bearing: Double) {
        val width = f.width
        val height = f.height
        val me = f.me
        for (i in f.drawn.indices) if (f.drawn[i] !== me) accuracy(c, f.drawn[i], zoom)
        if (me != null) {
            accuracy(c, me, zoom)
            if (!f.facing.isNaN()) beam(c, me, f.facing - bearing.toFloat())
        }
        if (zoom >= NAME_ZOOM) names(c, f, width, height)
        if (me != null) flights(c, f, me)
        val list = f.drawn
        // All tails first, so none crosses a neighbour's face. A see-through bubble keeps its own, or it would show through.
        for (i in list.indices) if (seen(list[i], width, height)) {
            rings(c, list[i], f)
            if (list[i].alpha >= 1f) tail(c, list[i])
        }
        for (i in list.indices) if (seen(list[i], width, height)) {
            val b = list[i]
            val alpha = b.alpha
            if (alpha >= 1f) face(c, b) else {
                val reach = MAX_TAIL + 45
                val layer = c.saveLayerAlpha(b.x - reach, b.y - reach, b.x + reach, b.y + reach, (alpha * 255).roundToInt())
                tail(c, b)
                face(c, b)
                c.restoreToCount(layer)
            }
        }
    }

    private fun seen(b: Pin, w: Float, h: Float) = b.x > -80 && b.y > -80 && b.x < w + 80 && b.y < h + 80 ||
        b.tipX > 0 && b.tipY > 0 && b.tipX < w && b.tipY < h

    /** How far off the position can be, around the tip. */
    private fun accuracy(c: Canvas, b: Pin, zoom: Double) {
        val m = b.b.accuracyM ?: return
        val r = (m * dpPerMeter(b.b.point.lat, zoom)).toFloat()
        // A smaller one would hide behind the bubble, a huge one is only a tint.
        if (r < 12 || r > 3000) return
        val color = colorOf(b.b)
        fill.color = faded(color, 0.12f)
        c.drawCircle(b.tipX, b.tipY, r, fill)
        line.color = faded(color, 0.35f); line.strokeWidth = 1f
        c.drawCircle(b.tipX, b.tipY, r, line)
    }

    private fun beam(c: Canvas, me: Pin, degrees: Float) {
        val color = colorOf(me.b)
        if (color != beamColor || beam.shader == null) {
            beamColor = color
            beam.shader = RadialGradient(0f, 0f, BEAM, intArrayOf(faded(color, 0.62f), faded(color, 0.5f), faded(color, 0f)), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        }
        beam.alpha = (me.alpha * 255).roundToInt()
        val save = c.save()
        c.translate(me.x, me.y)
        c.rotate(degrees)
        c.drawPath(wedge, beam)
        c.restoreToCount(save)
    }

    private fun flights(c: Canvas, f: BubbleField, me: Pin) {
        for (i in 0 until f.flights) {
            val t = f.progress(i)
            if (t < 0) continue
            for (k in f.drawn.indices) {
                val to = f.drawn[k]
                if (!f.isFor(i, to)) continue
                val x = me.x + (to.x - me.x) * t
                val y = me.y + (to.y - me.y) * t
                fill.color = colors.ground
                c.drawCircle(x, y, 6f, fill)
                fill.color = colorOf(me.b)
                c.drawCircle(x, y, 4.5f, fill)
            }
        }
    }

    /** Rings that belong behind the bubble. */
    private fun rings(c: Canvas, b: Pin, f: BubbleField) {
        val color = colorOf(b.b)
        val r = b.r * b.scale
        val t = b.ring
        if (t >= 0) {
            // Outgoing spreads from the bubble, incoming closes in on it.
            val size = if (b.ringOut) 0.9f + 2.1f * (1 - (1 - t) * (1 - t) * (1 - t)) else 3f - 2.4f * t * t * t
            line.color = faded(if (color == neutral) neutralInk else color, (if (b.ringOut) 0.9f else 0.75f) * (1 - t) * (1 - t)); line.strokeWidth = 2.5f
            c.drawCircle(b.x, b.y, 25 * size, line)
        }
        if (b.b.sos) {
            val a = f.alarm
            line.color = faded(colors.sos, 0.8f * (1 - a)); line.strokeWidth = 3f
            c.drawCircle(b.x, b.y, r + 6 + 20 * a, line)
            line.color = colors.sos
            c.drawCircle(b.x, b.y, r + 6, line)
        } else if (b.b.unread) {
            line.color = faded(if (color == neutral) neutralInk else color, 0.3f + 0.45f * b.swell); line.strokeWidth = 2.5f
            c.drawCircle(b.x, b.y, r + 5 + 4 * b.swell, line)
        }
    }

    private fun tail(c: Canvas, b: Pin) {
        tail(b.tipX - b.x, b.tipY - b.y, b.r, corners)
        tailPath.rewind()
        tailPath.moveTo(b.x + corners[0], b.y + corners[1])
        tailPath.lineTo(b.x + corners[2], b.y + corners[3])
        tailPath.lineTo(b.x + corners[4], b.y + corners[5])
        tailPath.close()
        fill.color = rimOf(b.b, colorOf(b.b))
        c.drawPath(tailPath, fill)
    }

    private fun face(c: Canvas, b: Pin) {
        val color = colorOf(b.b)
        val r = b.r
        val save = c.save()
        c.translate(b.x, b.y)
        c.scale(b.scale, b.scale)
        fill.color = 0x12000000
        c.drawCircle(0f, 1.5f, r + 4f, fill)
        c.drawCircle(0f, 1f, r + 3f, fill)
        fill.color = rimOf(b.b, color)
        c.drawCircle(0f, 0f, r + RIM, fill)
        fill.color = color
        c.drawCircle(0f, 0f, r, fill)
        val place = b.b.place
        if (place != null) icon(c, place) else {
            val p = if (b.b.letters.length > 1) two else one
            p.color = if (color == neutral) neutralInk else WHITE
            c.drawText(b.b.letters, 0f, -(p.ascent() + p.descent()) / 2, p)
        }
        val health = b.b.health
        if (health != null) {
            fill.color = colors.ground
            c.drawCircle(r * 0.72f, -r * 0.72f, 7f, fill)
            fill.color = when (health) { Freshness.FRESH -> colors.good; Freshness.AGING -> colors.caution; Freshness.OLD -> colors.quiet }
            c.drawCircle(r * 0.72f, -r * 0.72f, 4.8f, fill)
        }
        if (b.b.sos) {
            box.set(-35f, -30f, -5f, -14f)
            fill.color = colors.ground
            c.drawRoundRect(box, 8f, 8f, fill)
            box.inset(1.8f, 1.8f)
            fill.color = colors.sos
            c.drawRoundRect(box, 6.2f, 6.2f, fill)
            small.color = colors.onSos
            c.drawText("SOS", box.centerX(), box.centerY() - (small.ascent() + small.descent()) / 2, small)
        }
        c.restoreToCount(save)
    }

    private fun icon(c: Canvas, kind: PlaceKind) {
        val ink = if (kind == PlaceKind.WARNING) 0xFF2A2005.toInt() else neutralInk
        fill.color = ink
        line.color = ink; line.strokeWidth = 2f
        when (kind) {
            PlaceKind.MEET -> { c.drawLine(-4.5f, -7.5f, -4.5f, 8f, line); c.drawPath(FLAG, fill) }
            PlaceKind.WARNING -> { line.strokeWidth = 3f; c.drawLine(0f, -7.5f, 0f, 1.5f, line); c.drawCircle(0f, 7f, 1.9f, fill) }
            PlaceKind.CAMP -> { c.drawPath(TENT, line); c.drawPath(DOOR, fill) }
            PlaceKind.NOTE -> { c.drawLine(-6.5f, -5f, 6.5f, -5f, line); c.drawLine(-6.5f, 0f, 6.5f, 0f, line); c.drawLine(-6.5f, 5f, 1.5f, 5f, line) }
        }
    }

    // ---- Names

    private fun names(c: Canvas, f: BubbleField, width: Float, height: Float) {
        namesDrawn = 0
        // From the top down: the bubble in front keeps its name when there's room for only one.
        for (i in f.drawn.indices.reversed()) {
            val b = f.drawn[i]
            if (b.b.kind == Kind.ME || b.b.kind == Kind.GROUP || namesDrawn == MAX_NAMES || !seen(b, width, height)) continue
            if (b.nameWidth < 0) b.nameWidth = name.measureText(b.b.name)
            // The side it was on is tried first, so names don't hop about.
            if (!put(c, b, b.nameSide, f, width, height)) for (side in 0..2) if (side != b.nameSide && put(c, b, side, f, width, height)) { b.nameSide = side; break }
        }
    }

    private fun put(c: Canvas, b: Pin, side: Int, f: BubbleField, width: Float, height: Float): Boolean {
        val r = (b.r + RIM) * b.scale + if (b.b.sos || b.b.unread) 12 else 4
        val w = b.nameWidth
        val h = nameSize * 1.2f
        val left: Float
        val top: Float
        when (side) {
            // Under the tip, unless the circle hangs below it.
            0 -> { if (b.armY > -b.r) return false; left = b.tipX - w / 2; top = b.tipY + 2 }
            1 -> { left = b.x + r; top = b.y - h / 2 }
            else -> { left = b.x - r - w; top = b.y - h / 2 }
        }
        if (left < 4 || top < 4 || left + w > width - 4 || top + h > height - 4) return false
        for (k in f.drawn.indices) {
            val o = f.drawn[k]
            if (o === b) continue
            // The circle, and the tip with a little of its tail.
            val dx = o.x.coerceIn(left, left + w) - o.x
            val dy = o.y.coerceIn(top, top + h) - o.y
            if (hypot(dx, dy) < (o.r + RIM) * o.scale + 2) return false
            if (o.tipX > left - 4 && o.tipX < left + w + 4 && o.tipY > top - 2 && o.tipY < top + h + 8) return false
        }
        for (k in 0 until namesDrawn) {
            val n = 4 * k
            if (left < names[n + 2] + 4 && left + w + 4 > names[n] && top < names[n + 3] && top + h > names[n + 1]) return false
        }
        val n = 4 * namesDrawn++
        names[n] = left; names[n + 1] = top; names[n + 2] = left + w; names[n + 3] = top + h
        val alpha = (b.alpha * 255).roundToInt()
        halo.alpha = (alpha * 0.9f).roundToInt(); name.alpha = alpha
        c.drawText(b.b.name, left, top + nameSize, halo)
        c.drawText(b.b.name, left, top + nameSize, name)
        return true
    }

    private companion object {
        const val BEAM = 75f
        const val NAME_ZOOM = 15.0
        const val MAX_NAMES = 40
        const val WHITE = 0xFFFFFFFF.toInt()
        const val AMBER = 0xFFF2B632.toInt()
        val FLAG = Path().apply { moveTo(-4.5f, -8f); lineTo(7f, -4f); lineTo(-4.5f, 0.5f); close() }
        val TENT = Path().apply { moveTo(0f, -7f); lineTo(8.5f, 7f); lineTo(-8.5f, 7f); close() }
        val DOOR = Path().apply { moveTo(0f, 0f); lineTo(3.6f, 7f); lineTo(-3.6f, 7f); close() }

        /** The rim and tail: the same colour, 28 percent darker. */
        fun darker(c: Int) = Color.rgb((Color.red(c) * 0.72f).roundToInt(), (Color.green(c) * 0.72f).roundToInt(), (Color.blue(c) * 0.72f).roundToInt())
        fun faded(c: Int, alpha: Float) = Color.argb((alpha.coerceIn(0f, 1f) * 255).roundToInt(), Color.red(c), Color.green(c), Color.blue(c))
    }
}
