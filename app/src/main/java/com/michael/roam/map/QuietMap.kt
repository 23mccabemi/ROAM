package com.michael.roam.map

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

/** A made-up neighbourhood in the street map's colours, for pictures of the bubbles where MapLibre can't run. */
internal fun quietMap(c: Canvas, w: Float, h: Float, dark: Boolean) {
    val ink = ink(dark)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    fun color(hex: String) = Color.parseColor(hex)
    c.drawColor(color(ink.ground))

    fill.color = color(ink.park)
    c.drawPath(Path().apply { moveTo(w * 0.60f, h * 0.06f); lineTo(w * 1.1f, h * 0.12f); lineTo(w * 1.1f, h * 0.36f); lineTo(w * 0.66f, h * 0.30f); close() }, fill)
    fill.color = color(ink.water)
    c.drawPath(Path().apply {
        moveTo(-10f, h * 0.70f); cubicTo(w * 0.18f, h * 0.70f, w * 0.12f, h * 0.84f, w * 0.34f, h * 0.88f); cubicTo(w * 0.5f, h * 0.91f, w * 0.5f, h * 0.97f, w * 0.56f, h + 10)
        lineTo(-10f, h + 10); close()
    }, fill)

    // Blocks of buildings between the side streets.
    fill.color = color(ink.building)
    c.save()
    c.rotate(-14f, w / 2, h / 2)
    for (row in 0..9) for (col in 0..6) {
        val x = w * (col * 0.2f - 0.15f)
        val y = h * (row * 0.11f - 0.02f)
        if ((row * 7 + col * 3) % 4 == 0 || (col >= 4 && row <= 3) || (row >= 7 && col <= 3)) continue
        val s = 10f + (row * 5 + col * 7) % 9
        c.drawRect(x + 10, y + 10, x + 10 + s * 1.6f, y + 10 + s, fill)
        c.drawRect(x + 14 + s * 1.6f, y + 12, x + 20 + s * 2.2f, y + 8 + s, fill)
        c.drawRect(x + 12, y + 18 + s, x + 14 + s, y + 28 + s, fill)
    }
    c.restore()

    fun road(width: Float, edge: String, middle: String, path: Path) {
        line.color = color(edge); line.strokeWidth = width + 2; c.drawPath(path, line)
        line.color = color(middle); line.strokeWidth = width; c.drawPath(path, line)
    }
    c.save()
    c.rotate(-14f, w / 2, h / 2)
    val grid = Path()
    for (col in -1..6) { grid.moveTo(w * (col * 0.2f - 0.15f), -h * 0.1f); grid.lineTo(w * (col * 0.2f - 0.15f), h * (if (col < 3) 0.72f else 1.2f)) }
    for (row in 0..9 step 2) { grid.moveTo(-w * 0.3f, h * (row * 0.11f - 0.02f)); grid.lineTo(w * (if (row < 4) 0.65f else 1.3f), h * (row * 0.11f - 0.02f)) }
    road(4f, ink.edge, ink.road, grid)
    c.restore()
    road(9f, ink.bigEdge, ink.big, Path().apply { moveTo(w * 0.52f, -10f); cubicTo(w * 0.62f, h * 0.3f, w * 0.40f, h * 0.55f, w * 0.72f, h + 10) })
    road(7f, ink.bigEdge, ink.big, Path().apply { moveTo(-10f, h * 0.46f); cubicTo(w * 0.3f, h * 0.42f, w * 0.6f, h * 0.52f, w + 10, h * 0.44f) })
}
