package org.foxgirls.tenko.ui

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.foxgirls.tenko.engine.Connect
import org.foxgirls.tenko.engine.Device
import org.foxgirls.tenko.engine.Playback
import org.foxgirls.tenko.engine.volumeOf
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Lets the phone's volume keys turn the device that is controlled. A sheet is a window of its own, so it needs this too. */
@Composable
fun VolumeKeys() {
  val view = LocalView.current
  DisposableEffect(view) {
    val keys = ViewCompat.OnUnhandledKeyEventListenerCompat { _, e ->
      val way = when (e.keyCode) { KeyEvent.KEYCODE_VOLUME_UP -> 1; KeyEvent.KEYCODE_VOLUME_DOWN -> -1; else -> 0 }
      if (way == 0) false else if (e.action == KeyEvent.ACTION_DOWN) Connect.louder(way) else Connect.volume() != null
    }
    ViewCompat.addOnUnhandledKeyEventListener(view, keys)
    onDispose { ViewCompat.removeOnUnhandledKeyEventListener(view, keys) }
  }
}

private fun percent(v: Float) = "${(v * 100).roundToInt()}%"

/** The volume of [device], which is the one that is controlled. Nothing for a device that does not tell its own. */
@Composable
fun VolumeSlider(device: Device) {
  val asked by Connect.asked.collectAsStateWithLifecycle()
  val v = volumeOf(device, asked)?.toFloat() ?: return
  Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Ico(if (v > 0) I.volume else I.muted, size = 20.dp, color = c.soft)
    Slider(v, 0f..1f, 0.01f, "Volume of ${device.name}", Modifier.weight(1f), format = ::percent) { Connect.setVolume(it.toDouble()) }
  }
}

/** Shows for a moment what the volume keys did, since the system's own panel is only for this phone. */
@Composable
fun VolumeNote(modifier: Modifier) {
  val turned by Connect.turned.collectAsStateWithLifecycle()
  val before = remember { Connect.turned.value }
  var shown by remember { mutableStateOf(false) }
  LaunchedEffect(turned) { if (turned != before) { shown = true; delay(1800); shown = false } }
  val s by Connect.state.collectAsStateWithLifecycle()
  val p by Playback.state.collectAsStateWithLifecycle()
  val asked by Connect.asked.collectAsStateWithLifecycle()
  val device = Connect.remote(s, p)
  val v = device?.let { volumeOf(it, asked) }?.toFloat()
  AnimatedVisibility(shown && v != null, modifier.statusBarsPadding().padding(horizontal = 20.dp, vertical = 10.dp), slideInVertically(settle()) { -it } + fadeIn(), slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(160))) {
    val part by animateFloatAsState(v ?: 0f, settle(), label = "volume")
    val rail = c.input
    val ink = c.primary
    Row(Modifier.widthIn(max = 420.dp).fillMaxWidth().background(c.popover, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 12.dp).clearAndSetSemantics { contentDescription = "Volume of ${device?.name.orEmpty()}: ${percent(v ?: 0f)}" }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
      Ico(if ((v ?: 0f) > 0) I.volume else I.muted, size = 20.dp, color = c.foreground)
      Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
        Text(device?.name.orEmpty(), style = T.strong, color = c.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Canvas(Modifier.fillMaxWidth().height(4.dp)) {
          drawRoundRect(rail, cornerRadius = CornerRadius(size.height))
          drawRoundRect(ink, size = Size(size.width * part.coerceIn(0f, 1f), size.height), cornerRadius = CornerRadius(size.height))
        }
      }
    }
  }
}
