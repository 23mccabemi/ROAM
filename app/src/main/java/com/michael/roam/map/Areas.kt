package com.michael.roam.map

import com.michael.roam.model.BaseMap
import kotlin.math.ceil

// The rules for saving map areas. No Android types, covered by AreasTest.

/** [streetsZ] and [photoZ] are the deepest tile level saved for the vector map and for the two USGS maps. */
enum class Detail(val title: String, val streetsZ: Int, val photoZ: Int) {
    LOW("Overview", 11, 13),
    MEDIUM("Roads and trails", 13, 15),
    HIGH("Full detail", 14, 16),
}

internal fun BaseMap.deepest(d: Detail) = if (this == BaseMap.STREETS) d.streetsZ else d.photoZ

/** MapLibre asks for 256 px tiles one level deeper than the zoom of the map. */
internal fun BaseMap.regionZoom(d: Detail): Double = (if (this == BaseMap.STREETS) d.streetsZ else d.photoZ - 1).toDouble()

class Limits(val tiles: Int, val megabytes: Int)

/**
 * Streets: OpenFreeMap's terms allow at most 3,000 tiles and 50 MB per saved area. USGS sets no
 * limit, so that one is ours: enough for about 20 by 20 miles in full detail.
 */
internal fun BaseMap.limits() = if (this == BaseMap.STREETS) Limits(3_000, 50) else Limits(6_000, 250)

/** Rough averages per tile. The saved size is shown afterwards, so these only need to be close. */
private fun BaseMap.kilobytes(z: Int): Int = when (this) {
    BaseMap.STREETS -> if (z >= 14) 45 else if (z == 13) 60 else 90
    BaseMap.TOPO -> 28
    BaseMap.SATELLITE -> 22
}

/** Letter shapes for the street names, saved with each area. */
private const val STREETS_EXTRA_KB = 4_000

data class Estimate(val tiles: Long, val megabytes: Int, val fits: Boolean)

internal fun estimate(box: Bounds, map: BaseMap, d: Detail): Estimate {
    // MapLibre saves from zoom 0, which for 256 px tiles is level 1.
    val first = if (map == BaseMap.STREETS) 0 else 1
    var tiles = 0L
    var kb = if (map == BaseMap.STREETS) STREETS_EXTRA_KB.toLong() else 0L
    for (z in first..map.deepest(d)) {
        val n = tileCount(box, z)
        tiles += n
        kb += n * map.kilobytes(z)
    }
    val mb = ceil(kb / 1000.0).toInt().coerceAtLeast(1)
    val limits = map.limits()
    return Estimate(tiles, mb, tiles <= limits.tiles && mb <= limits.megabytes)
}

internal fun megabytes(bytes: Long): String = if (bytes < 950_000) "under 1 MB" else "${ceil(bytes / 1_000_000.0).toInt()} MB"

enum class AreaState {
    SAVING,
    /** Not all there and not being downloaded. */
    STOPPED,
    SAVED,
    /** Reached the size the map service allows. What was saved still works. */
    TOO_BIG,
}

data class Area(
    val id: Long,
    val name: String,
    val map: BaseMap,
    val createdMs: Long,
    val state: AreaState,
    /** 0..1, null while the total isn't known. */
    val progress: Float? = null,
    val bytes: Long = 0,
    val problem: String? = null,
)

/** What a report from the downloader means. */
internal fun judge(map: BaseMap, done: Long, needed: Long, exact: Boolean, tiles: Long, bytes: Long): AreaState = when {
    // A missing style file counts as "all zero parts saved", so an area without tiles is never called saved.
    exact && done >= needed && tiles > 0 -> AreaState.SAVED
    done >= needed && tiles == 0L -> AreaState.STOPPED
    bytes > map.limits().megabytes * 1_000_000L -> AreaState.TOO_BIG
    else -> AreaState.SAVING
}

internal fun nextName(taken: List<String>): String = generateSequence(1) { it + 1 }.map { "Area $it" }.first { it !in taken }

/** Drops the caching words that would stop a saved tile from being shown without signal. */
internal fun usableOffline(cacheControl: String?): String? = cacheControl?.split(',')?.map { it.trim() }
    ?.filterNot { it.equals("must-revalidate", true) || it.equals("no-cache", true) || it.equals("no-store", true) }
    ?.joinToString(", ")?.ifEmpty { null }
