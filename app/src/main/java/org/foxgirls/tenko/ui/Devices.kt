package org.foxgirls.tenko.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.foxgirls.tenko.engine.Connect
import org.foxgirls.tenko.engine.Invite
import org.foxgirls.tenko.engine.Playback

val INVITE_HEIGHT = 62.dp

/** An invitation to listen along, which needs a way in even while nothing is playing. */
@Composable
fun invited(): Invite? {
  val s by Connect.state.collectAsStateWithLifecycle()
  return s.snapshot.invites.firstOrNull().takeIf { s.snapshot.session == null }
}

@Composable
fun InviteCard(invite: Invite) {
  Row(Modifier.fillMaxWidth().height(INVITE_HEIGHT).padding(horizontal = 10.dp).background(c.popover, RoundedCornerShape(14.dp)).press(label = "Devices") { Ui.devices = true }.padding(start = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text("${invite.host} invited you", style = T.strong, maxLines = 1)
      Text("Listen together", style = T.small, color = c.primary, maxLines = 1)
    }
    Button("Join", kind = Tone.PRIMARY) { Connect.session("join", "code" to invite.code) }
  }
}

/** Where to play, and who listens along. */
@Composable
fun DevicesSheet() = Sheet({ Ui.devices = false }, "Connect") { close ->
  val s by Connect.state.collectAsStateWithLifecycle()
  val p by Playback.state.collectAsStateWithLifecycle()
  val remote = Connect.remote(s, p)
  val session = s.snapshot.session
  val active = remote?.id ?: Connect.deviceId.takeIf { p.playing }
  val guest = session?.isHost == false
  if (!s.online) Text("This server cannot be reached for Connect.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = c.soft)
  for (d in s.snapshot.devices.sortedByDescending { it.id == Connect.deviceId }) {
    val here = d.id == Connect.deviceId
    Line(if (here) "This phone" else d.name, hint = d.state?.takeIf { it.songId.isNotEmpty() }?.let { "${it.title} · ${it.artist}" }, chosen = d.id == active, enabled = !guest) { close { Connect.transfer(d.id) } }
    if (d.id == remote?.id) VolumeSlider(d)
  }
  if (!s.online) return@Sheet

  Heading("Listen together")
  for (i in s.snapshot.invites) Line("${i.host} invited you", hint = "Tap to join") { Connect.session("join", "code" to i.code) }
  if (session == null) {
    var code by remember { mutableStateOf("") }
    Line("Start a session") { Connect.session("create") }
    Entry(code, { code = it }, "Session code", "Join") { Connect.session("join", "code" to code) }
  } else {
    Text("Listening: ${session.members.joinToString()}", Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = c.soft)
    if (session.isHost) {
      val clipboard = LocalClipboardManager.current
      var user by remember { mutableStateOf("") }
      Line(session.code, hint = "Session code. Tap to copy") { clipboard.setText(AnnotatedString(session.code)) }
      Entry(user, { user = it }, "Username", "Invite") { Connect.session("invite", "username" to user); user = "" }
      Toggle("Guests can control playback", session.guestControl) { Connect.session("guestControl", "enabled" to it) }
    }
    Line(if (session.isHost) "End session" else "Leave session", danger = true) { Connect.session("leave") }
  }
}

@Composable
private fun Entry(value: String, onChange: (String) -> Unit, label: String, action: String, onDone: () -> Unit) =
  Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
    Field(value, onChange, label, Modifier.weight(1f), onAction = { if (value.isNotBlank()) onDone() })
    Button(action, kind = Tone.SECONDARY, enabled = value.isNotBlank(), onClick = onDone)
  }
