package org.foxgirls.tenko.engine

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.cast.Cast
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.DefaultMediaItemConverter
import androidx.media3.cast.MediaItemConverter
import androidx.media3.cast.RemoteCastPlayer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import org.foxgirls.tenko.R
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Song
import com.google.android.gms.cast.MediaQueueItem
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Owns the player. Everything here runs on the main thread. */
@UnstableApi
class PlayerService : MediaLibraryService() {
  lateinit var player: Player
    private set
  private lateinit var exo: ExoPlayer
  private lateinit var session: MediaLibrarySession
  val dsp = Dsp()
  private val fadeDsp = Dsp()
  private val handler = Handler(Looper.getMainLooper())
  private var builtHiRes = false

  // The end of the last song during a crossfade.
  private var tail: ExoPlayer? = null
  private var tailFor: String? = null
  private var tailFrom = 0L
  private var handed = false
  private var fadeStart = 0L
  private var fadeMs = 0L
  private var sleepFade = 1f

  private var sleepAt = 0L
  private var sleepAfterTrack = false

  private var listened = 0L
  private var lastTick = 0L
  private var startedAt = 0L
  private var counted = false
  private var countedKey: String? = null

  private var output = "speaker:"
  private var format: Format? = null
  private var streamTitle: String? = null
  private var error: Trouble? = null
  private val scope = MainScope()
  private var server = "none"
  private var failures = 0
  private var lastSaved = 0L

  override fun onCreate() {
    super.onCreate()
    Repo.init(this)
    server = Repo.serverId
    Media.loadFinished()
    exo = build()
    player = withCast(exo)
    player.addListener(listener)
    session = MediaLibrarySession.Builder(this, Lengths(player), Browse(this)).setSessionActivity(openApp(this)).build()
    setMediaNotificationProvider(DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.tenko_mark) })
    getSystemService(AudioManager::class.java).registerAudioDeviceCallback(devices, handler)
    getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network, handler)
    instance = this
    Connect.start()
    applyConfig()
    Queue.restore(player)
    refresh()
    showQueue()
    Repo.scope.launch { runCatching { Media.syncDownloads() }; Scrobbler.flush() }
    scope.launch { Repo.prefs.settings.drop(1).collect { applyConfig() } }
    scope.launch {
      Repo.session.drop(1).collect {
        if (server != Repo.serverId) { clear(); server = Repo.serverId; Repo.scope.launch { runCatching { Media.syncDownloads() } } }
      }
    }
  }

  /** Once there is a connection again, waiting plays are reported and a song that stopped for want of one goes on. */
  private val network = object : ConnectivityManager.NetworkCallback() {
    private var lost = false
    override fun onLost(n: Network) { lost = true }
    override fun onAvailable(n: Network) {
      if (!lost) return
      lost = false
      handler.postDelayed({
        Config.io.execute { Scrobbler.flush() }
        if (Repo.sync.value.offline) Repo.refresh(false)
        if (error == Trouble.OFFLINE && player.playWhenReady && player.playbackState == Player.STATE_IDLE) { failures = 0; player.prepare() }
      }, 1500)
    }
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

  override fun onDestroy() {
    if (player.mediaItemCount > 0) Queue.save(player)
    scope.cancel()
    handler.removeCallbacksAndMessages(null)
    getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(devices)
    getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
    instance = null
    isPlaying = false
    dropTail()
    session.release()
    player.release()
    exo.release()
    Config.io.execute { runCatching { Widget.draw(applicationContext) } }
    super.onDestroy()
  }

  private fun build(): ExoPlayer {
    builtHiRes = Config.settings.hiRes
    val renderers = DspRenderers(this, dsp, builtHiRes) { t, i -> Queue.gain(t, i) }
    return ExoPlayer.Builder(this, renderers).setMediaSourceFactory(sources())
      .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
      .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK).build().apply {
        addAnalyticsListener(object : AnalyticsListener {
          override fun onAudioInputFormatChanged(e: AnalyticsListener.EventTime, f: Format, d: DecoderReuseEvaluation?) { format = f; push() }
          override fun onMetadata(e: AnalyticsListener.EventTime, m: Metadata) {
            for (i in 0 until m.length()) (m[i] as? IcyInfo)?.title?.let { streamTitle = it; push() }
          }
        })
      }
  }

  private fun sources() = DefaultMediaSourceFactory(Media.factory, DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true).setConstantBitrateSeekingAlwaysEnabled(true))

  private fun withCast(local: ExoPlayer): Player = try {
    Cast.getSingletonInstance(this).initialize()
    CastPlayer.Builder(this).setLocalPlayer(local)
      .setRemotePlayer(RemoteCastPlayer.Builder(this).setMediaItemConverter(CastConverter()).build()).build()
  } catch (e: Throwable) { local }  // No Google services on this phone: everything but casting works.

  val casting get() = player.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE

  // Settings

  fun applyConfig() {
    if (Config.settings.hiRes != builtHiRes) rebuild()
    dsp.config = Config.dsp(output)
    if (player.mediaItemCount > 0) dsp.trackGainDb = Queue.gain(player.currentTimeline, player.currentMediaItemIndex)
    val speed = PlaybackParameters(Config.settings.speed, Config.settings.pitch)
    if (exo.playbackParameters != speed) exo.playbackParameters = speed
    if (exo.skipSilenceEnabled != Config.settings.skipSilence) exo.skipSilenceEnabled = Config.settings.skipSilence
    Media.applyRequirements()
    push()
  }

  private fun rebuild() {
    if (casting) return
    val items = Queue.items(player)
    val index = player.currentMediaItemIndex
    val position = player.currentPosition
    val play = player.playWhenReady
    val repeat = player.repeatMode
    val old = player
    old.removeListener(listener)
    val oldExo = exo
    exo = build()
    player = withCast(exo)
    player.addListener(listener)
    player.repeatMode = repeat
    if (items.isNotEmpty()) player.setMediaItems(items, index, position)
    session.player = Lengths(player)
    old.release()
    oldExo.release()
    if (play) { player.prepare(); player.play() }
  }

  // Outputs

  private val devices = object : AudioDeviceCallback() {
    override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = findOutput()
    override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = findOutput()
  }

  private fun findOutput() {
    val all = getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    fun first(vararg types: Int) = all.find { it.type in types }
    val bt = first(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID)
    val usb = first(AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE)
    val wired = first(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET)
    val now = when {
      bt != null -> "bluetooth:${bt.productName}"
      usb != null -> "usb:${usb.productName}"
      wired != null -> "wired:"
      else -> "speaker:"
    }
    if (now == output) return
    output = now
    dsp.config = Config.dsp(output)
    push()
  }

  // Commands

  fun toggle() { if (player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE) player.pause() else play() }

  fun play() {
    error = null
    failures = 0
    if (player.playbackState == Player.STATE_IDLE) player.prepare()
    if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition(player.currentMediaItemIndex)
    player.play()
  }

  fun next() { endFade(); if (player.hasNextMediaItem()) player.seekToNextMediaItem(); if (player.playbackState == Player.STATE_IDLE) player.prepare() }
  fun previous() { endFade(); player.seekToPrevious(); if (player.playbackState == Player.STATE_IDLE) player.prepare() }

  fun jump(index: Int) {
    endFade()
    if (index !in 0 until player.mediaItemCount) return
    player.seekToDefaultPosition(index)
    play()
  }

  fun seek(ms: Long) { endFade(); player.seekTo(ms); push() }

  /** [shuffle] mixes [songs]; [to] alone only sets the mode, for a list that already has its order. */
  fun start(songs: List<Song>, index: Int, positionMs: Long, shuffle: Boolean, play: Boolean, radio: Boolean = false, to: Shuffle = if (shuffle) Shuffle.ON else Shuffle.OFF, repeat: Int? = null) {
    endFade()
    error = null
    failures = 0
    Queue.set(player, songs, index, positionMs, shuffle, radio, to)
    if (repeat != null) player.repeatMode = repeat
    player.prepare()
    player.playWhenReady = play
    refresh()
  }

  fun clear() { endFade(); Queue.radio = false; player.stop(); player.clearMediaItems() }

  fun sleep(minutes: Int, endOfTrack: Boolean) {
    sleepAt = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0
    sleepAfterTrack = endOfTrack
    exo.pauseAtEndOfMediaItems = endOfTrack
    sleepFade = 1f
    setVolume()
    wake()
    push()
  }

  fun toggleStar() {
    val song = Queue.song(player.currentMediaItem) ?: return
    if (!song.isRadio) Actions.star("song", song.id, !song.isStarred)
  }

  fun setStarred(id: String, on: Boolean) {
    val song = Queue.songs[id] ?: return
    Queue.songs[id] = song.copy(starred = if (on) "now" else null)
    if (player.currentMediaItem?.mediaId == id) buttons()
    showQueue()
    push()
  }

  private fun buttons() {
    val on = Queue.song(player.currentMediaItem)?.isStarred == true
    session.setMediaButtonPreferences(listOf(
      CommandButton.Builder(if (on) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
        .setDisplayName(if (on) "Remove from favourites" else "Add to favourites").setSessionCommand(LIKE).build(),
      CommandButton.Builder(when (Queue.mode) { Shuffle.OFF -> CommandButton.ICON_SHUFFLE_OFF; Shuffle.ON -> CommandButton.ICON_SHUFFLE_ON; Shuffle.SMART -> CommandButton.ICON_SHUFFLE_STAR })
        .setDisplayName(if (Queue.mode == Shuffle.SMART) "Smart shuffle" else "Shuffle").setSessionCommand(SHUFFLE).build(),
    ))
  }

  fun shuffle() = set(when (Queue.mode) { Shuffle.OFF -> Shuffle.ON; Shuffle.ON -> Shuffle.SMART; Shuffle.SMART -> Shuffle.OFF })

  fun set(to: Shuffle) {
    if (to == Queue.mode) return
    Queue.setShuffle(player, to)
    if (Queue.mode == Shuffle.SMART) Repo.say("Smart shuffle: similar songs join the queue")
    Similar.fill(player, told = true)
    saveSoon()
    buttons()
    push()
  }

  // What happens while it plays

  private val listener = object : Player.Listener {
    override fun onEvents(p: Player, e: Player.Events) {
      if (e.contains(Player.EVENT_TIMELINE_CHANGED)) { showQueue(); saveSoon() }
      if (e.contains(Player.EVENT_REPEAT_MODE_CHANGED)) { saveSoon(); Similar.fill(player) }
      push()
      if (e.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) refresh()
    }

    override fun onIsPlayingChanged(playing: Boolean) { if (playing) wake() }

    override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
      streamTitle = null
      item?.let(Queue::started)
      if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && Queue.key(item) == countedKey) return
      countedKey = Queue.key(item)
      listened = 0
      counted = false
      startedAt = System.currentTimeMillis()
      if (item == null) return
      val song = Queue.song(item)
      buttons()
      Similar.fill(player)
      if (song != null && !song.isRadio) {
        if (Config.settings.scrobble && player.playWhenReady) Scrobbler.nowPlaying(item.mediaId)
        val saved = Repo.prefs.number("pos:${item.mediaId}")
        if (Config.settings.resumeLong && saved > 0 && player.currentPosition < 1000) player.seekTo(saved)
      }
      val at = player.currentMediaItemIndex
      val upcoming = (at + 1..min(at + Config.settings.prefetch, player.mediaItemCount - 1)).map { player.getMediaItemAt(it) }
        .filter { Queue.song(it)?.isRadio != true }.map { it.mediaId }
      Media.forgetQualityExcept((upcoming + item.mediaId).toSet())
      if (!casting && upcoming.isNotEmpty() && !Config.onMeteredNetwork()) Media.prefetch(upcoming)
    }

    override fun onPlayWhenReadyChanged(play: Boolean, reason: Int) {
      if (!play) {
        endFade()
        Queue.save(player)
        handler.post { Playback.saveToServer() }
        if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) sleep(0, false)
      }
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
      if (old.mediaItemIndex != new.mediaItemIndex) old.mediaItem?.let { remember(it, old.positionMs) }
    }

    override fun onPlayerError(e: PlaybackException) {
      val offline = e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
      // A station has its own server, which can be gone while everything else is there.
      val gone = player.currentMediaItem?.let(Queue::song)?.isRadio == true && getSystemService(android.net.ConnectivityManager::class.java).activeNetwork != null
      error = if (gone) Trouble.STATION else if (offline) Trouble.OFFLINE else if (e.errorCode in 3000..4999) Trouble.FORMAT else Trouble.SERVER
      failures++
      // One broken file should not end the evening. Without a connection, only a song that is on the phone can follow.
      val count = player.mediaItemCount
      val from = player.currentMediaItemIndex + 1
      val next = if (offline) (from until count).firstOrNull { player.getMediaItemAt(it).mediaId.let { id -> Media.keyOf(id) in Media.finished || Media.isCached(id) } }
      else if (from < count) from else null
      if (next != null && failures <= 3) {
        player.seekToDefaultPosition(next)
        player.prepare()
      }
      push()
    }
  }

  private fun remember(item: MediaItem, position: Long) {
    val seconds = Queue.song(item)?.duration ?: 0
    if (seconds < LONG_TRACK_S) return
    Repo.prefs.setNumber("pos:${item.mediaId}", if (position < 30_000 || position > (seconds - 45) * 1000L) null else position)
  }

  private val tick = object : Runnable {
    override fun run() {
      val now = System.currentTimeMillis()
      var wait = 500L
      if (player.isPlaying) {
        failures = 0
        listened += (now - lastTick).coerceIn(0, 2000)
        count()
        if (now - lastSaved > 10_000) {
          lastSaved = now
          Queue.savePosition(player)
          player.currentMediaItem?.let { remember(it, player.currentPosition) }
        }
        wait = min(wait, crossfade())
      }
      if (sleepAt > 0) {
        val left = sleepAt - now
        if (left <= 0) {
          player.pause()
          sleep(0, false)
        } else if (left < SLEEP_FADE) {
          sleepFade = left / SLEEP_FADE.toFloat()
          setVolume()
          wait = min(wait, 50)
        }
      }
      if (fadeMs > 0) wait = min(wait, 20)
      lastTick = now
      // Nothing to watch while it is quiet, so the phone can sleep.
      if (player.isPlaying || sleepAt > 0 || fadeMs > 0) handler.postDelayed(this, wait)
    }
  }
  private fun wake() {
    handler.removeCallbacks(tick)
    lastTick = System.currentTimeMillis()
    handler.post(tick)
  }

  /** A play counts after half the song, or after four minutes. */
  private fun count() {
    if (counted) return
    val item = player.currentMediaItem ?: return
    val song = Queue.song(item) ?: return
    val duration = song.duration * 1000L
    if (song.isRadio || duration <= 0) return
    if (listened < min(duration / 2, 240_000)) return
    counted = true
    val at = startedAt
    Repo.scope.launch { runCatching { Repo.library.played(song.id, at); Repo.changed() } }
    if (Config.settings.scrobble) Scrobbler.played(item.mediaId, startedAt)
  }

  // Crossfade: a second player finishes the old song while the main one already plays the next.

  private fun crossfade(): Long {
    if (fadeMs > 0) {
      setVolume()
      if (System.currentTimeMillis() - fadeStart >= fadeMs) endFade()
      return 20
    }
    val cf = (Config.settings.crossfade * 1000).toLong()
    val duration = player.duration
    if (cf <= 0 || casting || sleepAfterTrack || duration == C.TIME_UNSET || duration < cf * 3 || player.repeatMode == Player.REPEAT_MODE_ONE || !player.hasNextMediaItem()) return 500
    val item = player.currentMediaItem ?: return 500
    val next = player.getMediaItemAt(player.nextMediaItemIndex)
    val album = Queue.song(item)?.albumId
    if (!Config.settings.crossfadeAlbums && album != null && album == Queue.song(next)?.albumId) return 500
    val left = ((duration - player.currentPosition) / Config.settings.speed).toLong()
    if (left > cf + 6000) return 500
    if (tailFor != Queue.key(item)) {
      dropTail()
      tailFor = Queue.key(item)
      fadeDsp.config = dsp.config
      val gain = Queue.gain(player.currentTimeline, player.currentMediaItemIndex)
      tail = ExoPlayer.Builder(this, DspRenderers(this, fadeDsp, builtHiRes) { _, _ -> gain }).setMediaSourceFactory(sources())
        .setAudioAttributes(exo.audioAttributes, false).build().apply {
          volume = 0f
          playbackParameters = exo.playbackParameters
          tailFrom = (duration - cf * Config.settings.speed).toLong()
          setMediaItem(item, tailFrom)
          prepare()
        }
    }
    val t = tail ?: return 500
    if (left <= cf + LEAD && t.playbackState == Player.STATE_READY && !t.playWhenReady) t.play()
    // A player counts as playing before it can be heard. Only once its clock has run has its sound reached the output.
    if (left <= cf && t.isPlaying && t.currentPosition - tailFrom > 80) {
      if (!handed) {
        // Both volumes change in the same moment, and only then does the main player stop to look for the next song.
        handed = true
        t.volume = sleepFade
        exo.volume = 0f
        return 60
      }
      fadeMs = min(cf, left)
      fadeStart = System.currentTimeMillis()
      player.seekToNextMediaItem()
      setVolume()
      return 20
    }
    return if (left < cf + 700) 15 else 100
  }

  private fun setVolume() {
    var incoming = 1f
    if (fadeMs > 0) {
      val x = ((System.currentTimeMillis() - fadeStart) / fadeMs.toDouble()).coerceIn(0.0, 1.0) * PI / 2
      incoming = sin(x).toFloat()
      tail?.volume = cos(x).toFloat() * sleepFade
    }
    exo.volume = incoming * sleepFade
  }

  private fun endFade() {
    fadeMs = 0
    dropTail()
    setVolume()
  }

  private fun dropTail() {
    tail?.release()
    tail = null
    tailFor = null
    if (handed && fadeMs == 0L) exo.volume = sleepFade
    handed = false
  }

  // Telling the rest of the world

  private val saver = Runnable { Queue.save(player) }
  private fun saveSoon() { handler.removeCallbacks(saver); handler.postDelayed(saver, 800) }

  private fun refresh() {
    nowPlaying = Queue.song(player.currentMediaItem)
    isPlaying = player.isPlaying
    val c = applicationContext
    Config.io.execute { runCatching { Widget.draw(c) } }
  }

  private var pushed = false
  /** Several changes in one go become one message. */
  fun push() {
    if (pushed) return
    pushed = true
    handler.post {
      pushed = false
      val s = state()
      if (s.error != null && s.error != Playback.state.value.error) Repo.say(s.error.text)
      Playback.mutableState.value = s
    }
  }

  private fun state(): PlayerState {
    val item = player.currentMediaItem
    val song = Queue.song(item)
    val idle = player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE
    return PlayerState(
      index = if (item == null) -1 else player.currentMediaItemIndex, count = player.mediaItemCount, key = Queue.key(item), song = song,
      playing = player.isPlaying, wanted = player.playWhenReady && !idle, buffering = player.playbackState == Player.STATE_BUFFERING,
      position = player.currentPosition, duration = if (player.duration == C.TIME_UNSET) (song?.duration ?: 0) * 1000L else player.duration, at = SystemClock.elapsedRealtime(),
      speed = player.playbackParameters.speed, seekable = player.isCurrentMediaItemSeekable || player.playbackState == Player.STATE_IDLE,
      repeat = player.repeatMode, shuffle = Queue.mode, sleepAt = sleepAt, sleepAfterTrack = sleepAfterTrack, casting = casting, output = output,
      gain = dsp.trackGainDb, streamTitle = streamTitle, error = error, signal = format?.let { Signal(it.sampleMimeType, it.sampleRate, it.channelCount, it.bitrate) },
    )
  }

  private fun showQueue() { Playback.mutableQueue.value = Queue.items(player).mapNotNull { m -> Queue.song(m)?.let { QueueItem(Queue.key(m)!!, it, Queue.added(m)) } } }

  /** Gives a Chromecast the server's own address, in a format it can play. */
  private class CastConverter : MediaItemConverter {
    private val base = DefaultMediaItemConverter()
    override fun toMediaQueueItem(item: MediaItem): MediaQueueItem {
      val song = Queue.song(item)
      val suffix = song?.suffix?.lowercase()
      val direct = mapOf("mp3" to MimeTypes.AUDIO_MPEG, "flac" to MimeTypes.AUDIO_FLAC, "ogg" to "audio/ogg", "opus" to "audio/ogg", "wav" to "audio/wav", "aac" to MimeTypes.AUDIO_AAC)
      val b = item.buildUpon()
      if (item.localConfiguration?.uri?.scheme == "tenko") {
        val type = direct[suffix]
        b.setUri(castUrl("stream", "id" to item.mediaId, "format" to if (type != null) "raw" else "mp3")).setMimeType(type ?: MimeTypes.AUDIO_MPEG)
      } else b.setMimeType(MimeTypes.AUDIO_MPEG)
      val cover = song?.coverArt
      b.setMediaMetadata(item.mediaMetadata.buildUpon().setArtworkUri(cover?.let { Uri.parse(castUrl("getCoverArt", "id" to it, "size" to 1000)) }).build())
      return base.toMediaQueueItem(b.build())
    }
    // On the main thread, so without checking which address answers: the last one that did, or the first.
    private fun castUrl(method: String, vararg q: Pair<String, Any?>) = Repo.api.quickUrl(method, *q)
    override fun toMediaItem(item: MediaQueueItem): MediaItem {
      val m = base.toMediaItem(item)
      val song = Queue.songs[m.mediaId] ?: return m
      if (song.isRadio) return m
      return m.buildUpon().setUri(Media.songUri(m.mediaId)).setMimeType(null)
        .setMediaMetadata(m.mediaMetadata.buildUpon().setArtworkUri(Covers.uri(song.coverArt)).build()).build()
    }
  }

  companion object {
    val LIKE = SessionCommand("tenko.like", Bundle.EMPTY)
    val SHUFFLE = SessionCommand("tenko.shuffle", Bundle.EMPTY)
    const val LONG_TRACK_S = 900
    private const val SLEEP_FADE = 12_000L
    private const val LEAD = 180L
    @Volatile var instance: PlayerService? = null
    @Volatile var nowPlaying: Song? = null
    @Volatile var isPlaying = false

    fun openApp(c: Context): PendingIntent {
      val i = c.packageManager.getLaunchIntentForPackage(c.packageName) ?: Intent()
      return PendingIntent.getActivity(c, 0, i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
  }
}

/** A transcoded stream does not say how long it is, and without that a car shows no progress bar. The library knows. */
@OptIn(UnstableApi::class)
private class Lengths(player: Player) : ForwardingPlayer(player) {
  private fun known(said: Long) = if (said != C.TIME_UNSET || isCurrentMediaItemLive) said else currentMediaItem?.mediaMetadata?.durationMs ?: C.TIME_UNSET
  override fun getDuration() = known(super.getDuration())
  override fun getContentDuration() = known(super.getContentDuration())
}
