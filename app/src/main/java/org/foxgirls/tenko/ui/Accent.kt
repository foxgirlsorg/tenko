package org.foxgirls.tenko.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.foxgirls.tenko.data.ACCENT

private val SWATCHES = listOf(ACCENT to "Coral", 0xF0B14A to "Amber", 0x7DB46C to "Green", 0x4FA8A0 to "Teal", 0x5B9BD5 to "Blue", 0xC77DA8 to "Pink", 0x9A958C to "Grey")

/** All hues in a row. As a picture, because a gradient of many colours brings down some graphics drivers. */
private val HUES by lazy { android.graphics.Bitmap.createBitmap(IntArray(360) { android.graphics.Color.HSVToColor(floatArrayOf(it.toFloat(), 1f, 1f)) }, 360, 1, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() }

private fun rgb(v: Int) = Color(v or 0xFF000000.toInt())
private fun hsv(v: Int) = FloatArray(3).also { android.graphics.Color.colorToHSV(v or 0xFF000000.toInt(), it) }
private fun int(h: Float, s: Float, v: Float) = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)) and 0xFFFFFF
fun hex(v: Int) = "#%06x".format(v)
/** Reads de6161, #DE6161 and #d66. */
fun colorOf(text: String): Int? {
  val t = text.trim().removePrefix("#")
  val full = if (t.length == 3) t.map { "$it$it" }.joinToString("") else t
  return if (full.length == 6 && full.all { it.digitToIntOrNull(16) != null }) full.toInt(16) else null
}

/** A few colours to tap, and any other through the picker. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Accent(value: Int) {
  var picking by remember { mutableStateOf(false) }
  FlowRow(Modifier.padding(horizontal = 14.dp)) {
    for ((v, name) in SWATCHES) Swatch(v, name, v == value) { change { it.copy(accent = v) } }
  }
  val own = SWATCHES.none { it.first == value }
  Line("Own colour", hint = if (own) hex(value) else "Any colour, also by its code", icon = I.look, right = { if (own) Box(Modifier.size(26.dp).background(rgb(value), CircleShape)) }) { picking = true }
  if (picking) Picker(value) { picking = false }
}

@Composable
private fun Swatch(v: Int, name: String, on: Boolean, onClick: () -> Unit) =
  Box(Modifier.size(48.dp).press(label = name, onClick = onClick).semantics { selected = on }, Alignment.Center) {
    Box(Modifier.size(34.dp).background(rgb(v), CircleShape), Alignment.Center) { if (on) Ico(I.check, size = 18.dp, color = inkOn(rgb(v))) }
  }

@Composable
private fun Picker(value: Int, onClose: () -> Unit) {
  val start = remember { hsv(value) }
  var h by remember { mutableFloatStateOf(start[0]) }
  var s by remember { mutableFloatStateOf(start[1]) }
  var v by remember { mutableFloatStateOf(start[2]) }
  var code by remember { mutableStateOf(hex(value)) }
  val now = int(h, s, v)
  fun moved() { code = hex(int(h, s, v)) }
  Sheet(onClose, "Own colour") { close ->
    val save = { colorOf(code)?.let { x -> close { change { it.copy(accent = x) } } } ?: Unit }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(16.dp)) {
      Canvas(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(12.dp)).semantics { contentDescription = "Saturation and brightness" }.grab { x, y -> s = x; v = 1 - y; moved() }) {
        drawRect(Color.hsv(h, 1f, 1f))
        drawRect(Brush.horizontalGradient(listOf(Color.White, Color.Transparent)))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        val at = Offset((s * size.width).coerceIn(12.dp.toPx(), size.width - 12.dp.toPx()), ((1 - v) * size.height).coerceIn(12.dp.toPx(), size.height - 12.dp.toPx()))
        drawCircle(rgb(now), 10.dp.toPx(), at)
        drawCircle(Color.White, 10.dp.toPx(), at, style = Stroke(3.dp.toPx()))
      }
      Canvas(Modifier.fillMaxWidth().height(32.dp).clip(CircleShape).semantics {
        contentDescription = "Hue"
        progressBarRangeInfo = ProgressBarRangeInfo(h, 0f..359f)
        setProgress { h = it.coerceIn(0f, 359f); moved(); true }
      }.grab { x, _ -> h = x * 359f; moved() }) {
        drawImage(HUES, dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1))
        val r = size.height / 2 - 3.dp.toPx()
        val at = Offset((h / 359f * size.width).coerceIn(size.height / 2, size.width - size.height / 2), size.height / 2)
        drawCircle(Color.hsv(h, 1f, 1f), r, at)
        drawCircle(Color.White, r, at, style = Stroke(3.dp.toPx()))
      }
      Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(rgb(now), RoundedCornerShape(12.dp)).border(1.dp, c.border, RoundedCornerShape(12.dp)))
        Field(code, { t -> code = t.take(7); colorOf(t)?.let { x -> hsv(x).let { if (it[1] > 0 && it[2] > 0) h = it[0]; s = it[1]; v = it[2] } } }, "Colour code", Modifier.weight(1f), showLabel = false, keyboard = KeyboardType.Ascii, action = ImeAction.Done, onAction = save)
      }
      Row(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(12.dp)) {
        Button("Cancel", Modifier.weight(1f), Tone.SECONDARY) { close {} }
        Button("Use", Modifier.weight(1f), enabled = colorOf(code) != null, onClick = save)
      }
    }
  }
}

/** Follows the finger from the first touch, as parts of the width and the height. */
private fun Modifier.grab(at: (Float, Float) -> Unit) = pointerInput(Unit) {
  awaitEachGesture {
    fun put(o: Offset) = at((o.x / size.width).coerceIn(0f, 1f), (o.y / size.height).coerceIn(0f, 1f))
    val first = awaitFirstDown()
    first.consume(); put(first.position)
    while (true) {
      val e = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
      if (!e.pressed) break
      if (e.positionChange() != Offset.Zero) { e.consume(); put(e.position) }
    }
  }
}
