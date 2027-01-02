package org.foxgirls.tenko.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.foxgirls.tenko.data.Repo
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

fun <V> settle() = spring<V>(dampingRatio = 0.82f, stiffness = 380f)

/** Everything that can be pressed gives way a little under the finger. */
fun Modifier.press(enabled: Boolean = true, scale: Float = 0.97f, label: String? = null, role: Role? = Role.Button, onLong: (() -> Unit)? = null, onClick: () -> Unit) = composed {
  val source = remember { MutableInteractionSource() }
  val down by source.collectIsPressedAsState()
  val focus by source.collectIsFocusedAsState()
  val amount by animateFloatAsState(if (down) 1f else 0f, if (down) tween(80) else spring(0.6f, 420f), label = "press")
  val haptic = LocalHapticFeedback.current
  graphicsLayer { val k = 1 - (1 - scale) * amount; scaleX = k; scaleY = k; alpha = (if (enabled) 1f else 0.4f) * (1 - 0.15f * amount) }
    .then(if (focus) Modifier.border(2.dp, c.ring, RoundedCornerShape(10.dp)) else Modifier)
    .combinedClickable(source, null, enabled, role = role, onLongClick = onLong?.let { { haptic.performHapticFeedback(HapticFeedbackType.LongPress); it() } }, onClick = onClick)
    .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
}

@Composable
fun Ico(@DrawableRes icon: Int, modifier: Modifier = Modifier, size: Dp = 22.dp, color: Color = LocalContentColor.current) =
  Icon(painterResource(icon), null, modifier.size(size), color)

@Composable fun blocked() = Repo.blocked.collectAsStateWithLifecycle().value
/** For what is never picked unasked. It can still be opened and played. */
fun Modifier.dimmed(on: Boolean) = if (on) alpha(0.4f) else this

/** A bare icon with a full-size touch area and a spoken name. */
@Composable
fun IconButton(@DrawableRes icon: Int, label: String, modifier: Modifier = Modifier, size: Dp = 22.dp, box: Dp = 46.dp, color: Color = LocalContentColor.current, enabled: Boolean = true, on: Boolean? = null, onClick: () -> Unit) {
  Box(modifier.size(box).press(enabled, 0.84f, label, onClick = onClick).then(if (on != null) Modifier.semantics { stateDescription = if (on) "On" else "Off" } else Modifier), Alignment.Center) {
    Ico(icon, size = size, color = color)
    // What is switched on carries a dot, so that it does not rest on colour alone.
    if (on == true) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(4.dp).background(color, CircleShape))
  }
}
@Composable
fun SolidButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, size: Dp = 26.dp, box: Dp = 52.dp, enabled: Boolean = true, onClick: () -> Unit) =
  Box(modifier.size(box).press(enabled, 0.84f, label, onClick = onClick), Alignment.Center) { Icon(icon, null, Modifier.size(size)) }

enum class Tone { PRIMARY, SECONDARY, GHOST, DANGER }
@Composable
fun Button(text: String, modifier: Modifier = Modifier, kind: Tone = Tone.PRIMARY, @DrawableRes icon: Int? = null, vector: ImageVector? = null, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
  val back = when (kind) { Tone.PRIMARY -> c.primary; Tone.SECONDARY -> c.secondary; Tone.GHOST -> Color.Transparent; Tone.DANGER -> c.destructive }
  val ink = when (kind) { Tone.PRIMARY -> c.onPrimary; Tone.DANGER -> Color.White; else -> c.foreground }
  Row(modifier.heightIn(min = 46.dp).press(enabled && !busy, onClick = onClick).background(back, CircleShape).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.Center, Alignment.CenterVertically) {
    if (busy) Spinner(ink, 18.dp)
    else {
      if (icon != null) Ico(icon, Modifier.padding(end = 8.dp), 18.dp, ink)
      if (vector != null) Icon(vector, null, Modifier.padding(end = 8.dp).size(16.dp), ink)
      Text(text, color = ink, style = T.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

@Composable
fun Spinner(color: Color = c.soft, size: Dp = 22.dp) {
  val turn by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spin")
  Canvas(Modifier.size(size)) { drawArc(color, turn, 270f, false, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)) }
}

@Composable
fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, detail: String? = null, @DrawableRes icon: Int? = null, onClick: () -> Unit) {
  val back by animateColorAsState(if (on) c.primary else c.secondary, label = "chip")
  val ink by animateColorAsState(if (on) c.onPrimary else c.foreground, label = "chip")
  Row(modifier.heightIn(min = 36.dp).press(role = Role.Tab, onClick = onClick).semantics { selected = on }.background(back, CircleShape).padding(horizontal = 14.dp, vertical = 7.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    if (icon != null) Ico(icon, size = 16.dp, color = ink)
    Text(text, style = T.small.copy(fontWeight = FontWeight.Medium), color = ink, maxLines = 1)
    if (detail != null) Text(detail, style = T.figures, color = ink.copy(alpha = 0.65f), maxLines = 1)
  }
}

/** A few choices side by side. The marked one slides. */
@Composable
fun <O> Segments(options: List<Pair<O, String>>, value: O, modifier: Modifier = Modifier, onPick: (O) -> Unit) {
  val at by animateFloatAsState(options.indexOfFirst { it.first == value }.coerceAtLeast(0).toFloat(), settle(), label = "segment")
  BoxWithConstraints(modifier.fillMaxWidth().height(42.dp).background(c.secondary, CircleShape).padding(3.dp)) {
    val w = maxWidth / options.size
    Box(Modifier.offset(x = w * at).width(w).fillMaxHeight().background(c.primary, CircleShape))
    Row { options.forEach { (o, label) ->
      val ink by animateColorAsState(if (o == value) c.onPrimary else c.foreground, label = "segment")
      Box(Modifier.width(w).fillMaxHeight().press(role = Role.Tab) { onPick(o) }.semantics { selected = o == value }, Alignment.Center) { Text(label, style = T.small.copy(fontWeight = FontWeight.Medium), color = ink, maxLines = 1) }
    } }
  }
}

@Composable
fun Switch(on: Boolean) {
  val x by animateFloatAsState(if (on) 1f else 0f, spring(0.7f, 600f), label = "switch")
  val track = lerp(c.input, c.primary, x.coerceIn(0f, 1f))
  val knob = lerp(c.foreground, c.onPrimary, x.coerceIn(0f, 1f))
  Canvas(Modifier.size(44.dp, 26.dp)) {
    drawRoundRect(track, cornerRadius = CornerRadius(size.height))
    drawCircle(knob, size.height / 2 - 3.dp.toPx(), Offset(size.height / 2 + x * (size.width - size.height), size.height / 2))
  }
}

/**
 * A slider in the shadcn look. [origin] is where the filled part starts: at the minimum, or in the middle for values with a sign.
 * [onDone] runs after the finger has left.
 */
@Composable
fun Slider(value: Float, range: ClosedFloatingPointRange<Float>, step: Float, label: String, modifier: Modifier = Modifier, origin: Float = range.start, vertical: Boolean = false, format: (Float) -> String = { "$it" }, color: Color = c.primary, onDone: (Float) -> Unit = {}, onChange: (Float) -> Unit) {
  val haptic = LocalHapticFeedback.current
  val scope = rememberCoroutineScope()
  val span = range.endInclusive - range.start
  fun part(v: Float) = ((v - range.start) / span).coerceIn(0f, 1f)
  fun snap(p: Float) = (range.start + ((p * span) / step).roundToInt() * step).coerceIn(range)
  val at = remember { Animatable(part(value)) }
  var held by remember { mutableStateOf(false) }
  val change by rememberUpdatedState(onChange)
  val done by rememberUpdatedState(onDone)
  val current by rememberUpdatedState(value)
  LaunchedEffect(value, held) { if (!held && abs(at.value - part(value)) > 0.0001f) at.animateTo(part(value), settle()) }
  fun go(p: Float) {
    scope.launch { at.snapTo(p) }
    val v = snap(p)
    if (abs(v - current) > step / 4) {
      if (v == origin && origin != range.start) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
      change(v)
    }
  }
  val knob by animateFloatAsState(if (held) 1.25f else 1f, settle(), label = "knob")
  val rail = c.input.copy(alpha = 0.6f)
  Canvas(
    modifier.then(if (vertical) Modifier.width(36.dp) else Modifier.height(44.dp).fillMaxWidth())
      .semantics {
        contentDescription = label
        stateDescription = format(value)
        progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(value, range)
        setProgress { v -> change(snap(part(v))); done(snap(part(v))); true }
      }
      .pointerInput(range, vertical) {
        val pad = 9.dp.toPx()
        detectTapGestures { o -> val p = (if (vertical) 1 - (o.y - pad) / (size.height - 2 * pad) else (o.x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f); go(p); done(snap(p)) }
      }
      .pointerInput(range, vertical) {
        val length = (if (vertical) size.height else size.width) - 18.dp.toPx()
        var p = 0f
        val start = { _: Offset -> held = true; p = at.value }
        val end = { held = false; done(snap(p)) }
        fun by(d: Float) { p = (p + d / length).coerceIn(0f, 1f); go(p) }
        if (vertical) detectVerticalDragGestures(start, end, end) { e, d -> e.consume(); by(-d) }
        else detectHorizontalDragGestures(start, end, end) { e, d -> e.consume(); by(d) }
      },
  ) {
    val pad = 9.dp.toPx()
    val line = 3.dp.toPx()
    val a = part(origin)
    val b = at.value
    if (vertical) {
      val h = size.height - 2 * pad
      val x = size.width / 2 - line / 2
      drawRoundRect(rail, Offset(x, pad), Size(line, h), CornerRadius(line))
      drawRoundRect(color, Offset(x, pad + h * (1 - maxOf(a, b))), Size(line, h * abs(a - b)), CornerRadius(line))
      drawCircle(color, pad * knob, Offset(size.width / 2, pad + h * (1 - b)))
    } else {
      val w = size.width - 2 * pad
      val y = size.height / 2 - line / 2
      drawRoundRect(rail, Offset(pad, y), Size(w, line), CornerRadius(line))
      drawRoundRect(color, Offset(pad + w * minOf(a, b), y), Size(w * abs(a - b), line), CornerRadius(line))
      drawCircle(color, pad * knob, Offset(pad + w * b, size.height / 2))
    }
  }
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, hint: String = "", showLabel: Boolean = true, keyboard: KeyboardType = KeyboardType.Text, action: ImeAction = ImeAction.Next, onAction: (() -> Unit)? = null, visual: VisualTransformation = VisualTransformation.None, single: Boolean = true, leading: @Composable (() -> Unit)? = null, trailing: @Composable (() -> Unit)? = null) {
  val source = remember { MutableInteractionSource() }
  val focus by source.collectIsFocusedAsState()
  val edge by animateColorAsState(if (focus) c.ring else c.border, label = "field")
  Column(modifier) {
    if (showLabel) Text(label, Modifier.padding(bottom = 6.dp), style = T.small.copy(fontWeight = FontWeight.Medium))
    BasicTextField(
      value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label }, textStyle = T.body.copy(color = c.foreground), singleLine = single, interactionSource = source, cursorBrush = SolidColor(c.foreground), visualTransformation = visual,
      keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = action, autoCorrectEnabled = keyboard == KeyboardType.Text), keyboardActions = if (onAction != null) KeyboardActions { onAction() } else KeyboardActions.Default,
    ) { inner ->
      Row(Modifier.heightIn(min = 48.dp).background(c.card, RoundedCornerShape(14.dp)).border(1.dp, edge, RoundedCornerShape(14.dp)).padding(start = 14.dp, end = if (trailing != null) 2.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) { leading(); Spacer(Modifier.width(10.dp)) }
        Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
          if (value.isEmpty()) Text(hint, color = c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
          inner()
        }
        trailing?.invoke()
      }
    }
  }
}

/** One line of a menu or of the settings. */
@Composable
fun Line(title: String, modifier: Modifier = Modifier, hint: String? = null, @DrawableRes icon: Int? = null, danger: Boolean = false, chosen: Boolean = false, enabled: Boolean = true, onLong: (() -> Unit)? = null, right: @Composable (() -> Unit)? = null, onClick: (() -> Unit)?) {
  val ink = if (danger) c.destructive else c.foreground
  Row(modifier.fillMaxWidth().then(if (onClick != null) Modifier.press(enabled, 0.985f, onLong = onLong, onClick = onClick) else Modifier).semantics(mergeDescendants = true) { if (chosen) selected = true }.heightIn(min = 54.dp).padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    if (icon != null) Ico(icon, size = 20.dp, color = if (danger) ink else c.soft)
    Column(Modifier.weight(1f)) {
      Text(title, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
      if (hint != null) Text(hint, style = T.small, color = c.soft, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    right?.invoke()
    if (chosen) Ico(I.check, size = 20.dp)
  }
}
@Composable
fun Toggle(title: String, on: Boolean, hint: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
  Line(title, Modifier.semantics { role = Role.Switch; stateDescription = if (on) "On" else "Off" }, hint, enabled = enabled, right = { Switch(on) }) { onChange(!on) }

@Composable
fun Heading(text: String, modifier: Modifier = Modifier, action: String? = null, open: (() -> Unit)? = null, onAction: () -> Unit = {}) = Row(modifier.then(if (open != null) Modifier.press(scale = 0.99f, label = "Open $text", onClick = open) else Modifier).fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 26.dp, bottom = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
  Text(text, Modifier.weight(1f).semantics { heading() }, style = T.section)
  if (action != null) Text(action, Modifier.press(onClick = onAction).padding(horizontal = 10.dp, vertical = 4.dp), style = T.small, color = c.soft)
  if (open != null) Ico(I.right, Modifier.padding(end = 10.dp), 20.dp, c.soft)
}

/** Says what is missing and what to do about it. */
@Composable
fun Empty(title: String, text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) = Column(modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
  Text(title, style = T.section, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
  Text(text, Modifier.padding(top = 6.dp), color = c.soft, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
  if (action != null) Button(action, Modifier.padding(top = 18.dp), Tone.SECONDARY, onClick = onAction)
}

/** Parts of a screen rise into place one after another, once. */
@Composable
fun Rise(i: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  var seen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
  val p = remember { Animatable(if (seen) 1f else 0f) }
  LaunchedEffect(Unit) { if (!seen) { seen = true; p.animateTo(1f, tween(420, minOf(i, 8) * 55, FastOutSlowInEasing)) } }
  Box(modifier.graphicsLayer { alpha = p.value; translationY = (1 - p.value) * 24.dp.toPx() }) { content() }
}

/** Three bars that move with the music, and rest when it does. */
@Composable
fun Bars(playing: Boolean, color: Color = c.lamp, size: Dp = 16.dp) {
  val t = rememberInfiniteTransition(label = "bars")
  val on by animateFloatAsState(if (playing) 1f else 0f, tween(250), label = "bars")
  val h = listOf(520, 380, 640).map { t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(it, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bar") }
  Canvas(Modifier.size(size).clearAndSetSemantics { contentDescription = if (playing) "Playing" else "Paused" }) {
    val w = this.size.width / 5
    h.forEachIndexed { i, v ->
      val y = this.size.height * (0.22f + (v.value - 0.22f) * on)
      drawRoundRect(color, Offset(i * 2 * w, this.size.height - y), Size(w, y), CornerRadius(w / 2))
    }
  }
}

/** Play turns into pause: the two halves of the triangle become the bars. */
@Composable
fun PlayShape(playing: Boolean, size: Dp, color: Color = LocalContentColor.current) {
  val x by animateFloatAsState(if (playing) 1f else 0f, spring(0.75f, 500f), label = "play")
  Canvas(Modifier.size(size)) {
    val s = this.size.width / 24
    fun mix(a: Float, b: Float) = (a + (b - a) * x) * s
    val left = Path().apply { moveTo(mix(6f, 5f), mix(3.5f, 4f)); lineTo(mix(13f, 10f), mix(7.75f, 4f)); lineTo(mix(13f, 10f), mix(16.25f, 20f)); lineTo(mix(6f, 5f), mix(20.5f, 20f)); close() }
    val right = Path().apply { moveTo(mix(12.8f, 14f), mix(7.63f, 4f)); lineTo(mix(20f, 19f), mix(12f, 4f)); lineTo(mix(20f, 19f), mix(12f, 20f)); lineTo(mix(12.8f, 14f), mix(16.37f, 20f)); close() }
    val round = androidx.compose.ui.graphics.drawscope.Stroke(1.6f * s, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    for (p in listOf(left, right)) { drawPath(p, color); drawPath(p, color, style = round) }
  }
}

@Composable
fun PlayButton(playing: Boolean, buffering: Boolean, size: Dp, solid: Boolean, color: Color = c.primary, onClick: () -> Unit) {
  val back = if (solid) color else Color.Transparent
  val ink = if (solid) inkOn(color) else c.foreground
  Box(Modifier.size(size).press(scale = 0.9f, label = if (playing) "Pause" else "Play", onClick = onClick).background(back, CircleShape), Alignment.Center) {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(buffering) { slow = false; if (buffering) { delay(500); slow = true } }
    if (slow) Spinner(ink, size * 0.36f) else PlayShape(playing, size * 0.4f, ink)
  }
}

/** The heart pops when it is filled. */
@Composable
fun Heart(on: Boolean, modifier: Modifier = Modifier, size: Dp = 24.dp, onClick: () -> Unit) {
  val pop = remember { Animatable(1f) }
  var before by remember { mutableStateOf(on) }
  LaunchedEffect(on) {
    if (on && !before) { pop.snapTo(0.6f); pop.animateTo(1f, spring(0.38f, Spring.StiffnessMediumLow)) }
    before = on
  }
  Box(modifier.size(46.dp).press(scale = 0.84f, label = if (on) "Remove from favourites" else "Add to favourites", onClick = onClick), Alignment.Center) {
    if (on) Icon(Solid.heart, null, Modifier.size(size).scale(pop.value)) else Ico(I.heart, size = size, color = c.soft)
  }
}

@Composable
fun Stars(value: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) = Row(modifier) {
  for (i in 1..5) Box(Modifier.size(42.dp).press(scale = 0.8f, label = if (i == 1) "1 star" else "$i stars") { onPick(if (i == value) 0 else i) }.semantics { selected = i <= value }, Alignment.Center) {
    val s by animateFloatAsState(if (i <= value) 1f else 0f, spring(0.5f, 500f, 0.01f), label = "star")
    Ico(I.star, size = 24.dp, color = c.input)
    if (s > 0.02f) Icon(Solid.star, null, Modifier.size(22.dp).scale(s.coerceAtLeast(0f)))
  }
}

@Composable
fun Fade(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) = AnimatedVisibility(visible, modifier, fadeIn(tween(180)), fadeOut(tween(140))) { content() }

@Composable
fun Bone(modifier: Modifier) {
  val a by rememberInfiniteTransition(label = "bone").animateFloat(0.45f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "bone")
  Box(modifier.alpha(a).background(c.secondary, RoundedCornerShape(4.dp)))
}
