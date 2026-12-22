package com.michael.roam.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.michael.roam.engine.RoamApi
import com.michael.roam.model.GROUP
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.LocalRoamColors

@Composable
fun GroupScreen(api: RoamApi, open: (Route) -> Unit, onBack: () -> Unit, onLeave: () -> Unit) {
    val current by api.crew.collectAsStateWithLifecycle()
    val members by api.members.collectAsStateWithLifecycle()
    val threads by api.threads.collectAsStateWithLifecycle()
    val me by api.me.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var leaving by rememberSaveable { mutableStateOf(false) }
    val crew = current ?: return
    val practice = LocalPractice.current.on
    Page(crew.name.ifBlank { "Group" }, onBack) {
        if (practice) Small("This is a pretend group, so there's no invite. Your own group has a code here that others can scan.")
        else Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Scan to join", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            Qr(crew.inviteLink, Modifier.widthIn(max = 240.dp).fillMaxWidth())
        }
        if (!practice) MainButton("Share invite link", Modifier.padding(horizontal = Gutter, vertical = 8.dp)) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, crew.inviteLink)
            context.open(Intent.createChooser(send, "Invite to ${crew.name}"))
        }
        if (!practice) Small("Anyone with this invite can read messages and see locations. Only share it with people you trust.")

        CardGroup("${members.size + 1} people") {
            Line("${me.name} (you)", leading = { Avatar(me.name, me.color) }, onClick = { open(Route.You) })
            members.sortedBy { it.name.lowercase() }.forEach { m ->
                Line(m.name, detail = m.status.ifBlank { null }, leading = { Avatar(m.name, m.color) }, onClick = { open(Route.Person(m.node)) })
            }
        }
        CardGroup {
            SwitchLine("Mute group messages", "An SOS still comes through", threads.firstOrNull { it.id == GROUP }?.muted ?: false) { api.setMuted(GROUP, it) }
            if (members.isNotEmpty()) Line("Everyone OK?", detail = "Ask the whole group at once", onClick = { open(Route.CheckIn) })
            if (!practice) Line("Leave group", titleColor = LocalRoamColors.current.sosText, onClick = { leaving = true })
        }
    }
    if (leaving) Confirm(
        "Leave ${crew.name}?",
        "This deletes the group's messages, people and places from this phone and puts your radio's old channel back. You need a new invite to return.",
        "Leave", { leaving = false }, onLeave,
    )
}

/** Scan or paste. Used when joining the first time and after leaving. */
@Composable
fun JoinOptions(api: RoamApi, onJoined: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var link by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    fun tryJoin(text: String) {
        if (api.joinCrew(text.trim())) onJoined() else problem = "That isn't a group invite. Ask for the code or link from someone's Group screen."
    }
    val scan = rememberLauncherForActivityResult(ScanContract()) { result -> result.contents?.let { tryJoin(it) } }
    val camera = rememberAsk(Need.CAMERA) { ok ->
        if (ok) scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Point at the group's code").setBeepEnabled(false).setOrientationLocked(false))
    }
    Column(Modifier.padding(horizontal = Gutter)) {
        MainButton(if (camera.blocked) "Allow the camera in settings" else "Scan a code", onClick = camera.request)
    }
    Small("The camera is only used to read the code.", Modifier.padding(top = 4.dp))
    Section("Or use a link")
    OutlinedTextField(
        value = link, onValueChange = { link = it; problem = null },
        placeholder = { Text("Paste the invite here") }, singleLine = true, shape = MaterialTheme.shapes.medium,
        textStyle = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter),
    )
    problem?.let { Small(it, Modifier.padding(top = 4.dp)) }
    Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) {
        if (link.isBlank()) QuietButton("Paste") {
            val pasted = clipboard.getText()?.text.orEmpty()
            if (pasted.isBlank()) problem = "There's nothing to paste. Copy the invite first." else { link = pasted; problem = null }
        } else QuietButton("Join") { tryJoin(link) }
    }
}
