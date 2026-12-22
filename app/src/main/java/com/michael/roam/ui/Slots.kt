package com.michael.roam.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.michael.roam.map.MapCamera
import com.michael.roam.map.OfflineMapsScreen
import com.michael.roam.map.RoamMap
import com.michael.roam.map.rememberMapCamera
import com.michael.roam.model.BaseMap
import com.michael.roam.model.CrewSos
import com.michael.roam.model.GeoPoint
import com.michael.roam.model.Me
import com.michael.roam.model.Member
import com.michael.roam.model.NodeNum
import com.michael.roam.model.Place
import com.michael.roam.model.ReachCell
import com.michael.roam.update.UpdateBanner
import com.michael.roam.update.UpdateSection
import com.michael.roam.model.ThreadId
import kotlinx.coroutines.flow.Flow

/** What the screens need from the map's camera. */
interface MapControl {
    var following: Boolean
    val center: GeoPoint?
    fun goTo(point: GeoPoint, zoom: Double = 15.0)
    fun fit(points: List<GeoPoint>)
}

data class MapScene(
    val control: MapControl,
    val me: Me,
    val members: List<Member>,
    val places: List<Place>,
    val sos: List<CrewSos>,
    /** People with private messages I haven't read. */
    val unread: Set<NodeNum>,
    val selected: NodeNum?,
    val sent: Flow<ThreadId>,
    val baseMap: BaseMap,
    val dark: Boolean,
    val onTapMember: (NodeNum) -> Unit,
    val onTapPlace: (Long) -> Unit,
    val onTapEmpty: () -> Unit,
    val onTapMe: () -> Unit,
    val onLongPress: (GeoPoint) -> Unit,
    val contentPadding: PaddingValues,
    val reach: List<ReachCell> = emptyList(),
)

/** The parts that other packages own. Screenshot tests swap them, because the map is native code. */
class Slots(
    val control: @Composable () -> MapControl,
    val map: @Composable (MapScene, Modifier) -> Unit,
    val offlineMaps: @Composable (BaseMap, Me, () -> Unit) -> Unit,
    val updateSection: @Composable (Boolean, (Boolean) -> Unit) -> Unit,
    val updateBanner: @Composable (Modifier) -> Unit,
)

private class CameraControl(val camera: MapCamera) : MapControl {
    override var following: Boolean
        get() = camera.following
        set(value) { camera.following = value }
    override val center get() = camera.center
    override fun goTo(point: GeoPoint, zoom: Double) = camera.goTo(point, zoom)
    override fun fit(points: List<GeoPoint>) = camera.fit(points)
}

val RealSlots = Slots(
    control = {
        val camera = rememberMapCamera()
        remember(camera) { CameraControl(camera) }
    },
    map = { s, modifier ->
        RoamMap(
            modifier = modifier,
            me = s.me,
            members = s.members,
            places = s.places,
            sos = s.sos,
            unread = s.unread,
            selected = s.selected,
            reach = s.reach,
            sent = s.sent,
            baseMap = s.baseMap,
            dark = s.dark,
            camera = (s.control as CameraControl).camera,
            onTapMember = s.onTapMember,
            onTapPlace = s.onTapPlace,
            onTapEmpty = s.onTapEmpty,
            onTapMe = s.onTapMe,
            onLongPress = s.onLongPress,
            contentPadding = s.contentPadding,
        )
    },
    offlineMaps = { baseMap, me, back -> OfflineMapsScreen(baseMap = baseMap, me = me, onBack = back) },
    updateSection = { auto, onAuto -> UpdateSection(auto = auto, onAuto = onAuto) },
    updateBanner = { modifier -> UpdateBanner(modifier = modifier) },
)
