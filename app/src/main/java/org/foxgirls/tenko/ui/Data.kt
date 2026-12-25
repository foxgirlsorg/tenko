package org.foxgirls.tenko.ui

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.foxgirls.tenko.data.Api
import org.foxgirls.tenko.data.Library
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Settings
import org.foxgirls.tenko.engine.Covers
import org.foxgirls.tenko.engine.Connect
import org.foxgirls.tenko.engine.Playback
import org.foxgirls.tenko.engine.PlayerState
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The last answers, so that going back shows a screen at once and in its old place. */
private val cache = LruCache<List<Any?>, Any>(80)
private data class Kept<T>(val value: T)

/** Reads from the phone's copy of the library, again after every change to it. The first key names the question. */
@Composable
fun <T> library(vararg keys: Any?, read: Library.() -> T): State<T?> {
  val session by Repo.session.collectAsStateWithLifecycle()
  val version by Repo.version.collectAsStateWithLifecycle()
  val key = listOf(session?.server?.id, *keys)
  @Suppress("UNCHECKED_CAST") val state = remember(session?.server?.id, keys.firstOrNull()) { mutableStateOf((cache[key] as Kept<T>?)?.value) }
  LaunchedEffect(key, version) {
    val s = session ?: return@LaunchedEffect
    @Suppress("UNCHECKED_CAST") (cache[key] as Kept<T>?)?.let { state.value = it.value }
    val v = withContext(Dispatchers.IO) { runCatching { s.library.read() } }
    v.onSuccess { cache.put(key, Kept(it)); state.value = it }
  }
  return state
}

data class Remote<T>(val data: T? = null, val loading: Boolean = true, val offline: Boolean = false, val error: String? = null)

/** Asks the server itself, for what is not kept on the phone. */
@Composable
fun <T> remote(vararg keys: Any?, attempt: Int = 0, ask: Api.() -> T): State<Remote<T>> {
  val session by Repo.session.collectAsStateWithLifecycle()
  val key = listOf("net", session?.server?.id, *keys)
  @Suppress("UNCHECKED_CAST") val state = remember(key) { mutableStateOf((cache[key] as Kept<T>?)?.let { Remote(it.value, false) } ?: Remote()) }
  LaunchedEffect(key, attempt) {
    val s = session ?: return@LaunchedEffect
    if (attempt == 0 && state.value.data != null) return@LaunchedEffect
    state.value = state.value.copy(loading = true)
    state.value = try {
      val v = withContext(Dispatchers.IO) { s.api.ask() }
      if (v != null) cache.put(key, Kept(v))
      Remote(v, false)
    } catch (e: CancellationException) { throw e } catch (e: IOException) { Remote(state.value.data, false, offline = true) } catch (e: Exception) { Remote(state.value.data, false, error = e.message ?: "The server refused.") }
  }
  return state
}

@Composable fun settings(): State<Settings> = Repo.prefs.settings.collectAsStateWithLifecycle()
@Composable fun player(): State<PlayerState> = Connect.shown.collectAsStateWithLifecycle()
fun change(edit: (Settings) -> Settings) = Repo.prefs.change(edit)

/** Where the song is, in ms. Every frame, or every [step] ms. Read it while drawing, not while composing. */
@Composable
fun position(p: PlayerState, step: Long = 0): State<Long> = produceState(p.now(), p) {
  while (true) {
    value = p.now()
    if (!p.playing) break
    if (step == 0L) withFrameNanos {} else delay(step)
  }
}

data class Tint(val fill: Color, val text: Color)
/** The colour of a cover on the current ground, or the lamp's own when it has none. */
@Composable
fun tint(cover: String?): Tint {
  val wanted = settings().value.coverColor
  val found by produceState<Color?>(null, cover, wanted) {
    value = if (wanted && cover != null) withContext(Dispatchers.IO) { runCatching { Covers.color(cover) }.getOrNull() }?.let { Color(it) } else null
  }
  val ground = c.background
  val lamp = c.lamp
  return remember(found, ground, lamp) { found?.let { Tint(it, readable(it, ground)) } ?: Tint(lamp, lamp) }
}
