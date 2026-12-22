package com.michael.roam.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.ui.fitBytes
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.MemberPalette

const val MAX_PERSON_NAME_BYTES = 24
private const val MAX_STATUS_BYTES = 60
private val Presets = listOf("At camp", "Heading back", "Need a hand", "On my way", "Taking a break")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun YouScreen(api: RoamApi, onBack: () -> Unit) {
    val me by api.me.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    var status by rememberSaveable { mutableStateOf(me.status) }
    var name by rememberSaveable { mutableStateOf(me.name) }

    Page("You", onBack) {
        Section("Status")
        Small("Shown next to your name. Everyone in the group sees it.")
        FlowRow(
            Modifier.padding(horizontal = Gutter, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Presets.forEach { p ->
                val on = me.status == p
                Choice(p, selected = on) {
                    // Tapping the current one clears it.
                    status = if (on) "" else p
                    api.setStatus(status)
                    focus.clearFocus()
                }
            }
        }
        SaveField(status, { status = fitBytes(it, MAX_STATUS_BYTES) }, "Or write your own", changed = status.trim() != me.status, "Save status") {
            api.setStatus(status.trim())
            focus.clearFocus()
        }

        Section("Location")
        SwitchLine("Share my location", if (me.sharing) "Your group can see where you are." else "Only an SOS sends your position.", me.sharing) { api.setSharing(it) }

        Section("Name")
        SaveField(name, { name = fitBytes(it, MAX_PERSON_NAME_BYTES) }, "Name", changed = name.isNotBlank() && name.trim() != me.name, "Save name") {
            api.setProfile(name.trim(), me.color)
            focus.clearFocus()
        }

        Section("Color on the map")
        ColorPicker(me.color) { api.setProfile(me.name, it) }
    }
}

@Composable
private fun SaveField(value: String, onChange: (String) -> Unit, label: String, changed: Boolean, action: String, onSave: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp)) {
        OutlinedTextField(
            value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
            shape = MaterialTheme.shapes.medium, textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )
        if (changed) QuietButton(action, Modifier.padding(top = 8.dp), onClick = onSave)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorPicker(current: Int, onPick: (Int) -> Unit) {
    val chosen = Math.floorMod(current, MemberPalette.size)
    FlowRow(Modifier.padding(horizontal = Gutter - 6.dp, vertical = 4.dp).selectableGroup()) {
        MemberPalette.forEachIndexed { i, (fill, ink) ->
            Box(
                Modifier.size(56.dp).selectable(selected = i == chosen, role = Role.RadioButton, onClick = { onPick(i) }).semantics { contentDescription = "Color ${i + 1}" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(fill).then(if (i == chosen) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) { if (i == chosen) Icon(Icons.Outlined.Check, contentDescription = null, tint = ink) }
            }
        }
    }
}
