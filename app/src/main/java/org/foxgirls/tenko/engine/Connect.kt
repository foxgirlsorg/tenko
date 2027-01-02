package org.foxgirls.tenko.engine

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import org.foxgirls.tenko.data.Feature
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.SongQuery
import org.foxgirls.tenko.data.json
import java.io.IOException
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** What a device plays. Times are in seconds. Zero and false are left out, which the server reads back as such. */
@Serializable
data class DeviceState(
  val songId: String = "",
  val title: String = "",
  val artist: String = "",
  val coverArt: String = "",
  val duration: Double = 0.0,
  val position: Double = 0.0,
  val volume: Double = 0.0,
  val playing: Boolean = false,
  val queue: List<String> = emptyList(),
  val index: Int = 0,
  /** A browser that waits for a click before it may make sound. */
  val blocked: Boolean = false,
  /** Missing, like [repeat], when the device cannot be told to change it. "off", "all" or "one" for repeat. */
  val shuffle: Boolean? = null,
  val repeat: String? = null,
  /** The device takes the "jump" command; others need a transfer instead. */
  val jump: Boolean = false,
)

@Serializable data class Device(val id: String, val name: String = "", val kind: String = "", val state: DeviceState? = null, val age: Long = 0)
@Serializable data class Listening(val code: String = "", val host: String = "", val isHost: Boolean = false, val guestControl: Boolean = false, val members: List<String> = emptyList(), val state: DeviceState? = null, val age: Long = 0)
@Serializable data class Invite(val code: String, val host: String)
@Serializable data class Snapshot(val devices: List<Device> = emptyList(), val session: Listening? = null, val invites: List<Invite> = emptyList())
@Serializable data class Command(val action: String = "", val position: Double = 0.0, val volume: Double = 0.0, val index: Int = 0, val queue: List<String> = emptyList(), val playing: Boolean = false, val songId: String = "", val shuffle: Boolean? = null, val repeat: String? = null)

data class ConnectState(
  val snapshot: Snapshot = Snapshot(),
  /** By [SystemClock.elapsedRealtime] */
  val receivedAt: Long = 0,
  /** The other device that the controls are for */
  val chosen: String? = null,
  val online: Boolean = false,
)

const val QUEUE_LIMIT = 500

/** Where a reported position is by now, in seconds. */
fun positionNow(s: DeviceState, age: Long, receivedAt: Long, now: Long): Double {
  val at = s.position + if (s.playing) (age + now - receivedAt) / 1000.0 else 0.0
  return if (s.duration > 0) minOf(at, s.duration) else at
}

private fun windowStart(size: Int, at: Int) = (at - 50).coerceAtMost(size - QUEUE_LIMIT).coerceAtLeast(0)

/** The queue to hand over, cut around the current song. */
fun queueWindow(ids: List<String>, index: Int): Pair<List<String>, Int> {
  val at = index.coerceAtLeast(0)
  val from = windowStart(ids.size, at)
  return ids.drop(from).take(QUEUE_LIMIT) to at - from
}

/**
 * The place in the player's queue that another device means by [index] in the window that was reported to it. [ids]
 * is the whole queue, with null where a radio station is, which is never reported. The queue may have changed since,
 * so the song has to match; else it is the nearest place that has it, and null if none does.
 */
fun jumpTarget(ids: List<String?>, current: Int, index: Int, songId: String): Int? {
  val songs = ids.indices.filter { ids[it] != null }
  val wanted = windowStart(songs.size, songs.indexOf(current).coerceAtLeast(0)) + index
  return songs.indices.filter { ids[songs[it]] == songId }.minByOrNull { abs(it - wanted) }?.let { songs[it] }
}

/** The protocol's name for Media3's repeat mode, and back; null for a name that is not known. */
fun repeatName(mode: Int) = when (mode) { 1 -> "one"; 2 -> "all"; else -> "off" }
fun repeatOf(name: String?): Int? = when (name) { "off" -> 0; "one" -> 1; "all" -> 2; else -> null }

/** What shuffle becomes when another device [asked] for it on or off, or said nothing. The protocol does not know smart shuffle, so on keeps it. */
fun shuffleMode(asked: Boolean?, own: Shuffle): Shuffle = when (asked) {
  null -> own
  false -> Shuffle.OFF
  true -> if (own == Shuffle.OFF) Shuffle.ON else own
}

/** The other device to show controls for: the chosen one, else whichever plays. None while this one plays. */
fun remoteDevice(devices: List<Device>, me: String, chosen: String?, localPlaying: Boolean): Device? {
  if (localPlaying) return null
  // A chosen device stays chosen while it has nothing to play, so that a picked song starts there.
  val others = devices.filter { it.id != me }
  return others.find { it.id == chosen } ?: others.find { it.state?.playing == true && it.state.songId.isNotEmpty() }
}

/** A volume that the device [target] was asked for and has not reported yet. After [until] its own report counts again. */
data class Asked(val target: String, val volume: Double, val until: Long)

/** How loud a device is, from 0 to 1, or is about to be. Null when it did not say. */
fun volumeOf(d: Device, asked: Asked?): Double? = d.state?.let { if (asked?.target == d.id) asked.volume else it.volume }

/** Lists the account's players, takes their commands and controls them. */
@OptIn(UnstableApi::class, ExperimentalCoroutinesApi::class)
object Connect {
  private val mutable = MutableStateFlow(ConnectState())
  val state: StateFlow<ConnectState> = mutable.asStateFlow()

  /** The app is on the screen. */
  @Volatile var visible = false
  private var job: Job? = null

  private val wanted get() = visible || PlayerService.instance != null

  val deviceId: String by lazy {
    val store = Repo.context.getSharedPreferences("tenko-connect", Context.MODE_PRIVATE)
    store.getString("id", null) ?: UUID.randomUUID().toString().also { store.edit().putString("id", it).apply() }
  }

  private class Move(val source: String, val target: String, val songId: String, val play: Boolean, val until: Long)
  private var move: Move? = null
  private var loading: Pair<String, Long>? = null

  /** Call on the main thread; it does nothing when already running. */
  fun start() {
    if (job?.isActive == true) return
    job = Repo.scope.launch {
      launch { listen() }
      launch { turn() }
      launch(Dispatchers.Main) { tick() }
    }
  }

  private suspend fun listen() {
    var wait = 2000L
    while (wanted) {
      val server = Repo.serverId
      try {
        if (Repo.session.value != null && Feature.CONNECT in Repo.features.value) {
          stream(server)
          wait = 2000
        }
      } catch (e: Exception) {
        // The server is away or does not keep the stream open; ask again, but rarely.
        wait = (wait * 2).coerceAtMost(60_000)
      }
      mutable.update { ConnectState() }
      delay(wait)
    }
    job?.cancel()
  }

  private suspend fun stream(server: String) {
    val api = Repo.api
    val c = api.open(api.url("connectEvents", "deviceId" to deviceId, "name" to Build.MODEL, "kind" to "phone"), 40_000)
    try {
      if (c.contentType?.startsWith("text/event-stream") != true) throw IOException("No Connect on this server")
      var event = ""
      c.inputStream.bufferedReader().use { lines ->
        while (wanted && Repo.serverId == server) {
          val line = lines.readLine() ?: break
          if (line.startsWith("event: ")) event = line.removePrefix("event: ")
          if (!line.startsWith("data: ")) continue
          val data = line.removePrefix("data: ")
          if (event == "devices") {
            val snapshot = json.decodeFromString<Snapshot>(data)
            val first = !state.value.online
            mutable.update { it.copy(snapshot = snapshot, receivedAt = SystemClock.elapsedRealtime(), online = true) }
            if (first) report()
          } else if (event == "command") {
            val command = json.decodeFromString<Command>(data)
            withContext(Dispatchers.Main) { run(command) }
          }
        }
      }
    } finally {
      c.disconnect()
    }
  }

  private fun run(c: Command) {
    val p = Playback.state.value
    when (c.action) {
      "play" -> if (!p.wanted) Playback.toggle(here = true)
      "pause" -> if (p.wanted) Playback.toggle(here = true)
      "next" -> Playback.skip(here = true)
      "prev" -> Playback.back(here = true)
      "seek" -> Playback.seek((c.position * 1000).toLong(), here = true)
      "volume" -> audio().let { it.setStreamVolume(AudioManager.STREAM_MUSIC, (c.volume * it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt(), 0) }
      "shuffle" -> c.shuffle?.let(Playback::setShuffle)
      "repeat" -> repeatOf(c.repeat)?.let(Playback::setRepeat)
      "jump" -> Playback.jumpHere(c.index, c.songId)
      "transfer" -> load(c.queue, c.index, c.position, c.playing, c.shuffle, repeatOf(c.repeat))
    }
  }

  private fun audio() = Repo.context.getSystemService(AudioManager::class.java)

  /** A null [shuffle] or [repeat] leaves this phone's setting as it is. The order of [queue] is kept either way. */
  private fun load(queue: List<String>, index: Int, position: Double, play: Boolean, shuffle: Boolean?, repeat: Int?) {
    val id = queue.getOrNull(index) ?: return
    loading = id to SystemClock.elapsedRealtime() + 15_000
    Repo.scope.launch {
      val found = runCatching { songs(queue, id) }.getOrDefault(emptyList())
      val at = found.indexOfFirst { it.id == id }
      withContext(Dispatchers.Main) {
        if (at < 0) {
          loading = null
          Repo.say("This song is not available to you.")
        } else Playback.resume(found, at, (position * 1000).toLong(), play, shuffle, repeat)
      }
    }
  }

  /** From the copy on the phone, and from the server for the current song if the copy lacks it. */
  private fun songs(ids: List<String>, current: String): List<Song> {
    val have = Repo.library.songs(SongQuery("s.id IN (${ids.joinToString(",") { "?" }})", ids, every = true)).associateBy { it.id }
    return ids.mapNotNull { have[it] ?: if (it == current) Repo.api.song(it) else null }
  }

  private fun current(): DeviceState {
    val p = Playback.state.value
    val song = p.song?.takeUnless { it.isRadio }
    val manager = audio()
    val volume = manager.getStreamVolume(AudioManager.STREAM_MUSIC).toDouble() / maxOf(1, manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
    if (song == null) return DeviceState(volume = volume)
    val items = Playback.queue.value.filter { !it.song.isRadio }
    val (ids, index) = queueWindow(items.map { it.song.id }, items.indexOfFirst { it.key == p.key })
    // Without a song there is nothing to steer, so shuffle, repeat and jump are only told along with one.
    return DeviceState(
      song.id, song.title, song.artist.orEmpty(), "mf-${song.id}", p.duration / 1000.0, p.now() / 1000.0, volume, p.playing, ids, index,
      shuffle = p.shuffle != Shuffle.OFF, repeat = repeatName(p.repeat), jump = true,
    )
  }

  private fun post(method: String, vararg query: Pair<String, Any?>, failed: String? = null) {
    Repo.scope.launch {
      try {
        Repo.api.call(method, "deviceId" to deviceId, *query)
      } catch (e: Exception) {
        if (failed != null) Repo.say(failed)
      }
    }
  }

  private fun report(s: DeviceState = current()) = post("connectState", "state" to json.encodeToString(DeviceState.serializer(), s))

  fun send(target: String, command: Command) = post("connectCommand", "target" to target, "command" to json.encodeToString(Command.serializer(), command), failed = "That device is not reachable.")

  private val mutableAsked = MutableStateFlow<Asked?>(null)
  val asked: StateFlow<Asked?> = mutableAsked.asStateFlow()
  private val mutableTurned = MutableStateFlow(0)
  /** Counts the presses of the volume keys that went to another device. */
  val turned: StateFlow<Int> = mutableTurned.asStateFlow()
  /** Only the latest is kept, so that a moving finger does not leave a trail of old volumes behind. */
  private val volumes = Channel<Asked>(Channel.CONFLATED)

  /** Sends the volumes one after another, since they could overtake each other otherwise. */
  private suspend fun turn() {
    for (a in volumes) {
      try {
        Repo.api.call("connectCommand", "deviceId" to deviceId, "target" to a.target, "command" to json.encodeToString(Command.serializer(), Command("volume", volume = a.volume)))
      } catch (e: Exception) {
        mutableAsked.compareAndSet(a, null)
        Repo.say("That device is not reachable.")
      }
      delay(120)
    }
  }

  /** The volume of the device that is controlled. Null when there is none, or it did not say. */
  fun volume(): Double? = remote()?.let { volumeOf(it, asked.value) }

  fun setVolume(volume: Double) {
    val target = remote()?.id ?: return
    val a = Asked(target, volume.coerceIn(0.0, 1.0), SystemClock.elapsedRealtime() + 5000)
    mutableAsked.value = a
    volumes.trySend(a)
  }

  /** One press of a volume key; [way] is 1 or -1. False when no other device is controlled. */
  fun louder(way: Int): Boolean {
    val now = volume() ?: return false
    // Most phones have 15 steps, so this is one of them.
    setVolume(now + way / 15.0)
    mutableTurned.update { it + 1 }
    return true
  }

  /** [action] is create, join, leave, invite or guestControl. */
  fun session(action: String, vararg query: Pair<String, Any?>) = post("connectSession", "action" to action, *query, failed = "That did not work. Check the session code.")

  fun remote(s: ConnectState = state.value, p: PlayerState = Playback.state.value): Device? =
    if (s.snapshot.session?.isHost == false) null else remoteDevice(s.snapshot.devices, deviceId, s.chosen, p.playing)

  /** The other device or the hosted session that the player shows, with what it plays. */
  private class Away(val target: String, val name: String, val state: DeviceState, val age: Long, val control: Boolean)

  private fun awayOf(s: ConnectState, p: PlayerState): Away? {
    val session = s.snapshot.session?.takeUnless { it.isHost }
    if (session != null) return session.state?.takeIf { it.songId.isNotEmpty() }?.let { Away("session", "${session.host}'s session", it, session.age, session.guestControl) }
    val d = remote(s, p) ?: return null
    return d.state?.takeIf { it.songId.isNotEmpty() }?.let { Away(d.id, d.name, it, d.age, true) }
  }

  private fun position(a: Away) = positionNow(a.state, a.age, state.value.receivedAt, SystemClock.elapsedRealtime())

  /** Whether another device is controlled, so that what is picked plays there. */
  fun away() = remote() != null

  /** Sends [make]'s command to what is shown. False when this phone is what is shown. */
  fun command(make: (PlayerState) -> Command): Boolean {
    val a = awayOf(state.value, Playback.state.value) ?: return false
    if (a.control) send(a.target, make(shown.value))
    else Repo.say("Only the host controls this session.")
    return true
  }

  /** Starts [songs] on the controlled device. False when there is none. */
  fun playThere(songs: List<Song>, index: Int, shuffle: Boolean): Boolean {
    val device = remote() ?: return false
    val list = if (shuffle) songs.shuffled() else songs
    val (ids, at) = queueWindow(list.map { it.id }, if (shuffle) 0 else index)
    // Shuffle is said either way, since starting something here also sets it. The list is already in its order.
    if (songs.none { it.isRadio }) send(device.id, Command("transfer", index = at, queue = ids, playing = true, shuffle = shuffle))
    else Repo.say("A radio station can only be started on this phone.")
    return true
  }

  fun jumpThere(index: Int): Boolean {
    val a = awayOf(state.value, Playback.state.value) ?: return false
    val s = a.state
    if (a.target != "session" && index in s.queue.indices) send(
      a.target,
      // A jump leaves the device's queue as it is; an older one has to be handed its queue again.
      if (s.jump) Command("jump", index = index, songId = s.queue[index])
      else Command("transfer", index = index, queue = s.queue, playing = true, shuffle = s.shuffle, repeat = s.repeat),
    )
    return true
  }

  private fun found(ids: List<String>): Map<String, Song> =
    Repo.library.songs(SongQuery("s.id IN (${ids.joinToString(",") { "?" }})", ids, every = true)).associateBy { it.id }

  private class Shown(val player: PlayerState, val queue: List<QueueItem>)

  private val merged: StateFlow<Shown> by lazy {
    combine(Playback.state, Playback.queue, state) { p, q, s -> Triple(p, q, s) }.mapLatest { (p, q, s) ->
      val a = awayOf(s, p) ?: return@mapLatest Shown(p, q)
      val ids = a.state.queue.ifEmpty { listOf(a.state.songId) }
      val have = runCatching { found(ids) }.getOrDefault(emptyMap())
      val song = have[a.state.songId]
        ?: runCatching { Repo.api.song(a.state.songId) }.getOrElse { Song(a.state.songId, a.state.title, artist = a.state.artist) }
      val index = if (a.state.queue.isEmpty()) 0 else a.state.index.coerceIn(0, ids.lastIndex)
      // Every position is kept, since taps are sent back as positions in this list.
      val items = ids.mapIndexed { i, id -> QueueItem("away-$i-$id", (if (i == index) song else have[id]) ?: Song(id, "Not on this phone yet")) }
      Shown(
        p.copy(
          index = index, count = ids.size, key = "away-$index-${a.state.songId}", song = song, playing = a.state.playing, wanted = a.state.playing,
          buffering = false, position = (positionNow(a.state, a.age, s.receivedAt, SystemClock.elapsedRealtime()) * 1000).toLong(), at = SystemClock.elapsedRealtime(),
          duration = (a.state.duration * 1000).toLong(), speed = 1f, seekable = a.control, streamTitle = null, error = null, signal = null, away = a.name,
          shuffle = if (a.state.shuffle == true) Shuffle.ON else Shuffle.OFF, repeat = repeatOf(a.state.repeat) ?: 0,
          // Guests of a session may not change either.
          canShuffle = a.target != "session" && a.state.shuffle != null, canRepeat = a.target != "session" && repeatOf(a.state.repeat) != null,
        ),
        items,
      )
    }.stateIn(Repo.scope, SharingStarted.Eagerly, Shown(Playback.state.value, Playback.queue.value))
  }

  /** What the player on the screen shows: this phone, or the device that is controlled. */
  val shown: StateFlow<PlayerState> by lazy { merged.map { it.player }.stateIn(Repo.scope, SharingStarted.Eagerly, merged.value.player) }
  val shownQueue: StateFlow<List<QueueItem>> by lazy { merged.map { it.queue }.stateIn(Repo.scope, SharingStarted.Eagerly, merged.value.queue) }

  /** Moves what is playing to the [target] device. The source stops only once the target plays. */
  fun transfer(target: String) {
    val s = state.value
    val remote = remote()
    val source = remote?.id ?: deviceId
    if (source == target) return
    val from = remote?.state?.let { it.copy(position = positionNow(it, remote.age, s.receivedAt, SystemClock.elapsedRealtime())) }
      ?: current().copy(playing = Playback.state.value.wanted)
    if (from.queue.isEmpty()) {
      mutable.update { it.copy(chosen = target.takeIf { id -> id != deviceId }) }
      return
    }
    move = Move(source, target, from.queue[from.index], from.playing, SystemClock.elapsedRealtime() + 20_000)
    if (target == deviceId) load(from.queue, from.index, from.position, from.playing, from.shuffle, repeatOf(from.repeat))
    else send(target, Command("transfer", position = from.position, index = from.index, queue = from.queue, playing = from.playing, shuffle = from.shuffle, repeat = from.repeat))
  }

  /** Once a second: report changes, finish a transfer and follow a session. */
  private suspend fun tick() {
    var last: DeviceState? = null
    var sentAt = 0L
    while (job?.isActive == true) {
      delay(1000)
      val s = state.value
      if (!s.online) continue
      val now = SystemClock.elapsedRealtime()
      val here = current()
      val before = last
      val jumped = before != null && abs(here.position - positionNow(before, 0, sentAt, now)) > 2
      if (before == null || jumped || before.songId != here.songId || before.playing != here.playing || before.volume != here.volume || before.queue != here.queue || before.shuffle != here.shuffle || before.repeat != here.repeat || here.playing && now - sentAt > 10_000) {
        report(here)
        last = here
        sentAt = now
      }
      finishMove(s, now)
      asked.value?.let { a ->
        val there = s.snapshot.devices.find { it.id == a.target }?.state?.volume
        // A phone rounds to its own steps, so the report is rarely the very same number.
        if (now > a.until || there != null && abs(there - a.volume) < 0.04) mutableAsked.compareAndSet(a, null)
      }
      // Playing here ends the control of another device; a shown one stays shown after a pause.
      val remote = remote(s)
      val chosen = if (here.playing) null else remote?.id ?: s.chosen
      if (chosen != s.chosen) mutable.update { it.copy(chosen = chosen) }
      follow(s, now)
    }
  }

  private fun finishMove(s: ConnectState, now: Long) {
    val m = move ?: return
    val target = s.snapshot.devices.find { it.id == m.target }?.state
    if (now > m.until) move = null
    else if (target?.blocked == true) {
      move = null
      Repo.say("The browser does not let the music start. Press play there once.")
    }
    else if (target != null && target.songId == m.songId && target.playing == m.play) {
      move = null
      if (m.source != deviceId) send(m.source, Command("pause"))
      else if (Playback.state.value.wanted) Playback.toggle(here = true)
      mutable.update { it.copy(chosen = m.target.takeIf { id -> id != deviceId }) }
    }
  }

  private fun follow(s: ConnectState, now: Long) {
    val session = s.snapshot.session?.takeUnless { it.isHost } ?: return
    val host = session.state?.takeIf { it.songId.isNotEmpty() } ?: return
    val p = Playback.state.value
    val expected = positionNow(host, session.age, s.receivedAt, now)
    loading?.let { (id, until) -> if (p.song?.id != id && now < until) return }
    loading = null
    // Following turns shuffle off, as any queue that is put here does, and leaves repeat alone.
    if (p.song?.id != host.songId) return load(listOf(host.songId), 0, expected, host.playing, false, null)
    if (abs(p.now() / 1000.0 - expected) > 2) Playback.seek((expected * 1000).toLong(), here = true)
    if (p.wanted != host.playing) Playback.toggle(here = true)
  }
}
