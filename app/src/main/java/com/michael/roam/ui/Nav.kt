package com.michael.roam.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import com.michael.roam.model.GeoPoint
import com.michael.roam.model.NodeNum
import com.michael.roam.model.ThreadId

/** A screen on top of the map. The map itself is always underneath, so it isn't a route. */
sealed interface Route {
    data object Messages : Route
    data class Chat(val id: ThreadId) : Route
    data class Person(val node: NodeNum) : Route
    data object You : Route
    data class Mark(val point: GeoPoint?) : Route
    data class PlaceInfo(val id: Long) : Route
    data object SosSend : Route
    data object MySos : Route
    data class SosFrom(val node: NodeNum) : Route
    data object Group : Route
    data object Radio : Route
    data object Settings : Route
    data object OfflineMaps : Route
    data object About : Route
    data object CheckIn : Route
    data object Apart : Route
    data object Range : Route

    fun encode(): String = when (this) {
        Messages -> "messages"
        is Chat -> "thread:$id"
        is Person -> "person:$node"
        You -> "you"
        is Mark -> if (point == null) "mark" else "mark:${point.lat},${point.lon}"
        is PlaceInfo -> "place:$id"
        SosSend -> "sosSend"
        MySos -> "mySos"
        is SosFrom -> "sos:$node"
        Group -> "group"
        Radio -> "radio"
        Settings -> "settings"
        OfflineMaps -> "offlineMaps"
        About -> "about"
        CheckIn -> "checkIn"
        Apart -> "apart"
        Range -> "range"
    }

    companion object {
        /** Also reads the "open" extra on notifications, which uses the same words. */
        fun decode(text: String): Route? {
            val value = text.substringAfter(':', "")
            return when (text.substringBefore(':')) {
                "messages" -> Messages
                "thread" -> value.toLongOrNull()?.let { Chat(it) }
                "person" -> value.toLongOrNull()?.let { Person(it) }
                "you" -> You
                "mark" -> {
                    val lat = value.substringBefore(',').toDoubleOrNull()
                    val lon = value.substringAfter(',', "").toDoubleOrNull()
                    Mark(if (lat != null && lon != null) GeoPoint(lat, lon) else null)
                }
                "place" -> value.toLongOrNull()?.let { PlaceInfo(it) }
                "sosSend" -> SosSend
                "mySos" -> MySos
                "sos" -> value.toLongOrNull()?.let { SosFrom(it) }
                "group" -> Group
                "radio" -> Radio
                "settings" -> Settings
                "offlineMaps" -> OfflineMaps
                "about" -> About
                "checkIn" -> CheckIn
                "apart" -> Apart
                "range" -> Range
                else -> null
            }
        }
    }
}

/** [key] keeps each visit's saved state apart, even two visits to the same person. */
data class Entry(val key: Int, val route: Route)

class BackStack(start: List<Entry> = emptyList()) {
    private val entries = mutableStateListOf<Entry>().apply { addAll(start) }
    private var nextKey = (start.maxOfOrNull { it.key } ?: 0) + 1

    val top: Entry? get() = entries.lastOrNull()
    val all: List<Entry> get() = entries

    fun open(route: Route) {
        if (top?.route == route) return
        entries.add(Entry(nextKey++, route))
    }

    /** Swaps the current screen, so Back skips the one that's finished. */
    fun replace(route: Route) {
        back()
        open(route)
    }

    fun back() {
        entries.removeLastOrNullCompat()
    }

    /** Back to the map. */
    fun home() = entries.clear()

    /** From a notification: Back goes to the map, not through whatever was open before. */
    fun jump(route: Route) {
        if (top?.route == route) return
        entries.clear()
        open(route)
    }

    fun drop(route: Route) {
        entries.removeAll { it.route == route }
    }

    // Not removeLast(): built against SDK 35 it resolves to a Java method old phones don't have.
    private fun MutableList<Entry>.removeLastOrNullCompat() {
        if (isNotEmpty()) removeAt(size - 1)
    }

    companion object {
        val Saver: Saver<BackStack, Any> = listSaver(
            save = { stack -> stack.all.map { "${it.key}|${it.route.encode()}" } },
            restore = { saved ->
                BackStack(saved.mapNotNull { s ->
                    Route.decode(s.substringAfter('|'))?.let { Entry(s.substringBefore('|').toInt(), it) }
                })
            },
        )
    }
}
