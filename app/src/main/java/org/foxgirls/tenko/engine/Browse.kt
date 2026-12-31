package org.foxgirls.tenko.engine

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import org.foxgirls.tenko.data.Album
import org.foxgirls.tenko.data.AlbumSort
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.allowed
import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.SongQuery
import org.foxgirls.tenko.data.count
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture

/** What other apps see: the library for Android Auto and Assistant, and the extra buttons. Read from the phone's copy, so it works offline. */
@UnstableApi
class Browse(private val service: PlayerService) : MediaLibrarySession.Callback {
  private fun <T> later(work: () -> T): ListenableFuture<T> = SettableFuture.create<T>().also { f ->
    Config.io.execute { try { f.set(work()) } catch (e: Exception) { f.setException(e) } }
  }

  private fun folder(id: String, title: String, subtitle: String? = null, cover: String? = null, type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED) =
    MediaItem.Builder().setMediaId(id).setMediaMetadata(
      MediaMetadata.Builder().setTitle(title).setSubtitle(subtitle).setArtworkUri(Covers.uri(cover, "s")).setIsBrowsable(true)
        .setIsPlayable(id.startsWith("album:") || id.startsWith("playlist:")).setMediaType(type).build(),
    ).build()

  private fun leaf(parent: String, s: Song) = MediaItem.Builder().setMediaId("in:$parent|${s.id}").setMediaMetadata(
    MediaMetadata.Builder().setTitle(s.title).setArtist(s.artist).setAlbumTitle(s.album).setSubtitle(s.artist)
      .setArtworkUri(Covers.uri(s.coverArt, "s")).setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build(),
  ).build()

  private fun album(a: Album) = folder("album:${a.id}", a.name, a.artist, a.coverArt, MediaMetadata.MEDIA_TYPE_ALBUM)

  /** The songs of an album, a playlist, the favourites or a search. */
  private fun songs(parent: String): List<Song> {
    val id = parent.substringAfter(':')
    return when (parent.substringBefore(':')) {
      "album" -> Repo.library.albumSongs(id)
      "playlist" -> Repo.library.playlistSongs(id)
      "starred" -> Repo.library.songs(SongQuery("s.starred > 0"))
      "random" -> Repo.library.songs(SongQuery(order = "RANDOM()", limit = 100))
      "search" -> Repo.library.search(id).songs
      else -> emptyList()
    }
  }

  private fun children(parent: String): List<MediaItem> = when (parent.substringBefore(':')) {
    "root" -> listOf(folder("recent:", "Recently added"), folder("playlists:", "Playlists"), folder("artists:", "Artists"), folder("starred:", "Favourites"))
    "recent" -> Repo.library.albums(sort = AlbumSort.ADDED, limit = 60).map(::album)
    "playlists" -> Repo.library.playlists().map { folder("playlist:${it.id}", it.name, count(it.songCount, "song"), it.coverArt, MediaMetadata.MEDIA_TYPE_PLAYLIST) }
    "artists" -> Repo.library.artists().map { folder("artist:${it.id}", it.name, count(it.albumCount, "album"), it.coverArt, MediaMetadata.MEDIA_TYPE_ARTIST) }
    "artist" -> Repo.library.albums("a.artistId = ?", listOf(parent.substringAfter(':')), AlbumSort.YEAR).map(::album)
    else -> songs(parent).map { leaf(parent, it) }
  }

  override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
    val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(PlayerService.LIKE).add(PlayerService.SHUFFLE).build()
    return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
  }

  override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
    when (command.customAction) {
      PlayerService.LIKE.customAction -> service.toggleStar()
      PlayerService.SHUFFLE.customAction -> service.shuffle()
      else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
    }
    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
  }

  override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
    Futures.immediateFuture(LibraryResult.ofItem(folder("root:", "Tenko"), params))

  override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> =
    Futures.immediateFuture(LibraryResult.ofItem(folder(mediaId, mediaId.substringBefore(':')), null))

  override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?) = later {
    try {
      LibraryResult.ofItemList(ImmutableList.copyOf(children(parentId).drop((page.toLong() * pageSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).take(pageSize)), params)
    } catch (e: Exception) {
      LibraryResult.ofError<ImmutableList<MediaItem>>(SessionError.ERROR_IO)
    }
  }

  override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> {
    Config.io.execute {
      val n = runCatching { songs("search:$query").size }.getOrDefault(0)
      session.notifySearchResultChanged(browser, query, n, params)
    }
    return Futures.immediateFuture(LibraryResult.ofVoid())
  }

  override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?) =
    onGetChildren(session, browser, "search:$query", page, pageSize, params)

  /** "Play X" from Assistant, a song in a list, or a whole album: the queue becomes all of its songs. */
  override fun onSetMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<MediaItemsWithStartPosition> = later {
    val first = items.singleOrNull()
    val spoken = first?.requestMetadata?.searchQuery
    val id = first?.mediaId.orEmpty()
    val parent = when {
      spoken != null -> if (spoken.isBlank()) "random:" else "search:$spoken"
      id.startsWith("in:") -> id.removePrefix("in:").substringBeforeLast('|')
      id.startsWith("album:") || id.startsWith("playlist:") -> id
      else -> null
    }
    if (parent == null) return@later MediaItemsWithStartPosition(resolve(items), startIndex, startPositionMs)
    val found = songs(parent)
    val picked = found.indexOfFirst { it.id == id.substringAfterLast('|') }
    val (list, kept) = allowed(found, picked, Repo.blocked.value::song)
    val at = kept.coerceAtLeast(0)
    Queue.mode = Shuffle.OFF
    Queue.radio = false
    MediaItemsWithStartPosition(list.mapIndexed { i, s -> Queue.item(s, i.toDouble()) }, at, startPositionMs)
  }

  override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
    later { resolve(items) }

  private fun resolve(items: List<MediaItem>): MutableList<MediaItem> {
    val ids = items.map { it.mediaId.substringAfterLast('|') }
    val known = runCatching { Repo.library.songsByIds(ids) }.getOrDefault(emptyList()).associateBy { it.id }
    return ids.mapIndexedNotNull { i, id -> (Queue.songs[id] ?: known[id])?.let { Queue.item(it, 1e6 + i) } }.toMutableList()
  }

  override fun onPlaybackResumption(session: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaItemsWithStartPosition> {
    val p = service.player
    if (p.mediaItemCount == 0) return Futures.immediateFailedFuture(UnsupportedOperationException())
    return Futures.immediateFuture(MediaItemsWithStartPosition(Queue.items(p), p.currentMediaItemIndex, p.currentPosition))
  }
}
