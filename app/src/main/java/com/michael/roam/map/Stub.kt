package com.michael.roam.map
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.michael.roam.model.*
class MapCamera { var following = false; val center: GeoPoint? = null; fun goTo(point: GeoPoint, zoom: Double = 15.0) {}; fun fit(points: List<GeoPoint>) {} }
@Composable fun rememberMapCamera() = remember { MapCamera() }
@Composable fun RoamMap(modifier: Modifier, me: Me, members: List<Member>, places: List<Place>, sos: List<CrewSos>, baseMap: BaseMap, dark: Boolean, camera: MapCamera, onTapMember: (NodeNum) -> Unit, onTapPlace: (Long) -> Unit, onLongPress: (GeoPoint) -> Unit, contentPadding: PaddingValues) { Box(modifier) }
@Composable fun OfflineMapsScreen(baseMap: BaseMap, me: Me, onBack: () -> Unit) {}
