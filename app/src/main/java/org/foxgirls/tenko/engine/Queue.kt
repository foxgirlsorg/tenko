package org.foxgirls.tenko.engine

import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import org.foxgirls.tenko.data.GainMode
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.log10
import kotlin.math.min
import kotlinx.serialization.Serializable

/** How many songs right after [current] were asked to play next and are still waiting. [keys] is the whole queue. */
fun waiting(keys: List<String?>, current: Int, asked: Set<String>): Int = keys.drop(current + 1).takeWhile { it in asked }.size

/** SMART adds songs like the ones around them. */
enum class Shuffle { OFF, ON, SMART }

/** The play queue. Its order lives in the player; the songs themselves are kept here by id. */
@UnstableApi
object Queue {
  val songs = ConcurrentHashMap<String, Song>()
  private val counter = AtomicLong(System.currentTimeMillis())
  @Volatile var mode = Shuffle.OFF
  val shuffled get() = mode != Shuffle.OFF
  /** More songs of the kind follow when it comes to an end. */
  @Volatile var radio = false
  /** The keys of the songs that were added to play next and have not had their turn. Only for the main thread. */
  private val asked = HashSet<String>()

  /** A song that had its turn is one like any other, also when the queue repeats. */
  fun started(m: MediaItem) { asked.remove(key(m)) }
  fun waiting(all: List<MediaItem>, current: Int) = waiting(all.map(::key), current, asked)

  fun item(song: Song, order: Double, key: String = counter.incrementAndGet().toString(36), added: Boolean = false): MediaItem {
    val id = song.id
    songs[id] = song
    val rg = song.replayGain
    val extras = Bundle().apply {
      putString("k", key)
      putDouble("o", order)
      if (added) putBoolean("s", true)
      putString("al", song.albumId)
      for ((k, v) in listOf("trackGain" to rg?.trackGain, "albumGain" to rg?.albumGain, "trackPeak" to rg?.trackPeak, "albumPeak" to rg?.albumPeak)) if (v != null) putDouble(k, v)
    }
    val radio = song.streamUrl
    val meta = MediaMetadata.Builder().setTitle(song.title).setArtist(song.artist).setAlbumTitle(song.album)
      .setArtworkUri(Covers.uri(song.coverArt)).setIsPlayable(true).setIsBrowsable(false)
      .setMediaType(if (radio != null) MediaMetadata.MEDIA_TYPE_RADIO_STATION else MediaMetadata.MEDIA_TYPE_MUSIC).setExtras(extras)
    if (song.duration > 0) meta.setDurationMs(song.duration * 1000L)
    if (song.track > 0) meta.setTrackNumber(song.track)
    return MediaItem.Builder().setMediaId(id).setUri(radio?.let { android.net.Uri.parse(it) } ?: Media.songUri(id)).setMediaMetadata(meta.build()).build()
  }

  private fun extras(m: MediaItem) = m.mediaMetadata.extras ?: Bundle.EMPTY
  fun key(m: MediaItem?): String? = m?.let { extras(it).getString("k") }
  fun order(m: MediaItem) = extras(m).getDouble("o")
  /** Whether smart shuffle put it there. */
  fun added(m: MediaItem) = extras(m).getBoolean("s")
  fun song(m: MediaItem?): Song? = m?.let { songs[it.mediaId] }
  fun items(p: Player): List<MediaItem> = List(p.mediaItemCount) { p.getMediaItemAt(it) }

  private fun reorder(m: MediaItem, order: Double): MediaItem {
    val e = Bundle(extras(m)).apply { putDouble("o", order) }
    return m.buildUpon().setMediaMetadata(m.mediaMetadata.buildUpon().setExtras(e).build()).build()
  }

  /** [to] is set before the player hears of the songs, since smart shuffle adds to them at once. */
  fun set(p: Player, list: List<Song>, index: Int, positionMs: Long, shuffle: Boolean, radio: Boolean, to: Shuffle) {
    var items = list.mapIndexed { i, s -> item(s, i.toDouble()) }
    var start = index
    mode = to
    this.radio = radio
    asked.clear()
    if (shuffle) {
      if (start < 0) start = items.indices.random()
      items = listOf(items[start]) + items.filterIndexed { i, _ -> i != start }.shuffled()
      start = 0
    }
    p.setMediaItems(items, start.coerceIn(0, maxOf(0, items.size - 1)), if (positionMs > 0) positionMs else C.TIME_UNSET)
    trim(items)
  }

  private fun trim(items: List<MediaItem>) = songs.keys.retainAll(items.mapTo(HashSet()) { it.mediaId })

  fun setShuffle(p: Player, to: Shuffle) {
    val before = mode
    if (to == before) return
    mode = to
    // The order stays as it is; only the songs in between are still to come.
    if (before == Shuffle.ON && to == Shuffle.SMART) return
    val on = shuffled
    val cur = p.currentMediaItemIndex
    if (p.mediaItemCount < 2) return
    val all = items(p)
    val now = all[cur]
    // What was asked to play next still does, in either order.
    val until = cur + waiting(all, cur)
    val next = all.subList(cur + 1, until + 1)
    val rest = all.filterIndexed { i, m -> i !in cur..until && !added(m) }
    val past = if (on) emptyList() else rest.filter { order(it) < order(now) }.sortedBy(::order)
    val after = if (on) rest.shuffled() else rest.filter { order(it) >= order(now) }.sortedBy(::order)
    // The current song stays where it is, so it plays on without a gap.
    p.replaceMediaItems(cur + 1, all.size, next + after)
    p.replaceMediaItems(0, cur, past)
  }

  /** Adds at the end, or with [next] after the current song and those that were added to play next before. [added] is for smart shuffle. */
  fun add(p: Player, list: List<Song>, next: Boolean, added: Boolean = false) {
    val all = items(p)
    if (next && all.isNotEmpty()) {
      val at = p.currentMediaItemIndex + waiting(all, p.currentMediaItemIndex)
      val from = order(all[at])
      val to = all.map(::order).filter { it > from }.minOrNull() ?: (from + 1)
      p.addMediaItems(at + 1, asked(list.mapIndexed { i, s -> item(s, from + (to - from) * (i + 1) / (list.size + 1)) }))
    } else {
      val last = all.maxOfOrNull(::order) ?: -1.0
      val items = list.mapIndexed { i, s -> item(s, last + 1 + i, added = added) }
      p.addMediaItems(if (next) asked(items) else items)
    }
  }
  /** Before they are added, since the first may have its turn at once. */
  private fun asked(items: List<MediaItem>) = items.onEach { m -> key(m)?.let(asked::add) }

  fun move(p: Player, from: Int, to: Int) {
    p.moveMediaItem(from, to)
    if (shuffled) return
    val all = items(p)
    val lo = all.getOrNull(to - 1)?.let(::order)
    val hi = all.getOrNull(to + 1)?.let(::order)
    val o = if (lo != null && hi != null) (lo + hi) / 2 else if (lo != null) lo + 1 else (hi ?: 1.0) - 1
    p.replaceMediaItem(to, reorder(all[to], o))
  }

  @Serializable private data class Entry(val id: String, val order: Double, val next: Boolean = false, val added: Boolean = false)
  @Serializable private data class Saved(val server: String, val shuffled: Boolean, val repeat: Int, val entries: List<Entry>, val songs: List<Song>, val smart: Boolean = false, val radio: Boolean = false)

  fun save(p: Player) {
    val all = items(p)
    val saved = Saved(Repo.serverId, shuffled, p.repeatMode, all.map { Entry(it.mediaId, order(it), key(it) in asked, added(it)) }, all.mapTo(LinkedHashSet()) { it.mediaId }.mapNotNull { songs[it] }, mode == Shuffle.SMART, radio)
    savePosition(p)
    writer.execute { runCatching { Config.write("queue.json", json.encodeToString(Saved.serializer(), saved)) } }
  }
  /** One thread, so that an older queue never overwrites a newer one. */
  private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()

  fun savePosition(p: Player) {
    Repo.prefs.setNumber("position", p.currentPosition)
    Repo.prefs.setNumber("index", p.currentMediaItemIndex.toLong())
  }

  private fun saved() = runCatching { json.decodeFromString(Saved.serializer(), Config.file("queue.json").readText()) }.getOrNull()?.takeIf { it.server == Repo.serverId }

  fun savedSong(): Song? = saved()?.let { q ->
    val id = q.entries.getOrNull(Repo.prefs.number("index").toInt())?.id
    q.songs.find { it.id == id }
  }

  /** Puts the last queue back, paused where it was. */
  fun restore(p: Player) {
    val q = saved() ?: return
    val byId = q.songs.associateBy { it.id }
    val items = q.entries.mapNotNull { e -> byId[e.id]?.let { item(it, e.order, added = e.added) }?.also { if (e.next) asked(listOf(it)) } }
    if (items.isEmpty()) return
    mode = if (q.smart) Shuffle.SMART else if (q.shuffled) Shuffle.ON else Shuffle.OFF
    radio = q.radio
    p.repeatMode = q.repeat
    p.setMediaItems(items, Repo.prefs.number("index").toInt().coerceIn(0, items.size - 1), Repo.prefs.number("position"))
  }

  /** ReplayGain in dB for one song of the timeline, by the user's settings. */
  fun gain(t: Timeline, index: Int): Double {
    val s = Config.settings
    if (s.gain == GainMode.OFF || index !in 0 until t.windowCount) return 0.0
    fun at(i: Int) = if (i in 0 until t.windowCount) extras(t.getWindow(i, Timeline.Window()).mediaItem) else Bundle.EMPTY
    val e = at(index)
    if (e.getString("al") == null) return 0.0
    val album = when (s.gain) {
      GainMode.ALBUM -> true
      GainMode.AUTO -> e.getString("al").let { it == at(index - 1).getString("al") || it == at(index + 1).getString("al") }
      else -> false
    }
    val first = if (album) "album" else "track"
    val other = if (album) "track" else "album"
    val which = if (e.containsKey("${first}Gain")) first else if (e.containsKey("${other}Gain")) other else null
    if (which == null) return (s.gainFallback + s.gainPreamp).toDouble()
    val g = e.getDouble("${which}Gain") + s.gainPreamp
    val peak = e.getDouble("${which}Peak", 0.0)
    return if (s.gainNoClipping && peak > 0) min(g, -20 * log10(peak)) else g
  }
}
