package org.foxgirls.tenko.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.foxgirls.tenko.data.AlbumSort
import org.foxgirls.tenko.data.HomeRow
import org.foxgirls.tenko.data.Library
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.SongQuery
import org.foxgirls.tenko.engine.Actions
import org.foxgirls.tenko.engine.Playback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How many albums or songs a row of the first screen shows when it is opened */
private const val MANY = 100

private fun Library.albumsOf(row: HomeRow) = when (row) {
  HomeRow.SHELF -> shelf()
  HomeRow.RECENT -> albums("a.played > 0", sort = AlbumSort.PLAYED, limit = MANY)
  HomeRow.ADDED -> albums(sort = AlbumSort.ADDED, limit = MANY)
  HomeRow.MOST -> albums("a.playCount > 0", sort = AlbumSort.PLAYS, limit = MANY)
  HomeRow.FORGOTTEN -> albums("COALESCE(a.played, 0) < ?", listOf(System.currentTimeMillis() - 60L * 86_400_000), AlbumSort.RANDOM, limit = MANY)
  HomeRow.MIXES, HomeRow.SONGS -> emptyList()
}

/** A row of the first screen, or one of its mixes, on a page of its own with everything that can be done with its music. */
@Composable
fun CollectionScreen(row: HomeRow, mix: String) {
  val title = mix.ifEmpty { row.label }
  val listed = row == HomeRow.SONGS || row == HomeRow.MIXES
  // Asked once: a random order must not change under the finger.
  val found by produceState<Pair<List<org.foxgirls.tenko.data.Album>, List<Song>>?>(null, row, mix) {
    value = withContext(Dispatchers.IO) {
      runCatching {
        val l = Repo.library
        val albums = l.albumsOf(row)
        val songs = when (row) {
          HomeRow.SONGS -> l.songs(SongQuery("s.playCount > 0 OR s.starred > 0", order = "s.playCount DESC, s.starred DESC", limit = MANY))
          HomeRow.MIXES -> l.mixes().firstOrNull { it.name == mix }?.let { l.songs(it.query) }.orEmpty()
          else -> emptyList()
        }
        albums to songs
      }.getOrDefault(emptyList<org.foxgirls.tenko.data.Album>() to emptyList())
    }
  }
  val albums = found?.first.orEmpty()
  val songs = found?.second.orEmpty()
  val any = albums.isNotEmpty() || songs.isNotEmpty()

  fun all(use: (List<Song>) -> Unit) {
    Repo.scope.launch {
      val list = runCatching { if (listed) songs else albums.flatMap { Repo.library.albumSongs(it.id) }.take(Playback.LIMIT) }.getOrDefault(emptyList())
      withContext(Dispatchers.Main) { if (list.isNotEmpty()) use(list) }
    }
  }
  val bar = @Composable {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
      IconButton(I.playback, "Play all", size = 26.dp, box = 52.dp, color = c.primary, enabled = any) { all { Playback.play(it) } }
      IconButton(I.shuffle, "Shuffle all", box = 52.dp, enabled = any) { all { Playback.play(it, shuffle = true) } }
      IconButton(I.queueNext, "Play next", box = 52.dp, enabled = any) { all { Actions.queueNext(it) } }
      IconButton(I.queue, "Add to the queue", box = 52.dp, enabled = any) { all { Actions.queueLast(it) } }
      IconButton(I.mix, "Mix from these", box = 52.dp, enabled = any) { all { Actions.radio(it.random()) } }
    }
  }

  Column(Modifier.fillMaxSize()) {
    if (listed) {
      val selection = rememberSelection(songs)
      if (selection.on) SelectionBar(selection, songs) else Title(title, back = true)
      SongList(songs, selection, detail = { listOfNotNull(it.artist, it.album).joinToString(" · ") }) { item { bar() } }
    } else {
      Title(title, back = true)
      LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = LocalChrome.current + 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) { bar() }
        items(albums, key = { it.id }) { AlbumTile(it, "all", play = true) }
      }
    }
  }
}
