package org.foxgirls.tenko.engine

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import org.foxgirls.tenko.data.Feature
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.ServerException
import org.foxgirls.tenko.data.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Smart shuffle adds a song after this many of the user's own, and looks this far ahead. */
private const val EVERY = 3
private const val AHEAD = 12

/**
 * The places in the queue after which smart shuffle still has to add a song. [added] says of every place whether
 * it did so before. The [waiting] songs that were asked to play next stay together.
 */
fun gaps(added: List<Boolean>, current: Int, waiting: Int): List<Int> {
  if (current !in added.indices) return emptyList()
  val found = ArrayList<Int>()
  var own = 0
  for (i in current..minOf(added.lastIndex, current + AHEAD)) {
    own = if (added[i]) 0 else own + 1
    val last = i == added.lastIndex
    if (i < current + waiting || !(own >= EVERY || last && own > 0) || !last && added[i + 1]) continue
    found += i
    own = 0
  }
  return found
}

/** What is not in the queue yet, also not as the same song from another album. */
fun fresh(found: List<Song>, queue: List<Song>): List<Song> {
  fun name(s: Song) = "${s.title}\n${s.artist}".lowercase()
  val ids = queue.mapTo(HashSet()) { it.id }
  val names = queue.mapTo(HashSet(), ::name)
  return found.filter { ids.add(it.id) && names.add(name(it)) }
}

/** Songs that sound alike, for smart shuffle and for radio. */
@UnstableApi
object Similar {
  private fun fit(songs: List<Song>): List<Song> = Repo.blocked.value.let { b -> Repo.library.shown(songs.filter { !b.song(it) }) }

  /**
   * At least [least] songs like [seed]: by their sound if the server has compared it, as AudioMuse-AI does for Navidrome,
   * otherwise whatever it calls similar, and at last from the same shelves here. Blocks; throws when the server cannot be reached.
   */
  fun like(seed: Song, count: Int = 60, least: Int = 5): List<Song> {
    fun ask(work: () -> List<Song>) = try { fit(work().filter { it.id != seed.id }) } catch (e: ServerException) { emptyList() }
    if (Feature.SONIC in Repo.features.value) ask { Repo.api.sonicSimilar(seed.id, count) }.let { if (it.size >= least) return it }
    ask { Repo.api.similar(seed.id, count) }.let { if (it.size >= least) return it }
    return nearby(seed)
  }

  /** From the phone's own library, without the server. */
  fun nearby(seed: Song) = fit(Repo.library.mixFrom(seed))

  /** Songs by an artist and by others like them. Empty if the server knows none. */
  fun toArtist(id: String, count: Int = 60): List<Song> = try { fit(Repo.api.similar(id, count)) } catch (e: ServerException) { emptyList() }

  private var job: Job? = null

  /** Adds what smart shuffle or the radio needs for the songs to come. For the main thread. [told] when someone waits for it. */
  fun fill(p: Player, told: Boolean = false) {
    job?.cancel()
    val all = Queue.items(p)
    val now = p.currentMediaItemIndex
    val spots = if (Queue.mode == Shuffle.SMART) gaps(all.map(Queue::added), now, Queue.waiting(all, now)).map { all[it] } else emptyList()
    // Neither comes to an end, unless the queue is to repeat.
    val more = (Queue.radio || Queue.mode == Shuffle.SMART) && p.repeatMode == Player.REPEAT_MODE_OFF && all.size - now <= 5
    if (spots.isEmpty() && !more) return
    val end = all.takeLast(10).mapNotNull(Queue::song).filter { !it.isRadio }
    job = Repo.scope.launch {
      try {
        for (spot in spots) {
          val seed = Queue.song(spot)?.takeUnless { it.isRadio } ?: continue
          val found = like(seed, 40, 1)
          withContext(Dispatchers.Main) { insert(found, spot) }
        }
        // Everything like one song may be in the queue already. Then another one leads on.
        if (more) for (seed in end.shuffled().take(3)) {
          val found = like(seed)
          if (withContext(Dispatchers.Main) { extend(found) }) break
        }
      } catch (e: CancellationException) { throw e } catch (e: Exception) { if (told) Repo.say(e) }
    }
  }

  /** One of the closest, not always the same one. The queue may have moved on since it was asked for. */
  private fun insert(found: List<Song>, spot: MediaItem) {
    val p = PlayerService.instance?.player ?: return
    val all = Queue.items(p)
    val at = all.indexOfFirst { Queue.key(it) == Queue.key(spot) }
    if (Queue.mode != Shuffle.SMART || at < p.currentMediaItemIndex || all.getOrNull(at + 1)?.let(Queue::added) == true) return
    val song = fresh(found, all.mapNotNull(Queue::song)).take(8).randomOrNull() ?: return
    // Half a step behind the song it follows, so that the old order goes on from there.
    p.addMediaItem(at + 1, Queue.item(song, Queue.order(spot) + 0.5, added = true))
  }

  /** Returns whether that is enough. What smart shuffle adds leaves again with it; a radio keeps its songs. */
  private fun extend(found: List<Song>): Boolean {
    val p = PlayerService.instance?.player ?: return true
    if (p.mediaItemCount == 0 || !Queue.radio && Queue.mode != Shuffle.SMART) return true
    val songs = fresh(found, Queue.items(p).mapNotNull(Queue::song)).take(25)
    Queue.add(p, songs, false, added = !Queue.radio)
    return songs.isNotEmpty()
  }
}
