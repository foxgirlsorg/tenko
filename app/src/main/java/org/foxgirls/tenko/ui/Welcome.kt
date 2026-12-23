package org.foxgirls.tenko.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.foxgirls.tenko.data.Progress
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.count
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What is being copied right now, in words. */
fun told(p: Progress) = when {
  p.last -> "Artists and playlists"
  p.allAlbums > 0 -> "%,d of ${count(p.allAlbums, "album")}".format(java.util.Locale.US, p.albums)
  p.songs > 0 -> "%,d of ${count(p.total, "song")}".format(java.util.Locale.US, p.songs)
  else -> "Asking the server"
}

/** Until the library has been copied once there is nothing to show, so its arrival gets the screen. */
@Composable
fun Arrive(content: @Composable () -> Unit) {
  val copied by library("copied") { meta("synced") != null }
  val ready = copied ?: return
  Crossfade(ready, animationSpec = tween(450), label = "arrive") { if (it) content() else Welcome() }
}

/** The covers of the library fill a wall while it is copied: the wall is the progress. */
@Composable
private fun Welcome() {
  val sync by Repo.sync.collectAsStateWithLifecycle()
  val session by Repo.session.collectAsStateWithLifecycle()
  val stuck = sync.offline || sync.error != null
  // A copy that was cut off, by closing the app for example, starts again.
  LaunchedEffect(Unit) { delay(600); if (!Repo.sync.value.running && !stuck) Repo.refresh(true) }
  // The state is empty again as soon as the copy is done, while this screen is still fading.
  var at by remember { mutableStateOf(Progress()) }
  LaunchedEffect(sync) { if (sync.running) at = sync.at }
  val reached = if (at.last && !sync.running && !stuck) 1f else at.part
  val part by animateFloatAsState(reached, tween(700), label = "copied")

  @Composable fun Words(modifier: Modifier) = Column(modifier) {
    Text(if (sync.offline) "No connection" else if (stuck) "That did not work" else "Copying your library", Modifier.semantics { heading() }, style = T.display)
    Text(
      if (sync.offline) "${session?.server?.name} does not answer. The copy goes on as soon as it does." else sync.error ?: "Only the names, not the music. Then you can search and browse without a connection.",
      Modifier.padding(top = 8.dp), color = c.soft,
    )
    if (stuck) Row(Modifier.padding(top = 24.dp), Arrangement.spacedBy(12.dp)) {
      Button("Sign out", Modifier.weight(1f), Tone.SECONDARY) {
        Repo.scope.launch { session?.server?.let { Repo.forget(it.id) }; Repo.servers.value.lastOrNull()?.let { Repo.use(it) } }
      }
      Button("Try again", Modifier.weight(1f)) { Repo.refresh(true) }
    } else {
      val rail = c.secondary
      val fill = c.primary
      Canvas(Modifier.padding(top = 26.dp).fillMaxWidth().height(4.dp).semantics { progressBarRangeInfo = ProgressBarRangeInfo(reached, 0f..1f) }) {
        drawRoundRect(rail, cornerRadius = CornerRadius(size.height))
        if (part > 0f) drawRoundRect(fill, size = Size(maxOf(size.height, size.width * part), size.height), cornerRadius = CornerRadius(size.height))
      }
      Text(told(at), Modifier.padding(top = 14.dp, bottom = 12.dp), style = T.figures, color = c.soft)
    }
  }

  val safe = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
  if (isWide()) Row(Modifier.fillMaxSize().then(safe).padding(24.dp), Arrangement.spacedBy(36.dp), Alignment.CenterVertically) {
    Wall(at, { part }, Modifier.weight(1f).fillMaxHeight())
    Words(Modifier.weight(1f))
  } else Column(Modifier.fillMaxSize().then(safe).padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Wall(at, { part }, Modifier.weight(1f).fillMaxWidth())
    Words(Modifier.padding(top = 32.dp).widthIn(max = 480.dp).fillMaxWidth())
  }
}

private val GAP = 8.dp

@Composable
private fun Wall(at: Progress, part: () -> Float, modifier: Modifier) = BoxWithConstraints(modifier.clearAndSetSemantics {}, Alignment.Center) {
  // As many as fit, none cut off.
  val columns = maxOf(4, ((maxWidth + GAP) / (110.dp + GAP)).toInt())
  val side = (maxWidth - GAP * (columns - 1)) / columns
  val rows = maxOf(1, ((maxHeight + GAP) / (side + GAP)).toInt())
  val places = columns * rows
  var covers by remember { mutableStateOf(emptyList<String>()) }
  // What hangs stays where it is; new ones go behind it.
  LaunchedEffect(at.songs, at.allAlbums > 0, places) {
    if (at.songs > 0 && covers.size < places) covers = (covers + withContext(Dispatchers.IO) { runCatching { Repo.library.someCovers(places * 2) }.getOrDefault(emptyList()) }).distinct().take(places)
    // A small collection hangs more than once, each row beginning with another one.
    val own = covers
    if (at.allAlbums > 0 && own.isNotEmpty() && own.size < places) covers = List(places) { if (it < own.size) own[it] else own[(it + it / own.size) % own.size] }
  }
  Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
    for (r in 0 until rows) Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
      for (n in r * columns until (r + 1) * columns) {
        val due by remember(n, places) { derivedStateOf { part() * places > n + 0.5f } }
        Box(Modifier.size(side).background(c.muted, RoundedCornerShape(4.dp))) { covers.getOrNull(n)?.let { if (due) Hung(it) } }
      }
    }
  }
}

@Composable
private fun Hung(cover: String) {
  val on = remember { Animatable(0f) }
  LaunchedEffect(Unit) { on.animateTo(1f, settle()) }
  Cover(cover, Modifier.fillMaxSize().graphicsLayer { val k = 0.86f + 0.14f * on.value; scaleX = k; scaleY = k; alpha = on.value.coerceIn(0f, 1f) })
}
