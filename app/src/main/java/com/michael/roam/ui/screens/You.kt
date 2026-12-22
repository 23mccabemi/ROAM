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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.Member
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

    val members by api.members.collectAsStateWithLifecycle()
    Page("My profile", onBack) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(name.ifBlank { me.name }, me.color, 96.dp)
        }
        SaveField(name, { name = fitBytes(it, MAX_PERSON_NAME_BYTES) }, "Name", changed = name.isNotBlank() && name.trim() != me.name, "Save name") {
            api.setProfile(name.trim(), me.color)
            focus.clearFocus()
        }

        Section("My color")
        ColorPicker(me.color, members) { api.setProfile(me.name, it) }

        Section("Status")
        FlowRow(
            Modifier.padding(horizontal = Gutter, vertical = 4.dp),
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
        SaveField(status, { status = fitBytes(it, MAX_STATUS_BYTES) }, "Write your own", changed = status.trim() != me.status, "Save status") {
            api.setStatus(status.trim())
            focus.clearFocus()
        }

        CardGroup {
            SwitchLine("Share my location", if (me.sharing) "Your group can see you" else "Only an SOS sends where you are", me.sharing) { api.setSharing(it) }
        }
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
private fun ColorPicker(current: Int, members: List<Member>, onPick: (Int) -> Unit) {
    val chosen = Math.floorMod(current, MemberPalette.size)
    val taken = members.groupBy { Math.floorMod(it.color, MemberPalette.size) }
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp).selectableGroup(), maxItemsInEachRow = 6, horizontalArrangement = Arrangement.SpaceBetween) {
        MemberPalette.forEachIndexed { i, fill ->
            val who = taken[i]?.joinToString(", ") { it.name }
            Box(
                Modifier.size(56.dp).selectable(selected = i == chosen, role = Role.RadioButton, onClick = { onPick(i) })
                    .semantics { contentDescription = "Color ${i + 1}" + if (who != null) ", also used by $who" else "" },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(if (i == chosen) 48.dp else 40.dp).then(if (i == chosen) Modifier.border(2.5.dp, fill, CircleShape).padding(5.dp) else Modifier).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
                    if (i == chosen) Icon(Icons.Outlined.Check, contentDescription = null, tint = Color.White)
                    // The initial of whoever has it already, so two people don't end up alike by accident.
                    else if (who != null) Text(who.take(1).uppercase(), style = MaterialTheme.typography.titleSmall, color = Color.White)
                }
            }
        }
    }
    val clash = taken[chosen]
    if (clash != null) Small("${clash.first().name} has this color too.")
}
