package org.foxgirls.tenko.engine

import android.content.ComponentName
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.allowed
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class Trouble(val text: String) {
  OFFLINE("No connection. Downloaded songs still play."), FORMAT("This file cannot be played."), SERVER("The server did not deliver this song."), STATION("This station does not answer."),
}
data class Signal(val mime: String?, val rate: Int, val channels: Int, val bitrate: Int)
data class QueueItem(val key: String, val song: Song, /** By smart shuffle */ val added: Boolean = false)

data class PlayerState(
  val index: Int = -1,
  val count: Int = 0,
  /** Tells two copies of the same song in the queue apart. */
  val key: String? = null,
  val song: Song? = null,
  val playing: Boolean = false,
  /** Playing, or about to as soon as there is data */
  val wanted: Boolean = false,
  val buffering: Boolean = false,
  val position: Long = 0,
  val duration: Long = 0,
  /** When [position] was true, by the clock of [SystemClock.elapsedRealtime] */
  val at: Long = 0,
  val speed: Float = 1f,
  val seekable: Boolean = true,
  val repeat: Int = 0,
  val shuffle: Shuffle = Shuffle.OFF,
  val sleepAt: Long = 0,
  val sleepAfterTrack: Boolean = false,
  val casting: Boolean = false,
  val output: String = "speaker:",
  val gain: Double = 0.0,
  val streamTitle: String? = null,
  val error: Trouble? = null,
  val signal: Signal? = null,
  /** The other device that this is about, or the host of the session listened to; null for this phone. */
  val away: String? = null,
  /** Whether shuffle and repeat can be changed, which not every other device allows. */
  val canShuffle: Boolean = true,
  val canRepeat: Boolean = true,
) {
  fun now(): Long = (position + if (playing) ((SystemClock.elapsedRealtime() - at) * speed).toLong() else 0).coerceIn(0, if (duration > 0) duration else Long.MAX_VALUE)
}

/** The app's handle on the player. Call it on the main thread. */
@OptIn(UnstableApi::class)
object Playback {
  internal val mutableState = MutableStateFlow(PlayerState())
  internal val mutableQueue = MutableStateFlow<List<QueueItem>>(emptyList())
  val state: StateFlow<PlayerState> = mutableState.asStateFlow()
  val queue: StateFlow<List<QueueItem>> = mutableQueue.asStateFlow()

  private var controller: ListenableFuture<MediaController>? = null

  /** Runs [work] once the service is up, and starts it when needed. */
  private fun with(work: (PlayerService) -> Unit) {
    PlayerService.instance?.let { return work(it) }
    val c = Repo.context
    val f = controller?.takeUnless { it.isDone } ?: MediaController.Builder(c, SessionToken(c, ComponentName(c, PlayerService::class.java))).buildAsync().also { controller = it }
    f.addListener({ PlayerService.instance?.let(work) ?: Repo.say("The player did not start.") }, ContextCompat.getMainExecutor(c))
  }

  fun connect() = with {}

  /** More is not handed over at once: a queue of a few thousand songs lasts for days. */
  const val LIMIT = 3000

  /** [radio] never ends: more songs of the kind follow. [picked] is the place of the song that was asked for: it starts there, even if its artist is blocked. Null plays the list as a whole. */
  fun play(all: List<Song>, picked: Int? = null, shuffle: Boolean = false, radio: Boolean = false) {
    if (all.isEmpty()) return
    val (songs, at) = allowed(all, picked.takeUnless { shuffle } ?: -1, Repo.blocked.value::song)
    val index = maxOf(at, 0)
    // While another device is controlled, what is picked plays there.
    if (Connect.playThere(songs, index, shuffle)) return
    val from = if (songs.size > LIMIT && !shuffle) (index - 200).coerceIn(0, songs.size - LIMIT) else 0
    val list = if (songs.size <= LIMIT) songs else if (shuffle) songs.shuffled().take(LIMIT) else songs.subList(from, from + LIMIT)
    with { it.start(list, if (shuffle) -1 else index - from, 0, shuffle, true, radio) }
  }
  /** Puts [songs] in the player in this order. A null [shuffle] or [repeat] keeps what is set; on is plain shuffle, or an old smart one would add to another device's queue. */
  fun resume(songs: List<Song>, index: Int, position: Long, play: Boolean = false, shuffle: Boolean? = false, repeat: Int? = null) =
    with { it.start(songs, index, position, false, play, to = if (shuffle == true) Shuffle.ON else shuffleMode(shuffle, Queue.mode), repeat = repeat) }
  fun add(songs: List<Song>, next: Boolean) = if (Connect.away()) Repo.say("The queue of another device cannot be changed from here.") else with { s ->
    val empty = s.player.mediaItemCount == 0
    Queue.add(s.player, allowed(songs, -1, Repo.blocked.value::song).first, next)
    if (empty) s.player.prepare()
  }
  /* [here] is for this phone's own player even while another device is shown. */
  fun toggle(here: Boolean = false) { if (here || !Connect.command { Command(if (it.wanted) "pause" else "play") }) with { it.toggle() } }
  fun skip(here: Boolean = false) { if (here || !Connect.command { Command("next") }) with { it.next() } }
  fun back(here: Boolean = false) { if (here || !Connect.command { Command("prev") }) with { it.previous() } }
  fun seek(ms: Long, here: Boolean = false) { if (here || !Connect.command { Command("seek", position = ms / 1000.0) }) with { it.seek(ms) } }
  fun jump(index: Int) { if (!Connect.jumpThere(index)) with { it.jump(index) } }
  fun remove(keys: Set<String>) = with { s -> for (i in s.player.mediaItemCount - 1 downTo 0) if (Queue.key(s.player.getMediaItemAt(i)) in keys) s.player.removeMediaItem(i) }
  /** By key, because the queue may have moved on since the finger went down. */
  fun move(key: String, to: Int) = with { s ->
    val from = Queue.items(s.player).indexOfFirst { Queue.key(it) == key }
    if (from >= 0 && from != to && to < s.player.mediaItemCount) Queue.move(s.player, from, to)
  }
  fun clear() = with { it.clear() }
  private fun nextRepeat(mode: Int) = when (mode) { 0 -> 2; 2 -> 1; else -> 0 }
  /* These two are for the player on the screen. The notification and the widget go to the service, which is this phone. */
  fun repeat() { if (!Connect.command { Command("repeat", repeat = repeatName(nextRepeat(it.repeat))) }) with { it.player.repeatMode = nextRepeat(it.player.repeatMode) } }
  /** Off, on, smart, and off again. Another device only knows on and off. */
  fun shuffle() { if (!Connect.command { Command("shuffle", shuffle = it.shuffle == Shuffle.OFF) }) with { it.shuffle() } }
  /* What another device asks of this phone's own player. */
  fun setShuffle(on: Boolean) = with { it.set(shuffleMode(on, Queue.mode)) }
  fun setRepeat(mode: Int) = with { it.player.repeatMode = mode }
  fun jumpHere(index: Int, songId: String) = with { s ->
    val ids = Queue.items(s.player).map { m -> Queue.song(m)?.takeUnless { it.isRadio }?.id }
    jumpTarget(ids, s.player.currentMediaItemIndex, index, songId)?.let(s::jump)
  }
  fun sleep(minutes: Int, endOfTrack: Boolean = false) = with { it.sleep(minutes, endOfTrack) }
  fun setStarred(id: String, on: Boolean) { PlayerService.instance?.setStarred(id, on) }
  fun spectrum(count: Int): FloatArray? = PlayerService.instance?.takeIf { it.player.isPlaying && !it.casting }?.dsp?.spectrum(count)

  /** Leaves the queue on the server, where another player can pick it up. */
  fun saveToServer() {
    val s = state.value
    val song = s.song ?: return
    if (!Repo.settings.syncQueue || song.isRadio) return
    val from = maxOf(0, s.index - 50)
    val ids = queue.value.drop(from).take(500).filter { !it.song.isRadio }.map { it.song.id }
    val at = s.now()
    Repo.scope.launch { runCatching { Repo.api.savePlayQueue(ids, song.id, at) } }
  }
}
