package com.michael.roam.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.MAX_PLACE_NAME_BYTES
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*

/** Hours, and the words for them. Null hours means it stays until someone removes it. */
private enum class Stay(val hours: Int?, val words: String) {
    HOURS(4, "4 hours"), DAY(24, "1 day"), WEEK(24 * 7, "1 week"), ALWAYS(null, "Until it's removed")
}

@Composable
fun MarkScreen(api: RoamApi, pressed: GeoPoint?, onBack: () -> Unit, onDone: (GeoPoint) -> Unit) {
    val me by api.me.collectAsStateWithLifecycle()
    val settings by api.settings.collectAsStateWithLifecycle()
    var kind by rememberSaveable { mutableStateOf(PlaceKind.MEET) }
    var name by rememberSaveable { mutableStateOf("") }
    var stay by rememberSaveable { mutableStateOf(Stay.DAY) }
    var usePressed by rememberSaveable { mutableStateOf(pressed != null) }
    val mine = me.fix
    val point = if (usePressed && pressed != null) pressed else mine?.point

    Page("Mark a place", onBack, bottom = {
        MainButton("Share with the group", enabled = point != null) {
            if (point != null) {
                api.addPlace(kind, name.trim().ifEmpty { placeKindName(kind) }, point, stay.hours)
                onDone(point)
            }
        }
    }) {
        OutlinedTextField(
            value = name, onValueChange = { name = fitBytes(it, MAX_PLACE_NAME_BYTES) },
            label = { Text("Name") }, placeholder = { Text(placeKindName(kind)) },
            singleLine = true, shape = MaterialTheme.shapes.medium, textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter),
        )
        Section("What it is")
        Options(PlaceKind.entries, kind, title = { placeKindName(it) }, onPick = { kind = it })
        Section("Where")
        val pressedWords = if (pressed != null) {
            val w = whereIs(mine, Fix(pressed, 0), settings.units)
            if (w == null) "The spot you pressed on the map" else if (w.close) "The spot you pressed, close by" else "The spot you pressed, ${w.distance} ${compassWord(w.bearing)}"
        } else null
        val mineWords = when {
            mine == null -> "Your phone hasn't found your position yet"
            mine.accuracyM != null -> "My location, within ${distance(mine.accuracyM.toDouble(), settings.units)}"
            else -> "My location"
        }
        if (pressedWords != null && mine != null) Options(listOf(true, false), usePressed, title = { if (it) pressedWords else mineWords }, onPick = { usePressed = it })
        else Line(pressedWords ?: mineWords, detail = if (point == null) "You can also press and hold on the map to choose a spot." else null)
        Section("How long it stays")
        Options(Stay.entries, stay, title = { it.words }, onPick = { stay = it })
    }
}

@Composable
fun PlaceScreen(api: RoamApi, id: Long, onBack: () -> Unit, showOnMap: (GeoPoint) -> Unit) {
    val places by api.places.collectAsStateWithLifecycle()
    val me by api.me.collectAsStateWithLifecycle()
    val settings by api.settings.collectAsStateWithLifecycle()
    val now = LocalNow.current
    var removing by rememberSaveable { mutableStateOf(false) }
    val p = places.firstOrNull { it.id == id }
    if (p == null) {
        Page("Place removed", onBack) { Body("This place has ended or someone removed it.") }
        return
    }
    val mine = me.node(api)
    Page(p.name.ifBlank { placeKindName(p.kind) }, onBack, bottom = { MainButton("Show on map") { showOnMap(p.point) } }) {
        val where = whereIs(me.fix, Fix(p.point, p.timeMs), settings.units)
        if (where != null) {
            if (where.close) Text("Close by", style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(horizontal = Gutter))
            else Text("${where.distance} ${compassWord(where.bearing)}", style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(horizontal = Gutter))
        }
        Section("Details")
        Line("Kind", value = placeKindName(p.kind))
        Line("Marked by", value = if (p.by == mine) "You" else p.byName)
        Line("Marked", value = age(p.timeMs, now))
        val ends = p.expiresMs
        Line("Stays", value = if (ends == null) "Until it's removed" else "${remaining(ends, now)} more")
        Hairline()
        Line("Remove place", onClick = { removing = true })
    }
    if (removing) Confirm("Remove this place?", if (p.by == mine) "It's removed for everyone in the group." else "It's removed from your map only. ${p.byName} can remove it for everyone.", "Remove", { removing = false }) {
        onBack()
        api.removePlace(id)
    }
}

@Composable
private fun Me.node(api: RoamApi): NodeNum? {
    val radio by api.radio.collectAsStateWithLifecycle()
    return radio.node
}
