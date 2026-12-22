package com.michael.roam.map

import com.michael.roam.model.GeoPoint
import java.util.Locale

/** Just enough GeoJSON for the map's layers. Names come from other people's radios, so text is always escaped. */
internal class GeoJson {
    private val features = ArrayList<String>()

    fun point(p: GeoPoint, vararg props: Pair<String, Any>) = add("Point", pos(p), props)
    fun line(ps: List<GeoPoint>, vararg props: Pair<String, Any>) = add("LineString", ps.joinToString(",", "[", "]") { pos(it) }, props)
    fun polygon(ring: List<GeoPoint>, vararg props: Pair<String, Any>) = add("Polygon", ring.joinToString(",", "[[", "]]") { pos(it) }, props)

    override fun toString() = features.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}")

    private fun add(type: String, coords: String, props: Array<out Pair<String, Any>>) {
        val p = props.joinToString(",") { (k, v) -> quote(k) + ":" + if (v is Number || v is Boolean) v.toString() else quote(v.toString()) }
        features += """{"type":"Feature","geometry":{"type":"$type","coordinates":$coords},"properties":{$p}}"""
    }

    private fun pos(p: GeoPoint) = String.format(Locale.ROOT, "[%.7f,%.7f]", p.lon, p.lat)
}

internal fun quote(s: String) = buildString {
    append('"')
    s.forEachIndexed { i, c ->
        when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c < ' ' || c == '\u2028' || c == '\u2029' -> append(escaped(c))
            // Half of an emoji on its own isn't valid text and would make the whole layer fail.
            c.isHighSurrogate() && s.getOrNull(i + 1)?.isLowSurrogate() != true -> append('?')
            c.isLowSurrogate() && s.getOrNull(i - 1)?.isHighSurrogate() != true -> append('?')
            else -> append(c)
        }
    }
    append('"')
}

private fun escaped(c: Char) = "\\u" + c.code.toString(16).padStart(4, '0')
