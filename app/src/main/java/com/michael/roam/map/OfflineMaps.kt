package com.michael.roam.map

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.michael.roam.model.BaseMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition

internal fun online(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val c = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
    return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

/**
 * Saved map areas. Lives as long as the app, so a download goes on when its screen is closed.
 * Main thread only: MapLibre calls back there too.
 */
internal object OfflineMaps {
    private val list = MutableStateFlow<List<Area>?>(null)
    /** Newest first. Null until loaded. */
    val areas: StateFlow<List<Area>?> = list

    private val trouble = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = trouble

    /** Kept here on purpose: a region that's garbage collected stops reporting. */
    private val regions = HashMap<Long, OfflineRegion>()
    private var loading = false

    private class Notes(val name: String, val map: BaseMap, val created: Long, val saved: Boolean, val tooBig: Boolean, val bytes: Long) {
        fun bytes(): ByteArray = JSONObject()
            .put("name", name).put("map", map.name).put("created", created).put("saved", saved).put("tooBig", tooBig).put("bytes", bytes)
            .toString().toByteArray()
    }

    private fun read(raw: ByteArray): Notes = try {
        val o = JSONObject(String(raw))
        Notes(
            o.optString("name", "Saved area"), BaseMap.entries.find { it.name == o.optString("map") } ?: BaseMap.TOPO,
            o.optLong("created"), o.optBoolean("saved"), o.optBoolean("tooBig"), o.optLong("bytes"),
        )
    } catch (_: Exception) {
        Notes("Saved area", BaseMap.TOPO, 0, saved = false, tooBig = false, bytes = 0)
    }

    fun load(context: Context) {
        if (loading || list.value != null) return
        if (!MapSetup.start(context)) { list.value = emptyList(); trouble.value = "Maps can't be saved on this phone."; return }
        loading = true
        OfflineManager.getInstance(context).listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                loading = false
                val found = offlineRegions.orEmpty()
                found.forEach { regions[it.id] = it }
                // An area saved while the list was loading is already in it.
                val known = list.value.orEmpty()
                list.value = (known + found.filter { r -> known.none { it.id == r.id } }.map { r ->
                    val n = read(r.metadata)
                    val state = if (n.saved) AreaState.SAVED else if (n.tooBig) AreaState.TOO_BIG else AreaState.STOPPED
                    Area(r.id, n.name, n.map, n.created, state, bytes = n.bytes)
                }).sortedByDescending { it.createdMs }
                found.filter { !read(it.metadata).saved }.forEach { measure(it) }
            }
            override fun onError(error: String) {
                loading = false
                list.value = list.value.orEmpty()
                trouble.value = "The saved areas couldn't be read."
            }
        })
    }

    private fun measure(r: OfflineRegion) = r.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
        override fun onStatus(status: OfflineRegionStatus?) {
            if (status == null) return
            change(r.id) { if (it.state == AreaState.SAVING) it else it.copy(bytes = status.completedResourceSize, progress = share(status)) }
        }
        override fun onError(error: String?) = Unit
    })

    fun save(context: Context, name: String, map: BaseMap, box: Bounds, detail: Detail) {
        trouble.value = null
        if (!MapSetup.start(context)) { trouble.value = "Maps can't be saved on this phone."; return }
        val bounds = LatLngBounds.from(box.north, box.east, box.south, box.west)
        val definition = OfflineTilePyramidRegionDefinition(map.hostedStyle(), bounds, 0.0, map.regionZoom(detail), context.resources.displayMetrics.density)
        val notes = Notes(name, map, System.currentTimeMillis(), saved = false, tooBig = false, bytes = 0)
        OfflineManager.getInstance(context).createOfflineRegion(definition, notes.bytes(), object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                regions[offlineRegion.id] = offlineRegion
                list.update { listOf(Area(offlineRegion.id, name, map, notes.created, AreaState.SAVING)) + it.orEmpty() }
                begin(offlineRegion)
            }
            override fun onError(error: String) { trouble.value = "The area couldn't be saved. The phone's storage may be full." }
        })
    }

    fun resume(id: Long) {
        trouble.value = null
        val r = regions[id] ?: return
        change(id) { it.copy(state = AreaState.SAVING, problem = null) }
        begin(r)
    }

    fun stop(id: Long) {
        halt(id)
        change(id) { it.copy(state = AreaState.STOPPED, problem = null) }
    }

    fun delete(id: Long) {
        val r = regions[id] ?: return
        halt(id)
        val before = list.value.orEmpty().find { it.id == id }
        list.update { l -> l.orEmpty().filter { it.id != id } }
        r.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() { regions.remove(id) }
            override fun onError(error: String) {
                if (before != null) list.update { l -> (l.orEmpty() + before.copy(state = if (before.state == AreaState.SAVING) AreaState.STOPPED else before.state)).sortedByDescending { it.createdMs } }
                trouble.value = "${before?.name ?: "The area"} couldn't be deleted. Try again."
            }
        })
    }

    private fun halt(id: Long) {
        regions[id]?.let { it.setObserver(null); it.setDownloadState(OfflineRegion.STATE_INACTIVE) }
    }

    private fun begin(r: OfflineRegion) {
        val map = read(r.metadata).map
        r.setObserver(object : OfflineRegion.OfflineRegionObserver {
            private var over = false

            override fun onStatusChanged(status: OfflineRegionStatus) {
                // Reports already on their way still arrive after the end.
                if (over || list.value.orEmpty().none { it.id == r.id && it.state == AreaState.SAVING }) return
                val s = judge(map, status.completedResourceCount, status.requiredResourceCount, status.isRequiredResourceCountPrecise, status.completedTileCount, status.completedResourceSize)
                change(r.id) { it.copy(bytes = status.completedResourceSize, progress = share(status), problem = null) }
                if (s != AreaState.SAVING) end(s, status.completedResourceSize)
            }

            override fun onError(error: OfflineRegionError) {
                if (over) return
                // MapLibre keeps trying by itself, so this isn't the end of it.
                val text = when (error.reason) {
                    OfflineRegionError.REASON_CONNECTION -> "Waiting for internet"
                    OfflineRegionError.REASON_NOT_FOUND -> return
                    else -> "The map service isn't answering. Still trying."
                }
                change(r.id) { it.copy(problem = text) }
            }

            override fun mapboxTileCountLimitExceeded(limit: Long) = end(AreaState.STOPPED, 0)

            private fun end(s: AreaState, bytes: Long) {
                if (over) return
                over = true
                halt(r.id)
                change(r.id) { it.copy(state = s, problem = if (s == AreaState.STOPPED) "The map service didn't send this area. Try again later." else null) }
                if (s == AreaState.STOPPED) return
                val n = read(r.metadata)
                val notes = Notes(n.name, n.map, n.created, s == AreaState.SAVED, s == AreaState.TOO_BIG, bytes)
                r.updateMetadata(notes.bytes(), object : OfflineRegion.OfflineRegionUpdateMetadataCallback {
                    override fun onUpdate(metadata: ByteArray) = Unit
                    override fun onError(error: String) = Unit
                })
            }
        })
        r.setDownloadState(OfflineRegion.STATE_ACTIVE)
    }

    private fun share(s: OfflineRegionStatus): Float? =
        if (!s.isRequiredResourceCountPrecise || s.requiredResourceCount <= 0) null
        else (s.completedResourceCount.toFloat() / s.requiredResourceCount).coerceIn(0f, 1f)

    private fun change(id: Long, f: (Area) -> Area) = list.update { l -> l?.map { if (it.id == id) f(it) else it } }
}
