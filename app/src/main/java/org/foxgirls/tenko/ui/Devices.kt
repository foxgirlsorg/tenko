package org.foxgirls.tenko.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.foxgirls.tenko.engine.Command
import org.foxgirls.tenko.engine.Connect
import org.foxgirls.tenko.engine.Playback
import org.foxgirls.tenko.engine.positionNow
import kotlinx.coroutines.delay

val REMOTE_HEIGHT = 62.dp

/** Whether there is anything to show in [RemoteBar]. */
@Composable
fun remoteShown(): Boolean {
  val s by Connect.state.collectAsStateWithLifecycle()
  val p by Playback.state.collectAsStateWithLifecycle()
  return Connect.remote(s, p) != null || s.snapshot.session?.isHost == false || (s.snapshot.session == null && s.snapshot.invites.isNotEmpty())
}

/** The other device or the session that is listened to, with its controls, or an invitation. */
@Composable
fun RemoteBar(modifier: Modifier = Modifier) {
  val s by Connect.state.collectAsStateWithLifecycle()
  val p by Playback.state.collectAsStateWithLifecycle()
  val remote = Connect.remote(s, p)
  val guest = s.snapshot.session?.takeUnless { it.isHost }
  val invite = s.snapshot.invites.firstOrNull().takeIf { s.snapshot.session == null }
  val state = remote?.state ?: guest?.state
  var at by remember { mutableDoubleStateOf(0.0) }
  LaunchedEffect(state, s.receivedAt) {
    while (state != null) {
      at = positionNow(state, remote?.age ?: guest?.age ?: 0, s.receivedAt, SystemClock.elapsedRealtime())
      delay(1000)
    }
  }
  val title = when {
    remote != null || guest != null -> state?.title?.ifEmpty { null } ?: "Nothing is playing"
    invite != null -> "${invite.host} invited you"
    else -> return
  }
  val where = when {
    remote != null -> "Playing on ${remote.name} · ${time(at)}"
    guest != null -> "In ${guest.host}'s session · ${time(at)}"
    else -> "Listen together"
  }
  Row(modifier.fillMaxWidth().height(REMOTE_HEIGHT).padding(horizontal = 10.dp).background(c.popover, RoundedCornerShape(14.dp)).press(label = "Devices") { Ui.devices = true }.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(title, style = T.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(where, style = T.small, color = c.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val target = remote?.id ?: "session"
    if (invite != null && remote == null && guest == null) Button("Join", kind = Tone.PRIMARY) { Connect.session("join", "code" to invite.code) }
    else if (state != null && (remote != null || guest?.guestControl == true)) {
      SolidButton(Solid.previous, "Previous", size = 20.dp, box = 44.dp) { Connect.send(target, Command("prev")) }
      PlayButton(state.playing, false, 48.dp, false) { Connect.send(target, Command(if (state.playing) "pause" else "play")) }
      SolidButton(Solid.next, "Next", size = 20.dp, box = 44.dp) { Connect.send(target, Command("next")) }
    }
  }
}

private fun time(seconds: Double) = seconds.toInt().let { "%d:%02d".format(it / 60, it % 60) }

/** Where to play, and who listens along. */
@Composable
fun DevicesSheet() = Sheet({ Ui.devices = false }, "Connect") { close ->
  val s by Connect.state.collectAsStateWithLifecycle()
  val p by Playback.state.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val remote = Connect.remote(s, p)
  val session = s.snapshot.session
  val active = remote?.id ?: Connect.deviceId.takeIf { p.playing }
  val guest = session?.isHost == false
  if (!s.online) Text("This server cannot be reached for Connect.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = c.soft)
  for (d in s.snapshot.devices.sortedByDescending { it.id == Connect.deviceId }) {
    val here = d.id == Connect.deviceId
    Line(if (here) "This phone" else d.name, hint = d.state?.takeIf { it.songId.isNotEmpty() }?.let { "${it.title} · ${it.artist}" }, chosen = d.id == active, enabled = !guest) { close { Connect.transfer(d.id) } }
  }
  Line("Cast to a speaker or TV", icon = I.cast, hint = if (p.casting) "On" else null) { close { castDialog(context, p.casting) } }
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
