package org.foxgirls.tenko.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.foxgirls.tenko.data.Album
import org.foxgirls.tenko.data.AlbumSort
import org.foxgirls.tenko.data.Artist
import org.foxgirls.tenko.data.HomeRow
import org.foxgirls.tenko.data.Library
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.SongQuery
import org.foxgirls.tenko.data.count
import org.foxgirls.tenko.engine.Actions
import org.foxgirls.tenko.engine.Media
import org.foxgirls.tenko.engine.Playback
import kotlin.math.absoluteValue
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

@Composable
fun AlbumTile(a: Album, tag: String, modifier: Modifier = Modifier, detail: String? = null, play: Boolean = false) {
  val nav = LocalNav.current
  Column(modifier.dimmed(blocked().artist(a.artistId)).press(onLong = { menuFor { albumSongs(a.id) } }) { nav.open(AlbumRoute(a.id, tag)) }) {
    Box {
      Cover(a.coverArt, Modifier.fillMaxWidth().aspectRatio(1f).flying("$tag:${a.id}"))
      if (play) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp)) { PlayButton(false, false, 40.dp, true) { Actions.playAlbum(a.id) } }
    }
    Text(a.name, Modifier.padding(top = 8.dp), style = T.body.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(detail ?: a.artist.orEmpty(), style = T.small, color = c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
}
/** Holding an album or a playlist opens the menu for all of its songs. */
fun menuFor(read: Library.() -> List<Song>) {
  Repo.scope.launch {
    val songs = runCatching { Repo.library.read() }.getOrDefault(emptyList())
    withContext(Dispatchers.Main) { if (songs.isNotEmpty()) Ui.menu = Menu(songs) }
  }
}

data class Mix(val name: String, val cover: String?, val query: SongQuery)

fun Library.mixes(): List<Mix> {
  val any = "RANDOM()"
  val out = ArrayList<Mix>()
  fun add(name: String, where: String, vararg args: Any) {
    val songs = songs(SongQuery(where, args.toList(), any, 1))
    if (songs.isNotEmpty()) out += Mix(name, songs[0].coverArt, SongQuery(where, args.toList(), any, 100))
  }
  add("Favourites", "s.starred > 0")
  genres().sortedByDescending { it.songs }.take(5).forEach { add(it.name, "s.genre = ? COLLATE NOCASE", it.name) }
  all("SELECT year / 10 * 10, COUNT(*) FROM songs WHERE year > 0 AND ${shown("lib")} GROUP BY 1 HAVING COUNT(*) >= 5 ORDER BY 2 DESC LIMIT 3") { it.getLong(0).toInt() }.forEach { add("The ${it}s", "s.year BETWEEN ? AND ?", it, it + 9) }
  add("Never played", "COALESCE(s.playCount, 0) = 0")
  return out
}

/** Three of the last albums, then some that have rested, the same ones all day. */
fun Library.shelf(): List<Album> {
  val last = albums("a.played > 0", sort = AlbumSort.PLAYED, limit = 3)
  val rest = albums().filter { a -> last.none { it.id == a.id } }.shuffled(Random(System.currentTimeMillis() / 86_400_000))
  return last + rest.take(8 - last.size)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Home() {
  val nav = LocalNav.current
  val s by settings()
  val sync by Repo.sync.collectAsStateWithLifecycle()
  val counts by library("counts") { counts() }
  val rows = s.home.filter { it.on }.map { it.row }
  // One question for all rows, so that the screen appears in one piece.
  val shelf by library("shelf") { shelf() }
  val mixes by library("mixes") { mixes() }
  val recent by library("recent") { albums("a.played > 0", sort = AlbumSort.PLAYED, limit = 20) }
  val added by library("added") { albums(sort = AlbumSort.ADDED, limit = 20) }
  val most by library("most") { albums("a.playCount > 0", sort = AlbumSort.PLAYS, limit = 20) }
  val old by library("forgotten") { albums("COALESCE(a.played, 0) < ?", listOf(System.currentTimeMillis() - 60L * 86_400_000), AlbumSort.RANDOM, limit = 20) }
  val songs by library("top songs") { songs(SongQuery("s.playCount > 0 OR s.starred > 0", order = "s.playCount DESC, s.starred DESC", limit = 8)) }

  Column(Modifier.fillMaxSize()) {
    Title("Tenko") {
      LibrariesButton()
      if (sync.running) Box(Modifier.size(46.dp), Alignment.Center) { Spinner(size = 18.dp) }
      if (sync.offline) IconButton(I.offline, "No connection. Try again", color = c.soft) { Repo.refresh(false) }
      // The player has this button too, but there is none while nothing plays.
      if (org.foxgirls.tenko.data.Feature.CONNECT in org.foxgirls.tenko.data.Repo.features.collectAsStateWithLifecycle().value) IconButton(I.devices, "Devices") { Ui.devices = true }
      IconButton(I.settings, "Settings") { nav.open(SettingsRoute()) }
    }
    PullToRefreshBox(false, { Repo.refresh(false) }, Modifier.weight(1f)) {
      LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalChrome.current + 16.dp)) {
        if (counts?.albums == 0) item { FirstSync() }
        else rows.forEachIndexed { i, row ->
          when (row) {
            HomeRow.SHELF -> shelf?.takeIf { it.isNotEmpty() }?.let { item("shelf") { Rise(i) { Column { Heading(row.label, open = { nav.open(CollectionRoute(row.name)) }); Shelf(it) } } } }
            HomeRow.MIXES -> mixes?.takeIf { it.isNotEmpty() }?.let { item("mixes") { Rise(i) { Column { Heading(row.label); Mixes(it) } } } }
            HomeRow.RECENT -> tiles(i, row, recent, nav)
            HomeRow.ADDED -> tiles(i, row, added, nav)
            HomeRow.MOST -> tiles(i, row, most, nav)
            HomeRow.FORGOTTEN -> tiles(i, row, old, nav)
            HomeRow.SONGS -> songs?.takeIf { it.isNotEmpty() }?.let { l ->
              item("songs") { Rise(i) { Column { Heading(row.label, open = { nav.open(CollectionRoute(row.name)) }); l.forEachIndexed { n, x -> SongRow(x) { Playback.play(l, picked = n) } } } } }
            }
          }
        }
        if (sync.error != null) item { Empty("The library is not up to date", sync.error!!, action = "Try again") { Repo.refresh(false) } }
      }
    }
  }
}

private fun androidx.compose.foundation.lazy.LazyListScope.tiles(i: Int, row: HomeRow, albums: List<Album>?, nav: androidx.navigation.NavHostController) {
  if (albums.isNullOrEmpty()) return
  item(row.name) {
    Rise(i) {
      Column {
        Heading(row.label, open = { nav.open(CollectionRoute(row.name)) })
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(albums, key = { it.id }) { AlbumTile(it, row.name, Modifier.width(140.dp), play = true) } }
      }
    }
  }
}

@Composable
private fun FirstSync() {
  val sync by Repo.sync.collectAsStateWithLifecycle()
  val hidden by library("off") { off.isNotEmpty() }
  if (hidden == true) return Empty("Nothing in the chosen libraries", "Others are switched off.", action = "Libraries") { Ui.libraries = true }
  Column(Modifier.fillMaxWidth().padding(20.dp, 24.dp)) {
    if (sync.running) Box(Modifier.fillMaxWidth().padding(vertical = 60.dp), Alignment.Center) { Spinner(c.lamp) }
    else Empty(if (sync.offline) "No connection" else "Nothing here yet", if (sync.offline) "The library is copied as soon as the server answers." else sync.error ?: "The server has no music, or has not scanned it yet.", action = "Try again") { Repo.refresh(true) }
  }
}

/** The lead of the first screen: records standing in the shelf with their obi. */
@Composable
private fun Shelf(albums: List<Album>) {
  val nav = LocalNav.current
  BoxWithConstraints(Modifier.padding(top = 6.dp)) {
    val all = maxWidth
    val size = minOf(maxWidth * 0.74f, 340.dp, (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.55f).dp)
    val state = rememberPagerState { albums.size }
    Column {
      HorizontalPager(state, contentPadding = PaddingValues(start = 20.dp, end = maxOf(20.dp, all - size - 20.dp)), pageSize = PageSize.Fixed(size), pageSpacing = 14.dp, key = { albums[it].id }) { n ->
        val a = albums[n]
        val off = { (state.currentPage - n + state.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f) }
        Column(Modifier.dimmed(blocked().artist(a.artistId)).press(onLong = { menuFor { albumSongs(a.id) } }) { nav.open(AlbumRoute(a.id, "shelf")) }) {
          Box(Modifier.size(size).graphicsLayer { val k = 1 - 0.06f * off(); scaleX = k; scaleY = k; alpha = 1 - 0.35f * off() }) {
            Box(Modifier.flying("shelf:${a.id}")) {
              Cover(a.coverArt, Modifier.fillMaxSize())
              Obi(a.coverArt, a.name, if (a.year > 0) "${a.year}" else "", a.suffix?.uppercase().orEmpty())
            }
            Box(Modifier.align(Alignment.BottomEnd).padding(10.dp)) { PlayButton(false, false, 48.dp, true) { Actions.playAlbum(a.id) } }
          }
        }
      }
      val a = albums[state.currentPage.coerceIn(0, albums.size - 1)]
      androidx.compose.animation.Crossfade(a, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp), label = "shelf") {
        Column(Modifier.fillMaxWidth()) {
          Text(it.name, style = T.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(it.artist.orEmpty(), color = c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}

@Composable
private fun Mixes(list: List<Mix>) {
  val nav = LocalNav.current
  LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
  items(list, key = { it.name }) { m ->
    Box(Modifier.size(118.dp).press(label = "Open the mix ${m.name}") { nav.open(CollectionRoute(HomeRow.MIXES.name, m.name)) }) {
      val fill = tint(m.cover).fill
      Cover(m.cover, Modifier.fillMaxSize())
      Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(fill, androidx.compose.foundation.shape.RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp)).padding(horizontal = 9.dp, vertical = 6.dp)) {
        Text(m.name, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = inkOn(fill), maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
        PlayButton(false, false, 36.dp, true) {
          Repo.scope.launch { val songs = runCatching { Repo.library.songs(m.query) }.getOrDefault(emptyList()); withContext(Dispatchers.Main) { Playback.play(songs) } }
        }
      }
    }
  }
  }
}

// Library

private enum class Shelfs(val label: String) { ALBUMS("Albums"), ARTISTS("Artists"), SONGS("Songs"), GENRES("Genres"), STARRED("Favourites"), DOWNLOADS("Downloads") }
private enum class SongSort(val label: String, val sql: String) {
  TITLE("Title", "s.title COLLATE NOCASE"), ARTIST("Artist", "s.artist COLLATE NOCASE, s.album COLLATE NOCASE, s.disc, s.track"), ADDED("Date added", "s.created DESC"), PLAYS("Times played", "s.playCount DESC"),
  PLAYED("Last played", "s.played DESC"), RATING("Rating", "s.rating DESC, s.title COLLATE NOCASE"), YEAR("Year", "s.year DESC, s.album COLLATE NOCASE, s.disc, s.track"), LENGTH("Length", "s.duration DESC"),
}

@Composable
fun LibraryScreen(first: String) {
  var tab by rememberSaveable { mutableStateOf(Shelfs.entries.find { it.name == first } ?: Shelfs.ALBUMS) }
  val n = library("counts") { counts() }.value ?: Library.Counts()
  Column(Modifier.fillMaxSize()) {
    Title("Library") {
      val nav = LocalNav.current
      // The name of the library gives way to the title and the three buttons.
      LibrariesButton((androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 294).coerceIn(60, 150).dp)
      IconButton(I.play, "Play the whole library", enabled = n.songs > 0) { Actions.playLibrary(false) }
      IconButton(I.shuffle, "Shuffle the whole library", enabled = n.songs > 0) { Actions.playLibrary(true) }
      IconButton(I.radio, "Radio stations") { nav.open(RadioRoute) }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
      for (t in Shelfs.entries) Chip(t.label, t == tab, detail = when (t) { Shelfs.ALBUMS -> n.albums; Shelfs.ARTISTS -> n.artists; Shelfs.SONGS -> n.songs; Shelfs.GENRES -> n.genres; Shelfs.STARRED -> n.starred; Shelfs.DOWNLOADS -> n.downloads }.let { "$it" }) { tab = t }
    }
    androidx.compose.animation.Crossfade(tab, Modifier.weight(1f), label = "library") {
      when (it) {
        Shelfs.ALBUMS -> Albums()
        Shelfs.ARTISTS -> Artists()
        Shelfs.SONGS -> Songs("all", "1", null)
        Shelfs.GENRES -> Genres()
        Shelfs.STARRED -> Starred()
        Shelfs.DOWNLOADS -> Downloads()
      }
    }
  }
}

@Composable
private fun SortBar(label: String, flip: (() -> Unit)? = null, onSort: () -> Unit, right: @Composable RowScope.() -> Unit = {}) = Row(Modifier.fillMaxWidth().height(46.dp).padding(start = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
  Row(Modifier.press(onClick = onSort).padding(horizontal = 8.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Ico(I.sort, size = 16.dp, color = c.soft); Text(label, style = T.small.copy(fontWeight = FontWeight.Medium)) }
  if (flip != null) Text("Reverse", Modifier.press(onClick = flip).padding(horizontal = 8.dp, vertical = 6.dp), style = T.small, color = c.soft)
  Spacer(Modifier.weight(1f))
  right()
}

@Composable
private fun Albums() {
  val s by settings()
  var sorting by remember { mutableStateOf(false) }
  val albums = library("albums", s.albumSort, s.albumFlip) { albums(sort = s.albumSort, flip = s.albumFlip) }.value ?: return Box(Modifier.fillMaxSize())
  if (albums.isEmpty()) return FirstSync()
  Column {
    SortBar(s.albumSort.label, { change { it.copy(albumFlip = !it.albumFlip) } }, { sorting = true }) {
      IconButton(if (s.grid) I.list else I.grid, if (s.grid) "Show as a list" else "Show as a grid", size = 18.dp, color = c.soft) { change { it.copy(grid = !it.grid) } }
    }
    Box(Modifier.weight(1f)) {
      val names = remember(albums, s.albumSort) { when (s.albumSort) { AlbumSort.NAME -> albums.map { it.name }; AlbumSort.ARTIST -> albums.map { it.artist.orEmpty() }; else -> emptyList() } }
      if (s.grid) {
        val grid = rememberLazyGridState()
        AlbumGrid(albums, "grid", grid)
        Letters(names, 0.dp) { grid.scrollToItem(it) }
      } else {
        val list = rememberLazyListState()
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = LocalChrome.current + 12.dp)) { items(albums, key = { it.id }) { AlbumRow(it, "grid") } }
        Letters(names, 0.dp) { list.scrollToItem(it) }
      }
    }
  }
  if (sorting) Choice("Sort albums by", AlbumSort.entries.map { Triple(it, it.label, null) }, s.albumSort, { sorting = false }) { v -> change { it.copy(albumSort = v, albumFlip = false) } }
}

@Composable
private fun AlbumGrid(albums: List<Album>, tag: String, state: androidx.compose.foundation.lazy.grid.LazyGridState = rememberLazyGridState()) =
  LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), state, PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = LocalChrome.current + 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
    itemsIndexed(albums, key = { _, a -> a.id }) { _, a -> AlbumTile(a, tag, Modifier.animateItem()) }
  }

@Composable
fun AlbumRow(a: Album, tag: String, detail: String? = null) {
  val nav = LocalNav.current
  Row(Modifier.fillMaxWidth().press(scale = 0.985f, onLong = { menuFor { albumSongs(a.id) } }) { nav.open(AlbumRoute(a.id, tag)) }.padding(horizontal = 20.dp, vertical = 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Cover(a.coverArt, Modifier.size(54.dp).flying("$tag:${a.id}"))
    Column(Modifier.weight(1f)) {
      Text(a.name, style = T.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(detail ?: listOfNotNull(a.artist, a.year.takeIf { it > 0 }?.toString()).joinToString(" · "), style = T.small, color = c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

@Composable
fun ArtistRow(a: Artist, tag: String, modifier: Modifier = Modifier) {
  val nav = LocalNav.current
  Row(modifier.fillMaxWidth().dimmed(blocked().artist(a.id)).press(scale = 0.985f) { nav.open(ArtistRoute(a.id, tag)) }.padding(horizontal = 20.dp, vertical = 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Cover(a.coverArt, Modifier.size(50.dp).flying("$tag:${a.id}"), round = true)
    Column(Modifier.weight(1f)) { Text(a.name, style = T.strong, maxLines = 1, overflow = TextOverflow.Ellipsis); if (a.albumCount > 0) Text(count(a.albumCount, "album"), style = T.small, color = c.soft) }
    if (a.starred != null) androidx.compose.material3.Icon(Solid.heart, "Favourite", Modifier.size(14.dp), c.soft)
  }
}

@Composable
private fun Artists() {
  var byCount by rememberSaveable { mutableStateOf(false) }
  var flip by rememberSaveable { mutableStateOf(false) }
  var sorting by remember { mutableStateOf(false) }
  val artists = library("artists", byCount, flip) { artists(byCount = byCount, flip = flip) }.value ?: return Box(Modifier.fillMaxSize())
  val list = rememberLazyListState()
  Column {
    SortBar(if (byCount) "Number of albums" else "Name", { flip = !flip }, { sorting = true })
    Box(Modifier.weight(1f)) {
      LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = LocalChrome.current + 12.dp)) { items(artists, key = { it.id }) { ArtistRow(it, "artists", Modifier.animateItem()) } }
      Letters(remember(artists, byCount) { if (byCount) emptyList() else artists.map { it.name } }, 0.dp) { list.scrollToItem(it) }
    }
  }
  if (sorting) Choice("Sort artists by", listOf(Triple(false, "Name", null), Triple(true, "Number of albums", null)), byCount, { sorting = false }) { byCount = it; flip = false }
}

@Composable
private fun Songs(key: String, where: String, empty: (@Composable () -> Unit)?) {
  var sort by rememberSaveable { mutableStateOf(if (key == "starred") SongSort.ADDED else SongSort.TITLE) }
  var sorting by remember { mutableStateOf(false) }
  val songs = library("songs $key", sort) { songs(SongQuery(where, order = sort.sql)) }.value ?: return Box(Modifier.fillMaxSize())
  if (songs.isEmpty() && empty != null) return empty()
  val selection = rememberSelection(songs)
  val list = rememberLazyListState()
  Column {
    if (selection.on) SelectionBar(selection, songs, false) else SortBar(sort.label, onSort = { sorting = true }) {
      // The whole library has its own buttons above.
      if (key != "all") IconButton(I.shuffle, "Shuffle all", size = 18.dp) { Playback.play(songs, shuffle = true) }
      if (key != "all") IconButton(I.playback, "Play all", size = 18.dp) { Playback.play(songs) }
    }
    Box(Modifier.weight(1f)) {
      SongList(songs, selection, list, detail = { listOfNotNull(it.artist, it.album).joinToString(" · ") }, edge = if (songs.size >= 40 && (sort == SongSort.TITLE || sort == SongSort.ARTIST)) 12.dp else 0.dp)
      Letters(remember(songs, sort) { when (sort) { SongSort.TITLE -> songs.map { it.title }; SongSort.ARTIST -> songs.map { it.artist.orEmpty() }; else -> emptyList() } }, 0.dp) { list.scrollToItem(it) }
    }
  }
  if (sorting) Choice("Sort songs by", SongSort.entries.map { Triple(it, it.label, null) }, sort, { sorting = false }) { sort = it }
}

@Composable
private fun Genres() {
  val nav = LocalNav.current
  val genres = library("genres") { genres() }.value ?: return Box(Modifier.fillMaxSize())
  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalChrome.current + 12.dp)) {
    items(genres, key = { it.name }) { g ->
      Row(Modifier.fillMaxWidth().press(scale = 0.985f) { nav.open(GenreRoute(g.name)) }.padding(horizontal = 20.dp, vertical = 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Cover(g.coverArt, Modifier.size(50.dp))
        Column { Text(g.name, style = T.strong); Text("${count(g.albums, "album")}, ${count(g.songs, "song")}", style = T.small, color = c.soft) }
      }
    }
  }
}

@Composable
private fun Starred() {
  val albums by library("starred albums") { albums("a.starred > 0") }
  val artists by library("starred artists") { artists("a.starred > 0") }
  var what by rememberSaveable { mutableStateOf("songs") }
  Column {
    Segments(listOf("songs" to "Songs", "albums" to "Albums", "artists" to "Artists"), what, Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) { what = it }
    val none = @Composable { Empty("No favourite $what yet", "Tap the heart on anything you like. It is kept on your server.") }
    when (what) {
      "songs" -> Songs("starred", "s.starred > 0", none)
      "albums" -> if (albums?.isEmpty() == true) none() else AlbumGrid(albums.orEmpty(), "starred")
      else -> if (artists?.isEmpty() == true) none() else LazyColumn(contentPadding = PaddingValues(bottom = LocalChrome.current)) { items(artists.orEmpty(), key = { it.id }) { ArtistRow(it, "starred") } }
    }
  }
}

@Composable
private fun Downloads() {
  val songs = library("downloads") { songs(SongQuery(order = "w.state = 'done', w.time DESC", join = "JOIN downloads w ON w.id = s.id", every = true)) }.value ?: return Box(Modifier.fillMaxSize())
  if (songs.isEmpty()) return Empty("Nothing downloaded", "Download albums, playlists or songs to hear them without a connection.")
  val open = songs.count { it.state != "done" }
  val progress by produceState(emptyMap<String, Int>(), open > 0) { while (open > 0) { value = Media.progress(); delay(700) } }
  val selection = rememberSelection(songs)
  var asking by remember { mutableStateOf(false) }
  val size by library("downloads size") { all("SELECT COALESCE(SUM(bytes), 0) FROM downloads") { it.getLong(0) }.first() }
  Column {
    if (selection.on) SelectionBar(selection, songs, false) { rows -> Actions.removeDownloads(rows.mapNotNull(songs::getOrNull)) }
    else Row(Modifier.fillMaxWidth().height(46.dp).padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(if (open > 0) "${count(open, "song")} to go" else "${count(songs.size, "song")}, ${bytes(size ?: 0)}", Modifier.weight(1f), style = T.small, color = c.soft)
      IconButton(I.shuffle, "Shuffle", size = 18.dp) { Playback.play(songs.filter { it.state == "done" }, shuffle = true) }
      IconButton(I.delete, "Remove all downloads", size = 18.dp) { asking = true }
    }
    SongList(songs, selection, detail = { s -> when (s.state) { "done" -> null; "failed" -> "Failed. Hold to try again"; "running" -> "${progress[s.id] ?: 0} %"; else -> "Waiting" } })
  }
  if (asking) Confirm("Remove all downloads?", "The songs stay on your server. ${bytes(size ?: 0)} become free on this phone.", "Remove", { asking = false }) { Media.removeAll() }
}

// Search

@Composable
fun SearchScreen() {
  var text by rememberSaveable { mutableStateOf("") }
  var asked by rememberSaveable { mutableStateOf("") }
  LaunchedEffect(text) { delay(90); asked = text.trim() }
  val found by library("search", asked) { search(asked) }
  val s by settings()
  val nav = LocalNav.current
  val keys = LocalSoftwareKeyboardController.current
  val focus = remember { FocusRequester() }
  fun keep() { if (asked.length > 1) change { it.copy(searches = (listOf(asked) + it.searches.filter { x -> !x.equals(asked, true) }).take(8)) } }
  val list = rememberLazyListState()
  LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) keys?.hide() }
  Column(Modifier.fillMaxSize()) {
    Title("Search")
    Field(text, { text = it }, "Search the library", Modifier.padding(horizontal = 20.dp, vertical = 4.dp).focusRequester(focus), "Songs, albums, artists", showLabel = false, action = ImeAction.Search, onAction = { keys?.hide(); keep() },
      leading = { Ico(I.search, size = 18.dp, color = c.soft) }, trailing = { if (text.isNotEmpty()) IconButton(I.close, "Clear", size = 18.dp, color = c.soft) { text = "" } })
    val f = found
    LazyColumn(Modifier.fillMaxSize().imePadding(), list, PaddingValues(top = 6.dp, bottom = LocalChrome.current + 12.dp)) {
      if (asked.isEmpty()) {
        if (s.searches.isNotEmpty()) item { Heading("Searched before", action = "Clear") { change { it.copy(searches = emptyList()) } } }
        items(s.searches) { q -> Line(q, icon = I.restore) { text = q } }
        if (s.searches.isEmpty()) item { Empty("Search your library", "It works on the phone's own copy, also without a connection.") }
      } else if (f != null) {
        if (f.songs.isEmpty() && f.albums.isEmpty() && f.artists.isEmpty()) item { Empty("Nothing found", "No song, album or artist has \"$asked\" in its name.") }
        if (f.artists.isNotEmpty()) { item { Heading("Artists") }; items(f.artists.take(4), key = { "r" + it.id }) { a -> Box(Modifier.animateItem()) { ArtistRow(a, "search") } } }
        if (f.albums.isNotEmpty()) item {
          Heading("Albums")
          LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(f.albums, key = { it.id }) { AlbumTile(it, "search", Modifier.width(124.dp)) } }
        }
        if (f.songs.isNotEmpty()) {
          item { Heading("Songs") }
          itemsIndexed(f.songs, key = { _, x -> "s" + x.id }) { i, x -> SongRow(x, Modifier.animateItem(), detail = listOfNotNull(x.artist, x.album).joinToString(" · ")) { keep(); keys?.hide(); Playback.play(f.songs, picked = i) } }
        }
      }
    }
  }
}

// Playlists

@Composable
fun PlaylistsScreen() {
  val nav = LocalNav.current
  val lists by library("playlists") { playlists() }
  val smart by library("smart") { smarts() }
  var making by remember { mutableStateOf(false) }
  Column(Modifier.fillMaxSize()) {
    Title("Playlists") { IconButton(I.add, "New playlist") { making = true } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalChrome.current + 12.dp)) {
      if (!smart.isNullOrEmpty()) {
        item { Heading("Smart playlists") }
        items(smart.orEmpty(), key = { "s" + it.id }) { x -> Line(x.name, Modifier.animateItem(), hint = "${x.sort.label}, ${if (x.limit > 0) "up to ${x.limit} songs" else "all that fit"}", icon = I.rules) { nav.open(SmartRoute(x.id)) } }
      }
      if (!lists.isNullOrEmpty()) {
        if (!smart.isNullOrEmpty()) item { Heading("On the server") }
        items(lists.orEmpty(), key = { it.id }) { p ->
          Row(Modifier.animateItem().fillMaxWidth().press(scale = 0.985f, onLong = { menuFor { playlistSongs(p.id) } }) { nav.open(PlaylistRoute(p.id, "lists")) }.padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Cover(p.coverArt, Modifier.size(58.dp).flying("lists:${p.id}"))
            Column(Modifier.weight(1f)) { Text(p.name, style = T.strong, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(count(p.songCount, "song") + if (p.duration > 0) ", ${length(p.duration)}" else "", style = T.small, color = c.soft) }
          }
        }
      }
      if (lists?.isEmpty() == true && smart?.isEmpty() == true) item { Empty("No playlists yet", "Collect songs by hand, or let rules do it.", action = "New playlist") { making = true } }
    }
  }
  if (making) Sheet({ making = false }, "New playlist") { close ->
    var name by remember { mutableStateOf("") }
    val create = { if (name.isNotBlank()) close { Actions.createPlaylist(name.trim(), emptyList()) } }
    Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
      Field(name, { name = it }, "Name", Modifier.weight(1f), "Name", showLabel = false, action = ImeAction.Done, onAction = create)
      Button("Create", enabled = name.isNotBlank(), onClick = create)
    }
    Line("Smart playlist", hint = "Fills itself by your rules", icon = I.rules) { close { nav.open(RulesRoute()) } }
  }
}
