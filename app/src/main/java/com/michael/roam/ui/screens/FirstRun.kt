package com.michael.roam.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.LinkState
import com.michael.roam.ui.fitBytes
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.MemberPalette
import kotlin.random.Random

@Composable
fun NameStep(api: RoamApi) {
    var name by rememberSaveable { mutableStateOf("") }
    val practice = LocalPractice.current.start
    // Random, so a group that sets up together doesn't end up all one color. The last two are dull, so they're only given by choice.
    val go = { if (name.isNotBlank()) api.setProfile(name.trim(), Random.nextInt(MemberPalette.size - 2)) }
    Page("What's your name?", null, bottom = {
        MainButton("Continue", enabled = name.isNotBlank(), onClick = go)
        practice?.let { TextAction("Try it with a pretend group first", Modifier.align(Alignment.CenterHorizontally), onClick = it) }
    }) {
        Body("Your group sees it on the map and next to your messages.")
        Entry(name, { name = fitBytes(it, MAX_PERSON_NAME_BYTES) }, "Name", go)
    }
}

@Composable
private fun Entry(value: String, onChange: (String) -> Unit, label: String, onDone: () -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        shape = MaterialTheme.shapes.medium, textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 16.dp),
    )
}

private enum class Way { JOIN, CREATE }

/** [onDone] comes before the group appears, so the radio step can follow it. */
@Composable
fun GroupStep(api: RoamApi, onDone: () -> Unit) {
    var way by rememberSaveable { mutableStateOf<Way?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    val back = { way = null }
    BackHandler(enabled = way != null, onBack = back)
    when (way) {
        null -> Page("Your group", null, bottom = {
            MainButton("Join a group") { way = Way.JOIN }
            Spacer(Modifier.height(8.dp))
            QuietButton("Start a new group") { way = Way.CREATE }
        }) {
            Body("ROAM connects one group of people. Only people with the group's invite can read its messages or see where everyone is.")
            Body("If someone already started your group, ask them for its invite.", Modifier.padding(top = 8.dp))
        }
        Way.JOIN -> Page("Join a group", back) {
            Body("In ROAM, the invite is on the Group screen of anyone who's in it.")
            Spacer(Modifier.height(12.dp))
            JoinOptions(api, onDone)
        }
        Way.CREATE -> {
            val go = { if (name.isNotBlank()) { onDone(); api.createCrew(name.trim()) } }
            Page("Start a group", back, bottom = { MainButton("Start group", enabled = name.isNotBlank(), onClick = go) }) {
                Body("Pick a name people will recognize. You can invite them next.")
                Entry(name, { name = fitBytes(it, 40) }, "Group name", go)
            }
        }
    }
}

@Composable
fun RadioStep(api: RoamApi, onDone: () -> Unit) {
    val radio by api.radio.collectAsStateWithLifecycle()
    val ready = radio.state == LinkState.READY && radio.crewChannelActive && !radio.regionNeeded
    Page("Connect your radio", null, bottom = {
        if (ready) MainButton("Open the map", onClick = onDone) else QuietButton("Set up later", onClick = onDone)
    }) { RadioSteps(api, radio, full = false) }
}
