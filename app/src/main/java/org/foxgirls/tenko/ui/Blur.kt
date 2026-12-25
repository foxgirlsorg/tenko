package org.foxgirls.tenko.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import org.foxgirls.tenko.data.Look
import org.foxgirls.tenko.engine.Covers

/**
 * The cover as a soft light behind something, which runs out into the ground towards the bottom if it is to [fade].
 * A tiny picture is enough for that, and it is soft by itself where the system cannot blur (Android before 12).
 */
@Composable
fun Backdrop(cover: String?, modifier: Modifier, strength: Float = 1f, fade: Boolean = true) {
  val uri = remember(cover) { Covers.uri(cover, "s") } ?: return
  if (settings().value.look == Look.BLACK) return
  val much = (if (c.dark) 0.5f else 0.34f) * strength
  Box(modifier.clipToBounds().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = much }.drawWithContent {
    drawContent()
    if (fade) drawRect(Brush.verticalGradient(0f to Color.Black, 0.3f to Color.Black.copy(alpha = 0.85f), 1f to Color.Transparent), blendMode = BlendMode.DstIn)
  }) {
    AsyncImage(
      ImageRequest.Builder(LocalContext.current).data(uri).size(48).precision(Precision.EXACT).memoryCacheKey("$uri#soft").crossfade(300).build(),
      null, Modifier.fillMaxSize().blur(48.dp), contentScale = ContentScale.Crop,
    )
  }
}
