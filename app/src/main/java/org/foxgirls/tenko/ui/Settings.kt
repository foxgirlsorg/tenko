package org.foxgirls.tenko.ui

import org.foxgirls.tenko.data.UpdateStep
import org.foxgirls.tenko.data.Update
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import org.foxgirls.tenko.BuildConfig
import org.foxgirls.tenko.data.*
import org.foxgirls.tenko.engine.Actions
import org.foxgirls.tenko.engine.Covers
import org.foxgirls.tenko.engine.Media
import org.foxgirls.tenko.engine.Playback
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
fun SettingsScreen(page: String) = when (page) {
  "playback" -> Page("Playback") { PlaybackPage() }
  "quality" -> Page("Quality and storage") { QualityPage() }
  "look" -> Page("Appearance") { LookPage() }
  "home" -> HomePage()
  "servers" -> Page("Servers") { ServersPage() }
  "add" -> Login(adding = true)
  else -> Page("Settings") { Overview() }
}

@Composable
private fun Page(title: String, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize()) {
  Title(title, back = true)
  Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = LocalChrome.current + 20.dp), content = content)
}

@Composable
private fun Overview() {
  val nav = LocalNav.current
  val s by settings()
  val session by Repo.session.collectAsStateWithLifecycle()
  val sync by Repo.sync.collectAsStateWithLifecycle()
  val counts by library("all counts") { counts(every = true) }
  val at by library("synced") { meta("synced")?.toLongOrNull() }
  fun go(page: String) = nav.open(SettingsRoute(page))
  Line(session?.server?.name.orEmpty(), hint = "Signed in as ${session?.server?.user}", icon = I.server) { go("servers") }
  Line("Update the library", hint = when { sync.running -> if (sync.at.songs > 0) "${count(sync.at.songs, "song")} so far" else "Asking the server"; sync.offline -> "No connection"; sync.error != null -> sync.error; else -> "${count(counts?.songs ?: 0, "song")}, copied ${ago(iso(at ?: 0)).lowercase()}" }, icon = I.sync, right = { if (sync.running) Spinner(size = 18.dp) }) { Repo.refresh(true) }
  var picking by remember { mutableStateOf(false) }
  Line("Look for new music", hint = s.check.label, icon = I.fresh) { picking = true }
  if (picking) Choice("Look for new music", Check.entries.map { Triple(it, it.label, it.hint) }, s.check, { picking = false }) { v -> change { it.copy(check = v) } }
  Spacer(Modifier.height(14.dp))
  Line("Playback", hint = "Loudness, crossfade, speed", icon = I.playback) { go("playback") }
  Line("Equalizer and effects", hint = if (s.eqOn) s.profile(player().value.output).name else "Off", icon = I.eq) { nav.open(EqRoute) }
  Line("Quality and storage", hint = "On Wi-Fi: ${s.wifi.label.lowercase()}", icon = I.storage) { go("quality") }
  Line("Appearance", hint = s.look.label, icon = I.look) { go("look") }
  Line("First screen", hint = "Which rows it has, and their order", icon = I.home) { go("home") }
  Spacer(Modifier.height(14.dp))
  Line("Restore the queue from the server", hint = "What another player left there", icon = I.restore) { Actions.restoreQueue() }
  val update by Update.state.collectAsStateWithLifecycle()
  val found = update.release
  Line(if (found != null) "Get Tenko ${found.version}" else "Check for updates", hint = when (update.step) {
    UpdateStep.CHECKING -> "Asking GitHub"
    UpdateStep.CURRENT -> "This is the newest"
    UpdateStep.NONE -> "No releases published yet"
    UpdateStep.LOADING -> "Downloading"
    UpdateStep.FAILED -> "GitHub cannot be reached"
    else -> null
  }, icon = I.sync, right = { if (update.step == UpdateStep.CHECKING || update.step == UpdateStep.LOADING) Spinner(size = 18.dp) }) { if (found != null) Update.show() else Update.check() }
  Toggle("Look for updates by itself", s.updates, "Every time the app starts, on GitHub") { v -> change { it.copy(updates = v) } }
  Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
    Text("Tenko 天狐 ${BuildConfig.VERSION_NAME}", style = T.small.copy(localeList = JAPANESE), color = c.soft)
    Text("The heavenly fox, which a fox becomes after a thousand years.", style = T.small, color = c.soft)
  }
}

@Composable
private fun Pick(title: String, hint: String, onClick: () -> Unit) = Line(title, hint = hint, right = { Ico(I.right, size = 18.dp, color = c.soft) }, onClick = onClick)

@Composable
private fun Amount(title: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, origin: Float = range.start, hint: String? = null, format: (Float) -> String, onDone: (Float) -> Unit) {
  // Only the end of a drag is stored: some of these rebuild parts of the player.
  var shown by remember(value) { mutableFloatStateOf(value) }
  Column(Modifier.padding(top = 8.dp)) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.SpaceBetween) { Text(title); Text(format(shown), style = T.figures, color = c.soft) }
    if (hint != null) Text(hint, Modifier.padding(horizontal = 20.dp), style = T.small, color = c.soft)
    Slider(shown, range, step, title, Modifier.padding(horizontal = 12.dp), origin, format = format, onDone = onDone) { shown = it }
  }
}

@Composable
private fun PlaybackPage() {
  val s by settings()
  var picking by remember { mutableStateOf("") }
  fun db(v: Float) = Eq.db(v.toDouble())
  Heading("Even loudness")
  Pick("ReplayGain", s.gain.label + ". " + s.gain.hint) { picking = "gain" }
  if (s.gain != GainMode.OFF) {
    Amount("Louder or quieter", s.gainPreamp, -12f..12f, 0.5f, 0f, format = ::db) { v -> change { it.copy(gainPreamp = v) } }
    Amount("Songs without a measured level", s.gainFallback, -15f..0f, 0.5f, format = ::db) { v -> change { it.copy(gainFallback = v) } }
    Toggle("Never above full level", s.gainNoClipping, "Raises quiet songs only as far as their peaks allow") { v -> change { it.copy(gainNoClipping = v) } }
  }
  Heading("Between songs")
  Text("Albums play without gaps by themselves.", Modifier.padding(horizontal = 20.dp), style = T.small, color = c.soft)
  Amount("Crossfade", s.crossfade, 0f..12f, 0.5f, format = { if (it == 0f) "Off" else "${"%.1f".format(java.util.Locale.US, it)} s" }) { v -> change { it.copy(crossfade = v) } }
  if (s.crossfade > 0) Toggle("Also within an album", s.crossfadeAlbums) { v -> change { it.copy(crossfadeAlbums = v) } }
  Toggle("Skip silence", s.skipSilence) { v -> change { it.copy(skipSilence = v) } }
  Heading("Playing")
  Pick("Speed and pitch", if (s.speed == 1f && s.pitch == 1f) "Normal" else "${s.speed}×, pitch ${s.pitch}×") { Ui.speed = true }
  Pick("Swipe a song to the right", s.swipe.label) { picking = "swipe" }
  Toggle("Resume long recordings", s.resumeLong, "Anything over 15 minutes goes on where you left it") { v -> change { it.copy(resumeLong = v) } }
  Toggle("High resolution output", s.hiRes, "Sends 24-bit files on in full depth. Uses more battery") { v -> change { it.copy(hiRes = v) } }
  Heading("With the server")
  Toggle("Report what is played", s.scrobble, "For play counts, and Last.fm or ListenBrainz if your server uses them") { v -> change { it.copy(scrobble = v) } }
  Toggle("Leave the queue on the server", s.syncQueue, "To go on listening on another device") { v -> change { it.copy(syncQueue = v) } }
  when (picking) {
    "gain" -> Choice("ReplayGain", GainMode.entries.map { Triple(it, it.label, it.hint) }, s.gain, { picking = "" }) { v -> change { it.copy(gain = v) } }
    "swipe" -> Choice("Swipe a song to the right", Swipe.entries.map { Triple(it, it.label, null) }, s.swipe, { picking = "" }) { v -> change { it.copy(swipe = v) } }
  }
}

private val QUALITIES = listOf(Quality(), Quality("opus", 192), Quality("opus", 128), Quality("opus", 96), Quality("mp3", 320), Quality("mp3", 256), Quality("mp3", 192), Quality("mp3", 128), Quality("aac", 256))
private val CACHES = listOf(256, 512, 1024, 2048, 4096, 8192, 16384)

@OptIn(UnstableApi::class)
@Composable
private fun QualityPage() {
  val s by settings()
  var picking by remember { mutableStateOf("") }
  var round by remember { mutableIntStateOf(0) }
  val used by produceState<Triple<Long, Long, Long>?>(null, round) { value = withContext(Dispatchers.IO) { Triple(Media.streamCache.cacheSpace, Media.downloadCache.cacheSpace, Covers.size()) } }
  Heading("Quality")
  Pick("On Wi-Fi", s.wifi.label) { picking = "wifi" }
  Pick("On mobile data", s.mobile.label) { picking = "mobile" }
  Pick("For downloads", s.download.label) { picking = "download" }
  Text("Anything but the original is converted by your server while you listen.", Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = T.small, color = c.soft)
  Heading("Downloads")
  Line("On this phone", hint = used?.let { bytes(it.second) } ?: " ", onClick = null)
  Toggle("Only on Wi-Fi", s.downloadWifiOnly) { v -> change { it.copy(downloadWifiOnly = v) } }
  Heading("Played songs")
  Line("Kept for the next time", hint = used?.let { bytes(it.first) } ?: " ", right = { Button("Clear", kind = Tone.SECONDARY) { Repo.scope.launch { Media.clearStreamCache(); withContext(Dispatchers.Main) { round++ } } } }, onClick = null)
  Pick("Keep up to", bytes(s.cacheMb * 1_000_000L) + ", from the next start") { picking = "cache" }
  Amount("Load ahead on Wi-Fi", s.prefetch.toFloat(), 0f..5f, 1f, format = { count(it.roundToInt(), "song") }) { v -> change { it.copy(prefetch = v.roundToInt()) } }
  Line("Covers", hint = used?.let { bytes(it.third) } ?: " ", onClick = null)
  fun options(now: Quality) = (QUALITIES + now).distinct().map { Triple(it, it.label, null) }
  when (picking) {
    "wifi" -> Choice("On Wi-Fi", options(s.wifi), s.wifi, { picking = "" }) { v -> change { it.copy(wifi = v) } }
    "mobile" -> Choice("On mobile data", options(s.mobile), s.mobile, { picking = "" }) { v -> change { it.copy(mobile = v) } }
    "download" -> Choice("For downloads", options(s.download), s.download, { picking = "" }) { v -> change { it.copy(download = v) } }
    "cache" -> Choice("Keep up to", CACHES.map { Triple(it, bytes(it * 1_000_000L), null) }, s.cacheMb, { picking = "" }) { v -> change { it.copy(cacheMb = v) } }
  }
}

@Composable
private fun LookPage() {
  val s by settings()
  Look.entries.forEach { l -> Line(l.label, chosen = s.look == l) { change { it.copy(look = l) } } }
  Heading("Accent colour")
  Accent(s.accent)
  Heading("Covers")
  Toggle("Colours from the cover", s.coverColor, "The player takes them instead of the accent") { v -> change { it.copy(coverColor = v) } }
  Toggle("Obi", s.obi, "The paper band around the records at the top of the first screen") { v -> change { it.copy(obi = v) } }
  Row(Modifier.padding(20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    val a = library("sample") { albums("a.coverArt IS NOT NULL", sort = AlbumSort.PLAYED, limit = 1).firstOrNull() }.value
    if (a != null) Box(Modifier.size(200.dp)) { Cover(a.coverArt, Modifier.fillMaxSize()); Obi(a.coverArt, a.name, if (a.year > 0) "${a.year}" else "", a.suffix?.uppercase().orEmpty()) }
  }
}

@Composable
private fun HomePage() {
  val s by settings()
  var rows by remember { mutableStateOf(s.home) }
  val list = rememberLazyListState()
  val order = rememberReorderableLazyListState(list) { from, to -> rows = rows.toMutableList().apply { add(to.index, removeAt(from.index)) } }
  Column(Modifier.fillMaxSize()) {
    Title("First screen", back = true)
    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = LocalChrome.current)) {
      items(rows, key = { it.row.name }) { r ->
        ReorderableItem(order, r.row.name) { held ->
          Box(Modifier.background(if (held) c.secondary else c.background)) {
            Line(r.row.label, right = {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(r.on)
                Box(Modifier.size(44.dp).draggableHandle(onDragStopped = { change { it.copy(home = rows) } }).semantics { contentDescription = "Move ${r.row.label}" }, Alignment.Center) { Ico(I.grip, size = 18.dp, color = c.soft) }
              }
            }) { rows = rows.map { if (it.row == r.row) it.copy(on = !it.on) else it }; change { it.copy(home = rows) } }
          }
        }
      }
    }
  }
}

@Composable
private fun ServersPage() {
  val nav = LocalNav.current
  val servers by Repo.servers.collectAsStateWithLifecycle()
  val session by Repo.session.collectAsStateWithLifecycle()
  var asking by remember { mutableStateOf<Server?>(null) }
  servers.forEach { x ->
    val here = x.id == session?.server?.id
    Line(x.name, hint = "${x.user}${if (here) ", in use" else ""}\n${x.urls.joinToString("\n")}", icon = I.server, right = { IconButton(I.delete, "Sign out of ${x.name}", size = 18.dp, color = c.soft) { asking = x } }) { if (!here) Repo.scope.launch { Repo.use(x) } }
  }
  Line("Add a server", icon = I.add) { nav.open(SettingsRoute("add")) }
  asking?.let { x -> Confirm("Sign out of ${x.name}?", "The copy of the library${if (x.id == session?.server?.id) " and all downloads" else ""} on this phone are deleted. Nothing changes on the server.", "Sign out", { asking = null }) { Repo.scope.launch { Repo.forget(x.id) } } }
}
