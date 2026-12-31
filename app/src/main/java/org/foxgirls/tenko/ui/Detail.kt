package org.foxgirls.tenko.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Feature
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.foxgirls.tenko.data.*
import org.foxgirls.tenko.engine.Actions
import org.foxgirls.tenko.engine.Playback
import java.util.UUID
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** The two ways to start a list. */
@Composable
private fun PlayRow(songs: List<Song>, modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
  Button("Play", Modifier.weight(1f), enabled = songs.isNotEmpty()) { Playback.play(songs) }
  Button("Shuffle", Modifier.weight(1f), Tone.SECONDARY, I.shuffle, enabled = songs.isNotEmpty()) { Playback.play(songs, shuffle = true) }
}

@Composable
private fun DownloadButton(songs: List<Song>) {
  val done = songs.isNotEmpty() && songs.all { it.state == "done" }
  val busy = songs.any { it.state == "queued" || it.state == "running" }
  var asking by remember { mutableStateOf(false) }
  if (busy) Box(Modifier.size(46.dp).press(label = "Downloading. Stop") { Actions.removeDownloads(songs.filter { it.state != "done" }) }, Alignment.Center) { Spinner(c.lamp, 20.dp) }
  else IconButton(if (done) I.downloaded else I.download, if (done) "Downloaded. Remove" else "Download", enabled = songs.isNotEmpty()) { if (done) asking = true else Actions.download(songs) }
  if (asking) Confirm("Remove the download?", "${count(songs.size, "song")} will need a connection again.", "Remove", { asking = false }) { Actions.removeDownloads(songs) }
}

/** Longer texts show their first lines until they are asked for more. */
@Composable
private fun Prose(text: String, modifier: Modifier = Modifier) {
  var all by rememberSaveable { mutableStateOf(false) }
  Text(text, modifier.press(scale = 0.99f, label = null) { all = !all }.animateContentSize(settle()), color = c.soft, maxLines = if (all) 200 else 3, overflow = TextOverflow.Ellipsis)
}

@Composable
fun AlbumScreen(id: String, tag: String) {
  val nav = LocalNav.current
  val context = LocalContext.current
  val album = library("album", id) { albums("a.id = ?", listOf(id), every = true).firstOrNull() }.value
  val songs = library("album songs", id) { albumSongs(id) }.value.orEmpty()
  val more by library("more by", album?.artistId, id) { album?.artistId?.let { albums("a.artistId = ? AND a.id <> ?", listOf(it, id), AlbumSort.YEAR) }.orEmpty() }
  val notes by remote("notes", id) { listOfNotNull(plain(albumNotes(id))) }
  val selection = rememberSelection(songs)
  val list = rememberLazyListState()
  val discs = songs.mapTo(LinkedHashSet()) { it.discNumber }.size
  Box(Modifier.fillMaxSize()) {
    if (album != null) LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = LocalChrome.current + 12.dp)) {
      item("head") {
        Box { Backdrop(album.coverArt, Modifier.matchParentSize()); BoxWithConstraints(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 56.dp)) {
          val size = minOf(maxWidth - 40.dp, 380.dp, (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.55f).dp)
          @Composable fun Sleeve(modifier: Modifier) = Box(modifier.requiredSize(size).graphicsLayer {
            // It sinks a little slower than the page
            val y = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else 0f
            translationY = y * 0.35f; alpha = 1 - (y / (size.toPx() * 1.1f)).coerceIn(0f, 1f)
          }.flying("$tag:$id", page = true)) {
            Cover(album.coverArt, Modifier.fillMaxSize().press(album.coverArt != null, 0.99f, "Open the cover") { Ui.cover = album.coverArt }, large = true)
          }
          @Composable fun About(modifier: Modifier, title: androidx.compose.ui.text.TextStyle) = Column(modifier) {
            Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text(album.name, Modifier.semantics { heading() }, style = title, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(album.artist.orEmpty(), Modifier.press(album.artistId != null, 0.98f) { nav.open(ArtistRoute(album.artistId!!)) }.padding(vertical = 2.dp), style = T.strong, color = c.soft)
              }
              Heart(album.starred != null) { Actions.star("album", id, album.starred == null) }
              DownloadButton(songs)
            }
            Text(listOfNotNull(album.year.takeIf { it > 0 }?.toString(), album.genre, count(songs.size, "song"), length(songs.sumOf { it.duration }), songs.firstOrNull()?.let(::quality)?.replace('\n', ' ')?.takeIf { it.isNotBlank() }).joinToString(" · "), Modifier.padding(horizontal = 20.dp), style = T.small, color = c.soft)
            PlayRow(songs, Modifier.padding(top = 16.dp))
          }
          Column {
            if (isWide()) Row(verticalAlignment = Alignment.CenterVertically) { Sleeve(Modifier.padding(start = 20.dp)); About(Modifier.weight(1f), T.display) }
            else { Sleeve(Modifier.align(Alignment.CenterHorizontally)); About(Modifier.padding(top = 18.dp), T.title) }
            notes.data?.firstOrNull()?.let { Prose(it, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) }
            Spacer(Modifier.height(12.dp))
          }
        } }
      }
      if (discs > 1) songs.withIndex().groupBy { it.value.discNumber }.forEach { (d, part) ->
        item("disc$d") { Heading("Disc $d") }
        items(part, key = { "${it.value.id}#${it.index}" }) { (i, s) -> AlbumSong(songs, i, s, album, selection) }
      } else itemsIndexed(songs, key = { i, s -> "${s.id}#$i" }) { i, s -> AlbumSong(songs, i, s, album, selection) }
      item("stars") { Row(Modifier.padding(start = 20.dp, end = 10.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) { Text("Your rating", Modifier.weight(1f), color = c.soft); Stars(album.userRating) { Actions.rate("album", id, it, album.userRating) } } }
      more?.takeIf { it.isNotEmpty() }?.let { m ->
        item("more") { Heading("More by ${album.artist}"); LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(m, key = { it.id }) { AlbumTile(it, "more", Modifier.width(132.dp), if (it.year > 0) "${it.year}" else null) } } }
      }
    }
    if (!selection.on) TopBar(album?.name.orEmpty(), list.pastHead) {
      IconButton(I.share, "Share a link", size = 20.dp) { shareLink(context, id) }
      IconButton(I.more, "More") { Ui.menu = Menu(songs) }
    }
    SelectionBar(selection, songs)
  }
}

@Composable
private fun AlbumSong(songs: List<Song>, i: Int, s: Song, album: Album, selection: Selection) =
  SongRow(s, number = s.track, marked = if (selection.on) i in selection.rows else null, detail = if (s.artist == album.artist) s.artist.orEmpty() else s.artist, onLong = { selection.flip(i) }) { if (selection.on) selection.flip(i) else Playback.play(songs, picked = i) }

@Composable
fun ArtistScreen(id: String, tag: String) {
  val nav = LocalNav.current
  val artist = library("artist", id) { artists("a.id = ?", listOf(id), every = true).firstOrNull() }.value
  // Someone who is only in a library that is switched off can still be opened from the queue.
  val albums = library("artist albums", id) { albums("a.artistId = ?", listOf(id), AlbumSort.YEAR).ifEmpty { albums("a.artistId = ?", listOf(id), AlbumSort.YEAR, every = true) } }.value.orEmpty()
  val also by library("appears on", id) { albums("a.id IN (SELECT albumId FROM songs WHERE artistId = ?) AND a.artistId <> ?", listOf(id, id), AlbumSort.YEAR) }
  val songs = library("artist songs", id) { SongQuery("s.artistId = ? OR s.albumId IN (SELECT id FROM albums WHERE artistId = ?)", listOf(id, id), "s.playCount DESC, s.starred DESC, s.year, s.disc, s.track").let { q -> songs(q).ifEmpty { songs(q.copy(every = true)) } } }.value.orEmpty()
  val name = artist?.name ?: albums.firstOrNull()?.artist ?: songs.firstOrNull()?.artist.orEmpty()
  val top by remote("top", id, name) { if (name.isEmpty()) emptyList() else topSongs(name) }
  val info by remote("bio", id) { artistInfo(id) }
  val known by library("similar", info.data?.similarArtist?.map { it.id }) { info.data?.similarArtist.orEmpty().mapNotNull { a -> artists("a.id = ?", listOf(a.id)).firstOrNull() } }
  val heard by library("top shown", id, top.data?.map { it.id }) { shown(top.data.orEmpty()) }
  val best = heard?.takeIf { it.isNotEmpty() } ?: songs.take(5)
  val list = rememberLazyListState()
  Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = LocalChrome.current + 12.dp)) {
      item("head") {
        Box { Backdrop(artist?.coverArt ?: albums.firstOrNull()?.coverArt, Modifier.matchParentSize()); Column(Modifier.statusBarsPadding().padding(top = 60.dp)) {
          Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(artist?.coverArt ?: albums.firstOrNull()?.coverArt, Modifier.size(112.dp).flying("$tag:$id", page = true), round = true)
            Column(Modifier.weight(1f).padding(start = 18.dp)) {
              Text(name, Modifier.semantics { heading() }, style = T.display, maxLines = 3, overflow = TextOverflow.Ellipsis)
              Text("${count(albums.size, "album")}, ${count(songs.size, "song")}", style = T.small, color = c.soft)
            }
          }
          PlayRow(songs, Modifier.padding(top = 20.dp))
          if (songs.isNotEmpty()) Button("Artist radio", Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp), Tone.SECONDARY, I.mix) { Actions.artistRadio(id, name) }
          if (Feature.BLOCKED in Repo.features.collectAsStateWithLifecycle().value) {
            val off = blocked().artist(id)
            Button(if (off) "Allow this artist" else "Don't play this artist", Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp), Tone.GHOST) { Actions.block(id, !off) }
          }
          plain(info.data?.biography)?.let { Prose(it, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) }
        } }
      }
      if (best.isNotEmpty()) {
        item("top") { Heading(if (heard.isNullOrEmpty()) "Songs" else "Top songs") }
        itemsIndexed(best.take(5), key = { i, s -> "${s.id}#$i" }) { i, s -> SongRow(s, detail = s.album.orEmpty()) { Playback.play(best, picked = i) } }
      }
      if (albums.isNotEmpty()) item("albums") { Heading("Albums"); Tiles(albums, "artist") }
      also?.takeIf { it.isNotEmpty() }?.let { item("also") { Heading("Appears on"); Tiles(it, "also") } }
      known?.takeIf { it.isNotEmpty() }?.let { k ->
        item("similar") { Heading("Similar artists") }
        items(k, key = { "k" + it.id }) { ArtistRow(it, "similar") }
      }
    }
    TopBar(name, list.pastHead || list.firstVisibleItemScrollOffset > 260) {
      if (artist != null) Heart(artist.starred != null, size = 22.dp) { Actions.star("artist", id, artist.starred == null) }
      DownloadButton(songs)
      IconButton(I.more, "More") { if (songs.isNotEmpty()) Ui.menu = Menu(songs) }
    }
  }
}

@Composable
private fun Tiles(albums: List<Album>, tag: String) = LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
  items(albums, key = { it.id }) { AlbumTile(it, tag, Modifier.width(148.dp), if (it.year > 0) "${it.year}" else count(it.songCount, "song")) }
}

@Composable
fun GenreScreen(name: String) {
  val albums = library("genre albums", name) { albums("a.id IN (SELECT albumId FROM songs WHERE genre = ? COLLATE NOCASE)", listOf(name), AlbumSort.YEAR) }.value.orEmpty()
  val songs = library("genre songs", name) { songs(SongQuery("s.genre = ? COLLATE NOCASE", listOf(name), "s.artist COLLATE NOCASE, s.album COLLATE NOCASE, ${Library.IN_ALBUM}")) }.value.orEmpty()
  val selection = rememberSelection(songs)
  Column(Modifier.fillMaxSize()) {
    if (selection.on) SelectionBar(selection, songs) else Title(name, back = true) { DownloadButton(songs) }
    SongList(songs, selection, detail = { listOfNotNull(it.artist, it.album).joinToString(" · ") }) {
      item { PlayRow(songs, Modifier.padding(top = 6.dp)) }
      if (albums.isNotEmpty()) item { Heading("Albums"); Tiles(albums, "genre") }
      item { Heading("Songs") }
    }
  }
}

@Composable
fun PlaylistScreen(id: String, tag: String) {
  val nav = LocalNav.current
  val haptic = LocalHapticFeedback.current
  val p = library("playlist", id) { playlists("id = ?", id).firstOrNull() }.value
  val stored = library("playlist songs", id) { playlistSongs(id) }.value
  val me = Repo.session.collectAsState().value?.server?.user
  val mine = p?.owner.equals(me, true)
  // Each row keeps its number while it is dragged, since a song can be there twice.
  var rows by remember { mutableStateOf<List<IndexedValue<Song>>>(emptyList()) }
  LaunchedEffect(stored) { if (stored != null) rows = stored.withIndex().toList() }
  val songs = rows.map { it.value }
  val selection = rememberSelection(stored)
  var editing by remember { mutableStateOf(false) }
  var deleting by remember { mutableStateOf(false) }
  val list = rememberLazyListState()
  val order = rememberReorderableLazyListState(list) { from, to ->
    rows = rows.toMutableList().apply { val a = indexOfFirst { it.index == from.key }; val b = indexOfFirst { it.index == to.key }; if (a >= 0 && b >= 0) add(b, removeAt(a)) }
    haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
  }
  Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = LocalChrome.current + 12.dp)) {
      item("head") {
        Box { Backdrop(p?.coverArt, Modifier.matchParentSize()); Column(Modifier.statusBarsPadding().padding(top = 60.dp, bottom = 12.dp)) {
          Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(p?.coverArt, Modifier.size(128.dp).flying("$tag:$id", page = true))
            Column(Modifier.weight(1f).padding(start = 18.dp)) {
              Text(p?.name.orEmpty(), Modifier.semantics { heading() }, style = T.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
              Text("${count(songs.size, "song")}, ${length(songs.sumOf { it.duration })}", style = T.small, color = c.soft)
              if (p != null && (!mine || p.public)) Text(if (!mine) "By ${p.owner}" else "Visible to everyone on the server", style = T.small, color = c.soft)
            }
          }
          if (!p?.comment.isNullOrBlank()) Prose(p!!.comment!!, Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp))
          PlayRow(songs, Modifier.padding(top = 18.dp))
        } }
      }
      if (stored?.isEmpty() == true) item("none") { Empty("Nothing in here yet", "Add songs from their menu, or mark several and use the plus.") }
      itemsIndexed(rows, key = { _, r -> r.index }) { i, r ->
        ReorderableItem(order, r.index, enabled = mine) { held ->
          val lift by animateFloatAsState(if (held) 1f else 0f, settle(), label = "lift")
          Box(Modifier.graphicsLayer { scaleX = 1 + 0.02f * lift; scaleY = scaleX }.background(androidx.compose.ui.graphics.lerp(c.background, c.secondary, lift), RoundedCornerShape(10.dp))) {
            SongRow(r.value, marked = if (selection.on) i in selection.rows else null, from = if (mine) From.List(id, i) else null, onLong = { selection.flip(i) }, handle = if (!mine) null else {
              {
                Box(Modifier.size(44.dp).draggableHandle(onDragStarted = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }, onDragStopped = {
                  if (rows.map { it.value.id } != stored?.map { it.id }) Actions.setPlaylistSongs(id, rows.map { it.value.id })
                }).semantics { contentDescription = "Move ${r.value.title}" }, Alignment.Center) { Ico(I.grip, size = 18.dp, color = c.soft) }
              }
            }) { if (selection.on) selection.flip(i) else Playback.play(songs, picked = i) }
          }
        }
      }
    }
    if (!selection.on) TopBar(p?.name.orEmpty(), list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 260) {
      DownloadButton(songs)
      if (mine) IconButton(I.edit, "Edit", size = 20.dp) { editing = true }
      if (mine) IconButton(I.delete, "Delete the playlist", size = 20.dp) { deleting = true }
      IconButton(I.more, "More") { if (songs.isNotEmpty()) Ui.menu = Menu(songs) }
    }
    SelectionBar(selection, songs, onRemove = if (mine) { chosen -> removeFromPlaylist(id, chosen) } else null)
  }
  if (deleting) Confirm("Delete ${p?.name}?", "It disappears from the server. The songs stay.", "Delete", { deleting = false }) { Actions.deletePlaylist(id); nav.popBackStack() }
  if (editing && p != null) Sheet({ editing = false }, "Edit playlist") { close ->
    var name by remember { mutableStateOf(p.name) }
    var comment by remember { mutableStateOf(p.comment.orEmpty()) }
    var public by remember { mutableStateOf(p.public) }
    Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(14.dp)) { Field(name, { name = it }, "Name"); Field(comment, { comment = it }, "Description", single = false) }
    Toggle("Visible to everyone on the server", public) { public = it }
    Button("Save", Modifier.padding(20.dp, 10.dp).fillMaxWidth(), enabled = name.isNotBlank()) { close { Actions.editPlaylist(id, name.trim(), comment.trim(), public) } }
  }
}

// Smart playlists

@Composable
fun SmartScreen(id: String) {
  val nav = LocalNav.current
  val smart = library("smart one", id) { smarts().find { it.id == id } }.value
  // A random order holds while the screen is open: the list is read once for each set of rules.
  val songs = remember(smart) { mutableStateOf<List<Song>?>(null) }
  LaunchedEffect(smart) { if (smart != null) songs.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Repo.library.songs(smart.query()) }.getOrDefault(emptyList()) } }
  val found = songs.value.orEmpty()
  val selection = rememberSelection(found)
  var deleting by remember { mutableStateOf(false) }
  Column(Modifier.fillMaxSize()) {
    if (selection.on) SelectionBar(selection, found) else Title(smart?.name.orEmpty(), back = true) {
      DownloadButton(found)
      IconButton(I.edit, "Edit the rules", size = 20.dp) { nav.open(RulesRoute(id)) }
      IconButton(I.delete, "Delete", size = 20.dp) { deleting = true }
    }
    SongList(found, selection, detail = { listOfNotNull(it.artist, it.album).joinToString(" · ") }) {
      item { Text("${count(found.size, "song")}, ${length(found.sumOf { it.duration })}", Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = T.small, color = c.soft); PlayRow(found, Modifier.padding(top = 8.dp, bottom = 10.dp)) }
      if (songs.value?.isEmpty() == true) item { Empty("No song fits these rules", "Loosen one of them.", action = "Edit the rules") { nav.open(RulesRoute(id)) } }
    }
  }
  if (deleting) Confirm("Delete ${smart?.name}?", "Only the rules are deleted. The songs stay.", "Delete", { deleting = false }) { nav.popBackStack(); Repo.scope.launch { Repo.library.deleteSmart(id); Repo.changed() } }
}

@Composable
fun RulesScreen(id: String?) {
  val nav = LocalNav.current
  var smart by remember { mutableStateOf(Smart(id ?: UUID.randomUUID().toString().take(8), "", Rule(rules = listOf(Rule())))) }
  val saved by library("smart one", id) { if (id == null) null else smarts().find { it.id == id } }
  LaunchedEffect(saved) { saved?.let { smart = it } }
  val n by library("smart count", smart) { songs(smart.query()).size }
  var sorting by remember { mutableStateOf(false) }
  Column(Modifier.fillMaxSize().imePadding()) {
    Title(if (id == null) "New smart playlist" else "Edit rules", back = true)
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 20.dp)) {
      item { Field(smart.name, { smart = smart.copy(name = it) }, "Name", Modifier.padding(horizontal = 20.dp), "Late jazz", action = ImeAction.Done) }
      item { Heading("Songs where"); Group(smart.root, 0) { smart = smart.copy(root = it) } }
      item {
        Heading("Order")
        Line("Sort by", hint = smart.sort.label, right = { Ico(I.right, size = 18.dp, color = c.soft) }) { sorting = true }
        if (smart.sort != SmartSort.RANDOM) Toggle("Largest or latest first", smart.desc) { smart = smart.copy(desc = it) }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
          Text("Up to", Modifier.weight(1f)); Field(if (smart.limit == 0) "" else "${smart.limit}", { t -> smart = smart.copy(limit = t.filter(Char::isDigit).take(4).toIntOrNull() ?: 0) }, "Number of songs", Modifier.width(110.dp), "All", showLabel = false, keyboard = KeyboardType.Number, action = ImeAction.Done)
        }
      }
    }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = LocalChrome.current + 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
      Text(n?.let { count(it, "song") + if (it == 1) " fits" else " fit" }.orEmpty(), Modifier.weight(1f), style = T.figures, color = c.soft)
      Button("Save", enabled = smart.name.isNotBlank()) {
        val s = smart.copy(name = smart.name.trim())
        Repo.scope.launch { Repo.library.saveSmart(s); Repo.changed() }
        nav.popBackStack()
        if (id == null) nav.open(SmartRoute(s.id))
      }
    }
  }
  if (sorting) Choice("Sort by", SmartSort.entries.map { Triple(it, it.label, null) }, smart.sort, { sorting = false }) { smart = smart.copy(sort = it) }
}

@Composable
private fun Group(g: Rule, depth: Int, onChange: (Rule) -> Unit) {
  val rules = g.rules.orEmpty()
  fun put(i: Int, r: Rule?) = onChange(g.copy(rules = rules.toMutableList().apply { if (r == null) removeAt(i) else this[i] = r }))
  Column(Modifier.padding(horizontal = if (depth == 0) 20.dp else 0.dp).animateContentSize(settle()), Arrangement.spacedBy(10.dp)) {
    Segments(listOf(true to "All of these fit", false to "Any of these fits"), g.all) { onChange(g.copy(all = it)) }
    rules.forEachIndexed { i, r ->
      Column(Modifier.background(if (depth == 0) c.card else c.secondary, RoundedCornerShape(14.dp)).padding(12.dp)) {
        if (r.rules != null) {
          Group(r, depth + 1) { put(i, it) }
          Text("Remove this group", Modifier.press { put(i, null) }.padding(vertical = 8.dp), style = T.small, color = c.soft)
        } else Condition(r, { put(i, it) }) { put(i, null) }
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Chip("Add a rule", false, icon = I.add) { onChange(g.copy(rules = rules + Rule())) }
      if (depth == 0) Chip("Add a group", false, icon = I.add) { onChange(g.copy(rules = rules + Rule(rules = listOf(Rule()), all = false))) }
    }
  }
}

@Composable
private fun Condition(r: Rule, onChange: (Rule) -> Unit, onRemove: () -> Unit) {
  var picking by remember { mutableStateOf(0) }
  val kind = r.field.kind
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) { Chip(r.field.label, false) { picking = 1 }; Chip(r.op.label, false) { picking = 2 } }
    IconButton(I.close, "Remove this rule", size = 18.dp, box = 40.dp, color = c.soft, onClick = onRemove)
  }
  if (kind != org.foxgirls.tenko.data.Kind.FLAG && r.op != Op.NEVER) Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    val type = if (kind == org.foxgirls.tenko.data.Kind.TEXT) KeyboardType.Text else KeyboardType.Number
    Field(r.value, { onChange(r.copy(value = it)) }, "Value", Modifier.weight(1f), if (kind == org.foxgirls.tenko.data.Kind.DATE) "Days" else if (kind == org.foxgirls.tenko.data.Kind.NUMBER) "Number" else "Text", showLabel = false, keyboard = type, action = ImeAction.Done)
    if (r.op == Op.BETWEEN) { Text("and", color = c.soft); Field(r.to, { onChange(r.copy(to = it)) }, "Upper value", Modifier.weight(1f), "Number", showLabel = false, keyboard = type, action = ImeAction.Done) }
  }
  if (picking == 1) Choice("What to look at", org.foxgirls.tenko.data.Field.entries.map { Triple(it, it.label, null) }, r.field, { picking = 0 }) { f ->
    onChange(if (f.kind == kind) r.copy(field = f) else Rule(f, Op.entries.first { f.kind in it.kinds }))
  }
  if (picking == 2) Choice(r.field.label, Op.entries.filter { kind in it.kinds }.map { Triple(it, it.label, null) }, r.op, { picking = 0 }) { onChange(r.copy(op = it)) }
}

// Radio

@Composable
fun RadioScreen() {
  var attempt by remember { mutableIntStateOf(0) }
  val r by remote("stations", attempt = attempt) { stations() }
  var editing by remember { mutableStateOf<Station?>(null) }
  var deleting by remember { mutableStateOf<Station?>(null) }
  val now = LocalCurrent.current
  fun save(work: Api.() -> Unit) = Repo.scope.launch { try { Repo.api.work() } catch (e: Exception) { Repo.say(e) }; kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { attempt++ } }
  Column(Modifier.fillMaxSize()) {
    Title("Radio", back = true) { IconButton(I.add, "Add a station") { editing = Station("") } }
    val stations = r.data
    when {
      stations == null && r.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner() }
      stations == null -> Empty(if (r.offline) "No connection" else "The stations cannot be read", if (r.offline) "Stations are kept on the server." else r.error.orEmpty(), action = "Try again") { attempt++ }
      stations.isEmpty() -> Empty("No stations yet", "Add the address of a stream. It is kept on your server.", action = "Add a station") { editing = Station("") }
      else -> LazyColumn(contentPadding = PaddingValues(bottom = LocalChrome.current)) {
        items(stations, key = { it.id }) { s ->
          val here = now.id == s.asSong().id
          Line(s.name, Modifier.animateItem(), s.streamUrl.removePrefix("https://").removePrefix("http://"), I.radio, onLong = { editing = s }, right = {
            Row(verticalAlignment = Alignment.CenterVertically) { if (here) Bars(now.playing); IconButton(I.edit, "Edit ${s.name}", size = 18.dp, color = c.soft) { editing = s } }
          }) { Playback.play(listOf(s.asSong())) }
        }
      }
    }
  }
  editing?.let { s ->
    Sheet({ editing = null }, if (s.id.isEmpty()) "Add a station" else s.name) { close ->
      var name by remember { mutableStateOf(s.name) }
      var url by remember { mutableStateOf(s.streamUrl) }
      val ok = name.isNotBlank() && url.trim().startsWith("http")
      Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(14.dp)) { Field(name, { name = it }, "Name"); Field(url, { url = it }, "Address of the stream", hint = "https://", keyboard = KeyboardType.Uri, action = ImeAction.Done) }
      Row(Modifier.padding(20.dp, 16.dp), Arrangement.spacedBy(12.dp)) {
        if (s.id.isNotEmpty()) Button("Delete", Modifier.weight(1f), Tone.SECONDARY) { close { deleting = s } }
        Button("Save", Modifier.weight(1f), enabled = ok) { close { save { saveStation(s.id.ifEmpty { null }, name.trim(), url.trim()) } } }
      }
    }
  }
  deleting?.let { s -> Confirm("Delete ${s.name}?", "It is removed from your server.", "Delete", { deleting = null }) { save { deleteStation(s.id) } } }
}
