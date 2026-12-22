package com.michael.roam.map

import android.graphics.Canvas
import android.graphics.Paint
import com.michael.roam.model.Reach
import com.michael.roam.model.ReachCell

/** Contact is filled, lost contact is an open ring, so the two differ without their colours too. */
const val RANGE_GOOD = 0xFF3FB67F.toInt()
const val RANGE_MIXED = 0xFFE0A030.toInt()
const val RANGE_NONE = 0xFF9A7BD0.toInt()

/** The range log on the map, under the bubbles. Lengths are in dp. */
internal class RangeDots(cells: List<ReachCell>) {
    private val kinds = Array(cells.size) { cells[it].reach }
    private val lat = cells.firstOrNull()?.point?.lat ?: 0.0
    private val geo = DoubleArray(cells.size * 2) { val p = cells[it / 2].point; if (it % 2 == 0) p.lat else p.lon }
    private val at = DoubleArray(cells.size * 2)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f }

    fun draw(c: Canvas, p: Projector, width: Float, height: Float) {
        // Further out it would only be a smear.
        if (kinds.isEmpty() || p.zoom < 11) return
        p.project(geo, at)
        val r = (9 * dpPerMeter(lat, p.zoom)).toFloat().coerceIn(3f, 14f)
        for (i in kinds.indices) {
            val x = at[2 * i].toFloat()
            val y = at[2 * i + 1].toFloat()
            if (x < -r || y < -r || x > width + r || y > height + r) continue
            when (kinds[i]) {
                Reach.GOOD -> { fill.color = seeThrough(RANGE_GOOD); c.drawCircle(x, y, r, fill) }
                Reach.MIXED -> { fill.color = seeThrough(RANGE_MIXED); c.drawCircle(x, y, r, fill) }
                Reach.NONE -> { line.color = RANGE_NONE; c.drawCircle(x, y, r - 0.9f, line) }
            }
        }
    }

    private fun seeThrough(color: Int) = (color and 0xFFFFFF) or (0xB0 shl 24)
}
