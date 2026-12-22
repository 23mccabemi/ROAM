package com.michael.roam.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.michael.roam.R
import com.michael.roam.model.PlaceKind
import com.michael.roam.ui.theme.memberColor
import kotlin.math.ceil
import kotlin.math.max

/**
 * Draws pins and names as pictures. The map's own text needs letter shapes from the internet, and
 * the USGS maps have none at all. Sizes are in dp; pictures are made at the phone's density.
 */
internal class MarkerArt(context: Context, private val dark: Boolean) {
    private val metrics = context.resources.displayMetrics
    private val dp = metrics.density
    /** Names follow the phone's text size, up to where they'd cover the map. */
    private val textScale = context.resources.configuration.fontScale.coerceIn(1f, 1.4f)
    private val bold: Typeface = font(context, R.font.public_sans_bold)
    private val semi: Typeface = font(context, R.font.public_sans_semibold)

    private val paper = if (dark) 0xFF161D20.toInt() else 0xFFFFFFFF.toInt()
    private val ink = if (dark) 0xFFE5EBEC.toInt() else 0xFF151C1F.toInt()
    private val soft = if (dark) 0xFFA9B6BA.toInt() else 0xFF4A575C.toInt()
    private val accent = if (dark) 0xFF8CC7DC.toInt() else 0xFF14566E.toInt()
    private val caution = if (dark) 0xFFF0BE5C.toInt() else 0xFF8A5A00.toInt()

    private fun font(context: Context, id: Int): Typeface = try {
        ResourcesCompat.getFont(context, id)
    } catch (_: Exception) {
        null
    } ?: Typeface.DEFAULT_BOLD

    fun draw(art: Art): Bitmap = when (art) {
        is Art.Person -> person(art)
        is Art.Count -> square(44f) { c -> disc(c, 22f, 19f, ink, paper); c.centered(art.n.toString(), 22f, 15f, paper, bold) }
        is Art.Spot -> spot(art.kind)
        is Art.Label -> label(art)
        is Art.MyDot -> square(28f) { c -> disc(c, 14f, 9f, if (art.old) soft else accent, paper, ring = 3f) }
        Art.Sos -> square(52f) { c -> disc(c, 26f, 22f, SOS_RED, 0xFFFFFFFF.toInt(), ring = 2.5f); c.centered("SOS", 26f, 14f, 0xFFFFFFFF.toInt(), bold) }
        Art.Heading -> heading()
    }

    private fun bitmap(w: Float, h: Float): Bitmap =
        Bitmap.createBitmap(max(1, ceil(w * dp).toInt()), max(1, ceil(h * dp).toInt()), Bitmap.Config.ARGB_8888)
            // MapLibre reads the scale from here.
            .apply { density = metrics.densityDpi }

    private fun square(size: Float, draw: (Canvas) -> Unit): Bitmap = bitmap(size, size).also { b ->
        draw(Canvas(b).apply { scale(dp, dp) })
    }

    private fun paint(color: Int, stroke: Float? = null) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        if (stroke != null) { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    }

    private fun disc(c: Canvas, mid: Float, r: Float, fill: Int, edge: Int, ring: Float = 2f) {
        c.drawCircle(mid, mid, r + ring, paint(edge))
        c.drawCircle(mid, mid, r, paint(fill))
    }

    private fun Canvas.centered(text: String, mid: Float, size: Float, color: Int, face: Typeface) {
        val p = paint(color).apply { typeface = face; textSize = size; textAlign = Paint.Align.CENTER }
        // Two wide letters still have to fit in the circle.
        val room = size * 2f
        val w = p.measureText(text)
        if (w > room) p.textSize = size * room / w
        drawText(text, mid, mid - (p.ascent() + p.descent()) / 2, p)
    }

    private fun person(a: Art.Person) = square(42f) { c ->
        val (fill, text) = memberColor(a.color)
        val f = fill.toArgb()
        when (a.freshness) {
            Freshness.FRESH -> { disc(c, 21f, 17f, f, paper, 2.5f); c.centered(a.initials, 21f, 14f, text.toArgb(), bold) }
            Freshness.AGING -> {
                // Mixed towards the paper, then the letters take whichever ink still reads.
                val pale = ColorUtils.blendARGB(f, paper, 0.45f)
                disc(c, 21f, 17f, pale, paper, 2.5f)
                val letters = if (ColorUtils.calculateContrast(BLACK, pale) >= ColorUtils.calculateContrast(WHITE, pale)) BLACK else WHITE
                c.centered(a.initials, 21f, 14f, letters, bold)
            }
            // Hollow, so it can't be mistaken for someone who is there now, in any light or colour.
            Freshness.OLD -> {
                disc(c, 21f, 17f, paper, paper, 1.5f)
                c.drawCircle(21f, 21f, 15.5f, paint(ColorUtils.blendARGB(f, soft, 0.35f), 2.5f))
                c.centered(a.initials, 21f, 13f, soft, bold)
            }
        }
    }

    private fun label(a: Art.Label): Bitmap {
        fun face(size: Float, color: Int, t: Typeface) = paint(color).apply { typeface = t; textSize = size * textScale; textAlign = Paint.Align.CENTER }
        val name = face(13f, ink, semi)
        val age = face(12f, soft, semi)
        val w = max(name.measureText(a.name), a.age?.let { age.measureText(it) } ?: 0f) + 8
        val nameLine = 17f * textScale
        val h = nameLine + (if (a.age != null) 15f * textScale else 0f) + 3
        val b = bitmap(w, h)
        val c = Canvas(b).apply { scale(dp, dp) }
        fun put(text: String, y: Float, p: Paint) {
            c.drawText(text, w / 2, y, Paint(p).apply { style = Paint.Style.STROKE; strokeWidth = 3.5f; strokeJoin = Paint.Join.ROUND; color = paper })
            c.drawText(text, w / 2, y, p)
        }
        put(a.name, 13.5f * textScale, name)
        if (a.age != null) put(a.age, nameLine + 11.5f * textScale, age)
        return b
    }

    private fun heading() = square(64f) { c ->
        // A wedge pointing up. The map turns it.
        val p = Path().apply { moveTo(32f, 30f); lineTo(20f, 7f); quadTo(32f, 1f, 44f, 7f); close() }
        c.drawPath(p, paint(ColorUtils.setAlphaComponent(accent, 110)))
    }

    private fun spot(kind: PlaceKind) = square(36f) { c ->
        val warn = kind == PlaceKind.WARNING
        val edge = if (warn) caution else soft
        val box = RectF(4f, 4f, 32f, 32f)
        c.drawRoundRect(box, 8f, 8f, paint(paper))
        c.drawRoundRect(box, 8f, 8f, paint(edge, 1.5f))
        val line = paint(if (warn) caution else ink, 2f)
        val solid = paint(if (warn) caution else ink)
        when (kind) {
            PlaceKind.MEET -> {
                c.drawLine(13f, 10f, 13f, 27f, line)
                c.drawPath(Path().apply { moveTo(13f, 10f); lineTo(25f, 14f); lineTo(13f, 18.5f); close() }, solid)
            }
            PlaceKind.WARNING -> {
                c.drawPath(Path().apply { moveTo(18f, 9.5f); lineTo(27f, 25.5f); lineTo(9f, 25.5f); close() }, line)
                c.drawLine(18f, 15.5f, 18f, 19.5f, line)
                c.drawCircle(18f, 22.7f, 1.2f, solid)
            }
            PlaceKind.CAMP -> {
                c.drawPath(Path().apply { moveTo(18f, 10f); lineTo(27.5f, 26f); lineTo(8.5f, 26f); close() }, line)
                c.drawPath(Path().apply { moveTo(18f, 18f); lineTo(22f, 26f); lineTo(14f, 26f); close() }, solid)
            }
            PlaceKind.NOTE -> {
                c.drawLine(11f, 13f, 25f, 13f, line)
                c.drawLine(11f, 18f, 25f, 18f, line)
                c.drawLine(11f, 23f, 19f, 23f, line)
            }
        }
    }

    companion object {
        const val SOS_RED = 0xFFC4291D.toInt()
        private const val BLACK = 0xFF151C1F.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
    }
}
