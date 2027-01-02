package org.foxgirls.tenko.ui

import androidx.compose.runtime.collectAsState
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.foxgirls.tenko.BuildConfig
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Release
import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.Update
import org.foxgirls.tenko.data.UpdateStep
import org.foxgirls.tenko.data.count
import org.foxgirls.tenko.engine.Actions
import org.foxgirls.tenko.engine.Playback
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lets the panel slide away first, then does the rest. */
typealias Close = (then: () -> Unit) -> Unit

/** A panel from the bottom edge. It follows the finger down. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onClose: () -> Unit, title: String? = null, scroll: Boolean = true, content: @Composable ColumnScope.(Close) -> Unit) {
  val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val scope = rememberCoroutineScope()
  val close: Close = { then -> scope.launch { state.hide() }.invokeOnCompletion { onClose(); then() } }
  ModalBottomSheet(
    onClose, sheetState = state, containerColor = c.popover, contentColor = c.foreground, tonalElevation = 0.dp, scrimColor = Color.Black.copy(alpha = 0.6f), shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(36.dp, 4.dp).background(c.input, CircleShape)) },
  ) {
    VolumeKeys()
    if (title != null) Text(title, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 10.dp).semantics { heading() }, style = T.section, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Column(if (scroll) Modifier.weight(1f, false).verticalScroll(rememberScrollState()).padding(bottom = 10.dp) else Modifier.weight(1f, false)) { content(close) }
  }
}

/** One choice out of a few. */
@Composable
fun <O> Choice(title: String, options: List<Triple<O, String, String?>>, value: O?, onClose: () -> Unit, onPick: (O) -> Unit) = Sheet(onClose, title) { close ->
  options.forEach { (o, label, hint) -> Line(label, hint = hint, chosen = o == value) { close { onPick(o) } } }
}

@Composable
fun Confirm(title: String, text: String, action: String, onClose: () -> Unit, onYes: () -> Unit) = Sheet(onClose, title) { close ->
  Text(text, Modifier.padding(horizontal = 20.dp), color = c.soft)
  Row(Modifier.padding(horizontal = 20.dp, vertical = 18.dp), Arrangement.spacedBy(12.dp)) {
    Button("Cancel", Modifier.weight(1f), Tone.SECONDARY) { close {} }
    Button(action, Modifier.weight(1f), Tone.DANGER) { close(onYes) }
  }
}

/** Which of the server's libraries are shown. It is there only when there is something to choose. */
@Composable
fun LibrariesButton(room: androidx.compose.ui.unit.Dp = 150.dp) {
  val all = library("folders") { folders() }.value.orEmpty()
  if (all.size < 2) return
  val on = all.filter { it.on }
  val text = when (on.size) { all.size -> "All libraries"; 1 -> on[0].name; else -> "${on.size} of ${all.size} libraries" }
  Row(Modifier.padding(end = 4.dp).press(label = "Libraries: $text") { Ui.libraries = true }.background(c.secondary, CircleShape).padding(start = 14.dp, end = 10.dp, top = 7.dp, bottom = 7.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    Text(text, Modifier.widthIn(max = room), style = T.small.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
    Ico(I.down, size = 14.dp, color = c.soft)
  }
}

@Composable
private fun LibrariesSheet() = Sheet({ Ui.libraries = false }, "Libraries") {
  val all = library("folders") { folders() }.value.orEmpty()
  val on = all.filter { it.on }.map { it.id }
  for (f in all) {
    val last = on == listOf(f.id)
    Line(f.name, Modifier.semantics { role = Role.Switch; stateDescription = if (f.on) "On" else "Off" }, if (last) "${count(f.songs, "song")}. One has to stay on" else count(f.songs, "song"), enabled = !last, right = { Switch(f.on) }) { Repo.show(if (f.on) on - f.id else on + f.id) }
  }
  if (on.size < all.size) Line("Show all", icon = I.check) { Repo.show(all.map { it.id }) }
}

/** The sheets that any screen can open. */
@Composable
fun Sheets() {
  Ui.menu?.let { SongMenu(it) }
  Ui.adding?.let { AddTo(it) }
  Ui.info?.let { Info(it) }
  if (Ui.sleep) SleepSheet()
  if (Ui.speed) SpeedSheet()
  if (Ui.libraries) LibrariesSheet()
  if (Ui.devices) DevicesSheet()
  Update.offer.collectAsState().value?.let { UpdateSheet(it) }
}

/** Says that a newer version is out, what it brings, and how far its download is. */
@Composable
private fun UpdateSheet(r: Release) = Sheet({ Update.close() }, "Tenko ${r.version} is out", scroll = false) { close ->
  val state by Update.state.collectAsState()
  val loading = state.step == UpdateStep.LOADING
  val context = LocalContext.current
  Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
    val date = remember(r.date) { runCatching { java.time.LocalDate.parse(r.date).format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.ENGLISH)) }.getOrNull() }
    Text(listOfNotNull("You have ${BuildConfig.VERSION_NAME}", r.size.takeIf { it > 0 }?.let(::bytes), date).joinToString(" · "), style = T.small, color = c.soft)
    if (r.notes.isNotEmpty()) Text("What's new", Modifier.padding(top = 6.dp), style = T.strong)
    for (note in r.notes) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Text("•", color = c.soft); Text(note) }
  }
  Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 10.dp), Arrangement.spacedBy(10.dp)) {
    if (loading) {
      Text("Downloading… ${(state.done * 100).toInt()} %", style = T.small, color = c.soft)
      LinearProgressIndicator({ state.done }, Modifier.fillMaxWidth(), color = c.primary, trackColor = c.secondary)
      Button("Cancel", Modifier.fillMaxWidth(), Tone.SECONDARY) { Update.cancel() }
    } else {
      if (state.failed) Text("The update could not be downloaded.", style = T.small, color = c.destructive)
      Button(if (state.failed) "Try again" else "Download and install", Modifier.fillMaxWidth(), icon = I.download) { Update.install() }
      Button("Later", Modifier.fillMaxWidth(), Tone.SECONDARY) { close {} }
      if (r.page.isNotEmpty()) Button("Open on GitHub", Modifier.fillMaxWidth(), Tone.GHOST) { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(r.page))) } }
    }
  }
}

@Composable
private fun SongMenu(m: Menu) {
  val nav = LocalNav.current
  val context = LocalContext.current
  val songs = m.songs
  val one = songs.singleOrNull()
  // What the library knows by now, for hearts and stars that change while the menu is open.
  val fresh = library("menu", songs.map { it.id }) { songsByIds(songs.map { it.id }) }.value
  val song = one?.let { o -> fresh?.firstOrNull() ?: o }
  val states = (fresh?.takeIf { it.isNotEmpty() } ?: songs).map { it.state }
  Sheet({ Ui.menu = null }) { close ->
    if (song != null) {
      Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(song.coverArt, Modifier.size(56.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
          Text(song.title, style = T.section, maxLines = 2, overflow = TextOverflow.Ellipsis)
          Text(listOfNotNull(song.artist, song.album).joinToString(" · "), style = T.small, color = c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!song.isRadio) Heart(song.isStarred) { Actions.star("song", song.id, !song.isStarred) }
      }
      if (!song.isRadio) Stars(song.userRating, Modifier.padding(start = 10.dp, top = 4.dp, bottom = 4.dp)) { Actions.rate("song", song.id, it, song.userRating) } else Spacer(Modifier.height(12.dp))
    } else Text(count(songs.size, "song"), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = T.section)

    if (m.from == From.Player) Tools(close)
    if (m.from !is From.Queue && m.from != From.Player) {
      Line("Play next", icon = I.queueNext) { close { Actions.queueNext(songs) } }
      Line("Add to the queue", icon = I.queueLast) { close { Actions.queueLast(songs) } }
    }
    when (val f = m.from) {
      is From.Queue -> Line("Remove from the queue", icon = I.close) { close { Playback.remove(setOf(f.key)) } }
      is From.List -> Line("Remove from this playlist", icon = I.close) { close { removeFromPlaylist(f.id, setOf(f.index)) } }
      else -> {}
    }
    if (song?.isRadio == true) return@Sheet
    Line("Add to a playlist", icon = I.add) { close { Ui.adding = songs } }
    if (song != null) Line("Start radio", hint = "Songs like this one, without an end", icon = I.mix) { close { Actions.radio(song) } }
    if (states.any { it == null || it == "failed" }) Line("Download", icon = I.download) { close { Actions.download(fresh?.ifEmpty { null } ?: songs) } }
    if (states.any { it != null }) Line("Remove download", icon = I.delete) { close { Actions.removeDownloads(fresh.orEmpty()) } }
    if (song != null) {
      if (song.albumId != null) Line("Go to the album", hint = song.album, icon = I.disc) { close { Ui.player = false; nav.open(AlbumRoute(song.albumId)) } }
      if (song.artistId != null) Line("Go to the artist", hint = song.artist, icon = I.person) { close { Ui.player = false; nav.open(ArtistRoute(song.artistId)) } }
      Line("Share a link", icon = I.share) { close { shareLink(context, song.id) } }
      Line("Details", icon = I.info) { close { Ui.info = song } }
    }
  }
}

/** What concerns the playing itself and is wanted once in a while. What is on says so. */
@Composable
private fun Tools(close: Close) {
  val nav = LocalNav.current
  val context = LocalContext.current
  val p by player()
  val s by settings()
  val connect = org.foxgirls.tenko.data.Feature.CONNECT in Repo.features.collectAsState().value
  val sleeping = p.sleepAt > 0 || p.sleepAfterTrack
  Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
    @Composable fun Tool(icon: Int, name: String, now: String?, act: () -> Unit) = Column(Modifier.weight(1f).press { close(act) }.padding(vertical = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
      Ico(icon, color = if (now != null) c.foreground else c.soft)
      Text(name, style = T.tiny, maxLines = 1)
      Text(now ?: "Off", style = T.tiny, color = c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Tool(I.eq, "Equalizer", if (s.eqOn) "On" else null) { Ui.player = false; nav.open(EqRoute) }
    Tool(I.moon, "Sleep timer", if (p.sleepAfterTrack) "After this" else if (sleeping) "${maxOf(1, (p.sleepAt - System.currentTimeMillis() + 59_999) / 60_000)} min" else null) { Ui.sleep = true }
    Tool(I.speed, "Speed", if (p.speed != 1f) "${p.speed}×" else "Normal") { Ui.speed = true }
    if (connect) Tool(I.devices, "Devices", p.away ?: "This phone") { Ui.devices = true }
    Tool(I.cast, "Cast", if (p.casting) "On" else null) { castDialog(context, p.casting) }
  }
}

fun removeFromPlaylist(id: String, rows: Set<Int>) {
  Repo.scope.launch {
    val left = runCatching { Repo.library.playlistSongs(id) }.getOrNull()?.filterIndexed { i, _ -> i !in rows } ?: return@launch
    Actions.setPlaylistSongs(id, left.map { it.id })
  }
}

fun shareLink(context: android.content.Context, id: String) {
  Repo.scope.launch {
    try {
      val url = Repo.api.share(id)
      withContext(Dispatchers.Main) {
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      }
    } catch (e: Exception) { Repo.say(e) }
  }
}

@Composable
private fun AddTo(songs: List<Song>) {
  val me = Repo.session.collectAsState().value?.server?.user
  val lists = library("own playlists", me) { playlists("owner = ? COLLATE NOCASE", me.orEmpty()) }.value.orEmpty()
  var name by remember { mutableStateOf("") }
  Sheet({ Ui.adding = null }, "Add ${if (songs.size == 1) songs[0].title else count(songs.size, "song")}", scroll = false) { close ->
    val create = { if (name.isNotBlank()) close { Actions.createPlaylist(name.trim(), songs) } }
    Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
      Field(name, { name = it }, "New playlist", Modifier.weight(1f), "New playlist", showLabel = false, action = ImeAction.Done, onAction = create)
      Button("Create", enabled = name.isNotBlank(), onClick = create)
    }
    LazyColumn(Modifier.weight(1f, false), contentPadding = PaddingValues(vertical = 8.dp)) {
      items(lists, key = { it.id }) { p ->
        Row(Modifier.fillMaxWidth().press(scale = 0.985f) { close { Actions.addToPlaylist(p.id, p.name, songs) } }.padding(horizontal = 20.dp, vertical = 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
          Cover(p.coverArt, Modifier.size(46.dp))
          Column { Text(p.name, style = T.strong, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(count(p.songCount, "song"), style = T.small, color = c.soft) }
        }
      }
    }
  }
}

@Composable
private fun Info(s: Song) {
  val d = library("details", s.id) { details(s.id) }.value ?: s
  Sheet({ Ui.info = null }, s.title) {
    val gain = d.replayGain
    fun db(x: Double?) = x?.let { String.format(Locale.US, "%+.2f dB", it) }
    listOf(
      "Artist" to d.artist, "Album" to d.album, "Year" to d.year.takeIf { it > 0 }?.toString(), "Genre" to d.genre, "Length" to time(d.duration), "Format" to quality(d),
      "Bitrate" to d.bitRate.takeIf { it > 0 }?.let { "$it kbps" }, "Channels" to d.channelCount.takeIf { it > 0 }?.toString(), "Size" to d.size.takeIf { it > 0 }?.let(::bytes), "Tempo" to d.bpm.takeIf { it > 0 }?.let { "$it BPM" },
      "Loudness by song" to db(gain?.trackGain), "Loudness by album" to db(gain?.albumGain), "Played" to if (s.playCount == 0) "Never" else count(s.playCount, "time"), "Last played" to s.played?.let(::ago), "Added" to d.created?.let(::ago),
      "Comment" to d.comment, "File" to d.path,
    ).forEach { (k, v) ->
      if (!v.isNullOrBlank()) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(16.dp)) {
        Text(k, Modifier.width(118.dp), style = T.small, color = c.soft)
        Text(v, Modifier.weight(1f), style = T.small)
      }
    }
  }
}

@Composable
private fun SleepSheet() {
  val p by player()
  var minutes by remember { mutableFloatStateOf(30f) }
  Sheet({ Ui.sleep = false }, "Sleep timer") { close ->
    if (p.sleepAt > 0) {
      val left by produceState(p.sleepAt - System.currentTimeMillis(), p.sleepAt) { while (true) { value = p.sleepAt - System.currentTimeMillis(); delay(500) } }
      Text(time(maxOf(0, left / 1000)), Modifier.padding(horizontal = 20.dp), style = T.display.copy(fontFeatureSettings = "tnum"))
      Text("The music gets quiet, then it stops.", Modifier.padding(horizontal = 20.dp), color = c.soft)
    } else if (p.sleepAfterTrack) Text("Stops at the end of this song.", Modifier.padding(horizontal = 20.dp), color = c.soft)
    else {
      Text("${minutes.roundToInt()} minutes", Modifier.padding(horizontal = 20.dp), style = T.display)
      Slider(minutes, 5f..120f, 5f, "Minutes", Modifier.padding(horizontal = 12.dp), format = { "${it.roundToInt()} minutes" }) { minutes = it }
    }
    Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(12.dp)) {
      if (p.sleepAt > 0 || p.sleepAfterTrack) Button("Turn off", Modifier.weight(1f), Tone.SECONDARY) { close { Playback.sleep(0) } }
      else {
        Button("End of song", Modifier.weight(1f), Tone.SECONDARY) { close { Playback.sleep(0, true) } }
        Button("Start", Modifier.weight(1f)) { close { Playback.sleep(minutes.roundToInt()) } }
      }
    }
  }
}

@Composable
private fun SpeedSheet() {
  val s by settings()
  fun x(v: Float) = String.format(Locale.US, "%.2f×", v)
  Sheet({ Ui.speed = false }, "Speed and pitch") {
    for ((label, value, set) in listOf(
      Triple("Speed", s.speed) { v: Float -> change { it.copy(speed = v) } },
      Triple("Pitch", s.pitch) { v: Float -> change { it.copy(pitch = v) } },
    )) {
      Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.SpaceBetween) { Text(label); Text(x(value), style = T.figures, color = c.soft) }
      Slider(value, 0.5f..2f, 0.05f, label, Modifier.padding(horizontal = 12.dp), origin = 1f, format = ::x, onChange = set)
    }
    Button("Back to normal", Modifier.padding(horizontal = 20.dp, vertical = 10.dp).fillMaxWidth(), Tone.SECONDARY, enabled = s.speed != 1f || s.pitch != 1f) { change { it.copy(speed = 1f, pitch = 1f) } }
  }
}
