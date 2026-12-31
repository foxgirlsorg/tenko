package org.foxgirls.tenko.engine

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import org.foxgirls.tenko.data.Library
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.SongQuery
import org.foxgirls.tenko.data.count
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What can be done with songs, albums and playlists, from any screen or button. */
@OptIn(UnstableApi::class)
object Actions {
  private suspend fun main(work: () -> Unit) = withContext(Dispatchers.Main) { work() }
  private fun run(work: suspend () -> Unit) = Repo.scope.launch {
    try { work() } catch (e: CancellationException) { throw e } catch (e: Exception) { Repo.say(e) }
  }

  /** Shows the change at once and takes it back when the server refuses. [kind] is song, album or artist. */
  fun star(kind: String, id: String, on: Boolean) = run {
    suspend fun write(v: Boolean) {
      if (kind == "song") main { Playback.setStarred(id, v) }
      Repo.library.setStarred(kind, id, v)
      Repo.changed()
    }
    write(on)
    try { Repo.api.star(kind, id, on) } catch (e: Exception) { write(!on); throw e }
  }

  fun rate(kind: String, id: String, rating: Int, before: Int) = run {
    fun write(v: Int) { Repo.library.setRating(kind, id, v); Repo.changed() }
    write(rating)
    try { Repo.api.rate(id, rating) } catch (e: Exception) { write(before); throw e }
  }

  /** Shows the change at once and takes it back when the server refuses. */
  fun block(artist: String, on: Boolean) = run {
    val session = Repo.session.value ?: return@run
    val before = Repo.blocked.value.artists
    Repo.block(session, if (on) before + artist else before - artist)
    try { Repo.block(session, session.api.setArtistBlocked(artist, on)) } catch (e: Exception) { Repo.block(session, before); throw e }
    // Their songs leave the queue, except the one that is playing.
    if (on) main {
      val blocked = Repo.blocked.value
      val current = Playback.state.value.key
      Playback.remove(Playback.queue.value.filter { it.key != current && blocked.song(it.song) }.mapTo(HashSet()) { it.key })
    }
  }

  fun queueNext(songs: List<Song>) {
    Playback.add(songs, true)
    Repo.say(if (songs.size == 1) "Up next: ${songs[0].title}" else "${count(songs.size, "song")} play next")
  }
  fun queueLast(songs: List<Song>) {
    Playback.add(songs, false)
    Repo.say(if (songs.size == 1) "Added to the queue: ${songs[0].title}" else "${count(songs.size, "song")} added to the queue")
  }

  fun playAlbum(id: String, shuffle: Boolean = false) = run { Repo.library.albumSongs(id).let { main { Playback.play(it, shuffle = shuffle) } } }

  /** Everything, artist by artist in the order of their albums, or in any order. */
  fun playLibrary(shuffle: Boolean) = run {
    val order = if (shuffle) "RANDOM()" else "b.artist COLLATE NOCASE, b.year, b.name COLLATE NOCASE, ${Library.IN_ALBUM}"
    val songs = Repo.library.songs(SongQuery(order = order, limit = Playback.LIMIT, join = "LEFT JOIN albums b ON b.id = s.albumId"))
    if (songs.isEmpty()) return@run Repo.say("There are no songs yet.")
    main { Playback.play(songs, shuffle = shuffle) }
  }

  /** The song, then others like it, without an end. */
  fun radio(seed: Song) = run { tune(seed.title, listOf(seed) + like(seed)) }

  /** Songs by the artist and by others like them, without an end. */
  fun artistRadio(id: String, name: String) = run {
    val found = try { Similar.toArtist(id) } catch (e: IOException) { emptyList() }
    // Where the server knows no one like them, one of their own songs leads the way.
    val songs = if (found.size >= 5) found.shuffled() else Repo.library.songs(SongQuery("s.artistId = ?", listOf(id), "RANDOM()", 1)).firstOrNull()?.let { listOf(it) + like(it) }
    if (songs == null) Repo.say("There are no songs like this yet.") else tune(name, songs)
  }
  private fun like(seed: Song) = try { Similar.like(seed) } catch (e: IOException) { Similar.nearby(seed) }
  private suspend fun tune(name: String, songs: List<Song>) {
    main { Playback.play(songs, picked = 0, radio = true) }
    Repo.say("Radio from $name")
  }

  fun download(songs: List<Song>) {
    val new = songs.filter { !it.isRadio && it.state != "done" }
    if (new.isEmpty()) return Repo.say("Already downloaded")
    Media.download(new)
    Repo.say("Downloading ${count(new.size, "song")}")
  }
  fun removeDownloads(songs: List<Song>) {
    val have = songs.filter { it.state != null }
    Media.remove(have.map { it.id })
    Repo.say("${count(have.size, "download")} removed")
  }

  private suspend fun lists(work: () -> Unit) {
    try { work() } finally {
      runCatching { Repo.library.syncPlaylists(Repo.api) }
      Repo.changed()
    }
  }
  fun addToPlaylist(id: String, name: String, songs: List<Song>) = run {
    lists { Repo.api.addToPlaylist(id, songs.map { it.id }) }
    Repo.say("${count(songs.size, "song")} added to $name")
  }
  fun createPlaylist(name: String, songs: List<Song>) = run {
    lists { Repo.api.createPlaylist(name, songs.map { it.id }) }
    Repo.say("$name created")
  }
  fun editPlaylist(id: String, name: String, comment: String, public: Boolean) = run { lists { Repo.api.editPlaylist(id, name, comment, public) } }
  fun deletePlaylist(id: String) = run { lists { Repo.api.deletePlaylist(id) } }
  /** The new order shows immediately; the server follows, and what it says in the end counts. */
  fun setPlaylistSongs(id: String, songs: List<String>) = run {
    Repo.library.setPlaylistSongs(id, songs)
    Repo.changed()
    lists { Repo.api.setPlaylistSongs(id, songs) }
  }

  fun restoreQueue() = run {
    val q = Repo.api.playQueue()
    if (q == null || q.entry.isEmpty()) return@run Repo.say("There is no queue on the server.")
    main { Playback.resume(q.entry, q.entry.indexOfFirst { it.id == q.current }.coerceAtLeast(0), q.position) }
    Repo.say("Queue from ${q.changedBy ?: "the server"} restored")
  }
}
