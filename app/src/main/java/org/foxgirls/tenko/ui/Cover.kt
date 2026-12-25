package org.foxgirls.tenko.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.foxgirls.tenko.engine.Covers
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade

/** Covers come from the phone's own store, which fetches what is missing. That way they are there offline too.
 * The large size is only for the player and for an album that was opened: servers take long to make it. */
@Composable
fun Cover(id: String?, modifier: Modifier = Modifier, large: Boolean = false, round: Boolean = false, corner: Dp = 4.dp) {
  val uri = remember(id, large) { Covers.uri(id, if (large) "l" else "s") }
  var broken by remember(uri) { mutableStateOf(false) }
  Box(modifier.clip(if (round) CircleShape else RoundedCornerShape(corner)).background(c.secondary), Alignment.Center) {
    if (uri == null || broken) BoxWithConstraints { Ico(if (round) I.person else I.disc, size = minOf(maxWidth, maxHeight) / 2.8f, color = c.soft) }
    else AsyncImage(
      ImageRequest.Builder(LocalContext.current).data(uri).crossfade(180)
        // The small picture stands in until the large one is there.
        .placeholderMemoryCacheKey(if (large) Covers.uri(id, "s").toString() else null).memoryCacheKey(uri.toString()).build(),
      null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { broken = true },
    )
  }
}

/** The whole cover over everything else. A tap anywhere closes it. */
@Composable
fun CoverView() = AnimatedContent(Ui.cover, Modifier.fillMaxSize(), { fadeIn(tween(200)) togetherWith fadeOut(tween(160)) using null }, label = "cover") { id ->
  if (id != null) {
    val close = { Ui.cover = null }
    BackHandler(Ui.cover != null, close)
    val at = remember(id) { Covers.uri(id, "o") }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.92f)).pointerInput(Unit) { detectTapGestures { close() } }, Alignment.Center) {
      AsyncImage(
        ImageRequest.Builder(LocalContext.current).data(at).placeholderMemoryCacheKey(Covers.uri(id, "l").toString()).memoryCacheKey(at.toString()).build(),
        "Cover", Modifier.fillMaxSize().systemBarsPadding(), contentScale = ContentScale.Fit,
      )
      IconButton(I.close, "Close", Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(8.dp), color = Color.White, onClick = close)
    }
  }
}

/**
 * The obi: the paper band around the cover of a Japanese record. It says what is in the sleeve: the year at the top,
 * the title along it, the format at the foot. Goes into a box of the cover's size.
 */
@Composable
fun BoxScope.Obi(cover: String?, title: String, top: String = "", foot: String = "", ratio: Float = 0.17f) {
  if (!settings().value.obi) return
  val fill = tint(cover).fill
  val ink = inkOn(fill)
  BoxWithConstraints(Modifier.matchParentSize().clearAndSetSemantics {}) {
    val w = maxWidth * ratio
    val density = LocalDensity.current
    fun size(dp: Float) = with(density) { dp.dp.toSp() }
    val small = (w.value * 0.26f).coerceIn(9f, 12f)
    val big = (w.value * 0.36f).coerceAtMost(19f)
    Column(Modifier.width(w).fillMaxHeight().clip(RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp)).background(fill).padding(vertical = 10.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
      val edge = T.tiny.copy(fontSize = size(small), lineHeight = size(small * 1.25f), fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center)
      Text(top, style = edge, maxLines = 1)
      Text(title, Modifier.weight(1f).padding(vertical = 6.dp).sideways(), style = edge.copy(fontSize = size(big), lineHeight = size(big * 1.3f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(foot.replaceFirst(" ", "\n"), style = edge, maxLines = 2)
    }
  }
}

/** Runs from top to bottom, and takes the room that it takes that way. */
private fun Modifier.sideways() = layout { m, k ->
  val p = m.measure(Constraints(maxWidth = k.maxHeight))
  layout(p.height, k.maxHeight) { p.placeWithLayer((p.height - p.width) / 2, (k.maxHeight - p.height) / 2) { rotationZ = 90f } }
}
