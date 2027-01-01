package org.foxgirls.tenko.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.foxgirls.tenko.data.Feature
import org.foxgirls.tenko.data.LyricLine
import org.foxgirls.tenko.data.Lyrics
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.Word
import org.foxgirls.tenko.data.count
import org.foxgirls.tenko.engine.Actions
import org.foxgirls.tenko.engine.Connect
import org.foxgirls.tenko.engine.Playback
import org.foxgirls.tenko.engine.PlayerState
import org.foxgirls.tenko.engine.Shuffle
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private enum class Pane { COVER, LYRICS }
private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
/** 0 before [a], 1 after [b] */
private fun ramp(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)

/**
 * The small player over the tab bar and the full one are the same thing: pulling it up grows the cover from one
 * place to the other, and everything between follows the finger.
 */
@Composable
fun Player(foot: Dp, rail: Dp, tabs: @Composable () -> Unit) {
  val p by player()
  // Within its bounds a hard throw stops at the edge of the screen instead of flying past it.
  val open = remember { Animatable(0f).apply { updateBounds(0f, 1f) } }
  /** How fast the finger let go, for the animation that [Ui.player] starts */
  var thrown by remember { mutableFloatStateOf(0f) }
  val scope = rememberCoroutineScope()
  var pane by remember { mutableStateOf(Pane.COVER) }
  /** How far the queue has been pulled up over the player */
  val shelf = remember { Animatable(0f).apply { updateBounds(0f, 1f) } }
  var flung by remember { mutableFloatStateOf(0f) }
  LaunchedEffect(Ui.queue) {
    val speed = if (flung != 0f) flung else shelf.velocity
    flung = 0f
    shelf.animateTo(if (Ui.queue) 1f else 0f, spring(0.9f, 320f), speed)
  }
  LaunchedEffect(Ui.player) {
    if (!Ui.player) Ui.queue = false
    val speed = if (thrown != 0f) thrown else open.velocity
    thrown = 0f
    open.animateTo(if (Ui.player) 1f else 0f, spring(0.9f, 320f), speed)
    if (!Ui.player) pane = Pane.COVER
  }
  LaunchedEffect(p.error, p.key) { p.error?.let { org.foxgirls.tenko.data.Repo.say(it.text) } }
  LaunchedEffect(p.song == null) { if (p.song == null) { Ui.player = false; Ui.full = false } }
  val song = p.song
  val wide = isWide()
  val (edgeLeft, edgeRight) = edges()
  Bars(status = Ui.player && (wide || Ui.full), all = Ui.player && Ui.full)
  BoxWithConstraints(Modifier.fillMaxSize()) {
    val h = with(LocalDensity.current) { maxHeight.toPx() }
    val bar = foot + if (wide) 0.dp else TAB_HEIGHT
    val rest = with(LocalDensity.current) { (maxHeight - bar - MINI_HEIGHT - 8.dp).toPx() }
    if (wide && p.song != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(bar + 8.dp + MINI_HEIGHT / 2).background(c.background))
    if (wide) Box(Modifier.graphicsLayer { translationX = -open.value * size.width }) { tabs() }
    else Box(Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = open.value * size.height }, Alignment.BottomCenter) {
      // Lists end behind the strip instead of showing through the gap under it.
      if (p.song != null) Box(Modifier.fillMaxWidth().height(bar + 8.dp + MINI_HEIGHT / 2).background(c.background))
      tabs()
    }
    if (song == null) return@BoxWithConstraints
    fun settleAt(v: Float) {
      val up = if (abs(v) > 900) v < 0 else open.value > 0.5f
      if (up == Ui.player) scope.launch { open.animateTo(if (up) 1f else 0f, spring(0.9f, 320f), -v / rest) } else { thrown = -v / rest; Ui.player = up }
    }
    fun shelve(v: Float) {
      val up = if (abs(v) > 900) v < 0 else shelf.value > if (Ui.queue) 0.75f else 0.25f
      if (up == Ui.queue) scope.launch { shelf.animateTo(if (up) 1f else 0f, spring(0.9f, 320f), -v / h) } else { flung = -v / h; Ui.queue = up }
    }
    // The pull that opens the player ends there: only the next one gets to the queue.
    var opened by remember { mutableStateOf(false) }
    val drag = Modifier.draggable(rememberDraggableState { d ->
      scope.launch {
        if (opened && open.value >= 1f && (d < 0 || shelf.value > 0f)) shelf.snapTo((shelf.value - d / h).coerceIn(0f, 1f))
        else open.snapTo((open.value - d / rest).coerceIn(0f, 1f))
      }
    }, Orientation.Vertical, onDragStarted = { opened = Ui.player && open.value >= 1f }, onDragStopped = { v -> if (shelf.value > 0f) shelve(v) else settleAt(v) })
    if (Ui.player && !Ui.queue && pane == Pane.COVER) PredictiveBackHandler { events ->
      try { events.collect { open.snapTo(1 - 0.35f * it.progress) }; Ui.player = false } catch (e: CancellationException) { open.animateTo(1f, settle()); throw e }
    }
    BackHandler(Ui.player && !Ui.queue && pane != Pane.COVER) { pane = Pane.COVER }
    if (Ui.player && Ui.queue) PredictiveBackHandler { events ->
      try { events.collect { shelf.snapTo(1 - 0.35f * it.progress) }; Ui.queue = false } catch (e: CancellationException) { shelf.animateTo(1f, settle()); throw e }
    }

    val moving by remember { derivedStateOf { open.value > 0.001f } }
    // The sheet: from a strip with round corners over the tab bar to the whole screen
    val whole = moving || Ui.player
    // While it is small it keeps clear of the rail, which would not get its touches otherwise.
    val off = if (whole) rail else 0.dp
    val end = if (wide) edgeRight else 0.dp
    Box(Modifier.padding(start = rail - off).fillMaxWidth().graphicsLayer {
      val o = open.value
      translationY = mix(rest, 0f, o)
    }.height(if (whole) maxHeight else MINI_HEIGHT).then(if (Ui.queue) Modifier.clearAndSetSemantics {} else Modifier).then(drag)) {
      val side = 10.dp
      val card = c.card
      val ground = ground(tint(song.coverArt))
      Canvas(Modifier.fillMaxSize()) {
        val o = open.value
        val x = mix((side + off).toPx(), 0f, ramp(o, 0f, 0.35f))
        val z = mix((side + end).toPx(), 0f, ramp(o, 0f, 0.35f))
        val r = mix(14.dp.toPx(), 0f, ramp(o, 0.1f, 0.9f))
        drawRoundRect(androidx.compose.ui.graphics.lerp(card, ground, ramp(o, 0f, 0.6f)), Offset(x, 0f), Size(size.width - x - z, mix(MINI_HEIGHT.toPx(), h, ramp(o, 0f, 0.35f))), CornerRadius(r))
      }
      Mini(p, song, Modifier.padding(start = side + off, end = side + end).graphicsLayer { alpha = 1 - ramp(open.value, 0f, 0.25f) }.then(if (Ui.player) Modifier.clearAndSetSemantics {} else Modifier)) { Ui.player = true }
      if (whole) this@BoxWithConstraints.Full(p, song, pane, { pane = it }, { open.value }, foot, rail, drag)
      else Cover(song.coverArt, Modifier.padding(start = side + 8.dp, top = 8.dp).size(MINI_HEIGHT - 16.dp))
    }
    val shelved by remember { derivedStateOf { shelf.value > 0.001f } }
    if (shelved || Ui.queue) {
      // At its top the list hands the finger over, and pulling on takes the whole queue down.
      val pulls = remember(h) {
        object : NestedScrollConnection {
          private fun pull(y: Float): Offset { scope.launch { shelf.snapTo((shelf.value - y / h).coerceIn(0f, 1f)) }; return Offset(0f, y) }
          override fun onPreScroll(available: Offset, source: NestedScrollSource) = if (source == NestedScrollSource.UserInput && available.y < 0 && shelf.value < 1f) pull(available.y) else Offset.Zero
          override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = if (source == NestedScrollSource.UserInput && available.y > 0) pull(available.y) else Offset.Zero
          override suspend fun onPreFling(available: Velocity): Velocity { if (shelf.value >= 1f) return Velocity.Zero; shelve(available.y); return available }
        }
      }
      Canvas(Modifier.fillMaxSize()) { drawRect(Color.Black, alpha = 0.5f * shelf.value) }
      QueueView(p, song, foot, Modifier.graphicsLayer {
        translationY = (1 - shelf.value) * size.height
        val r = 20.dp.toPx() * (1 - ramp(shelf.value, 0.85f, 1f))
        shape = RoundedCornerShape(topStart = r, topEnd = r)
        clip = r > 0f
      }.nestedScroll(pulls).draggable(rememberDraggableState { d -> scope.launch { shelf.snapTo((shelf.value - d / h).coerceIn(0f, 1f)) } }, Orientation.Vertical, onDragStopped = { shelve(it) }))
    }
    AnimatedVisibility(Ui.full && Ui.player, enter = fadeIn(tween(260)) + scaleIn(tween(320), 0.96f), exit = fadeOut(tween(200)) + scaleOut(tween(240), 0.96f)) { Fullscreen(p, song) }
  }
}

@Composable
private fun Mini(p: PlayerState, song: Song, modifier: Modifier, onOpen: () -> Unit) {
  val at = position(p, 500)
  val color = tint(song.coverArt).text
  val rail = c.input
  Box(modifier.fillMaxWidth().height(MINI_HEIGHT).pointerInput(Unit) {
    var sum = 0f
    detectHorizontalDragGestures({ sum = 0f }, { if (sum < -48.dp.toPx()) Playback.skip() else if (sum > 48.dp.toPx()) Playback.back() }) { e, d -> e.consume(); sum += d }
  }) {
    Row(Modifier.fillMaxSize().press(scale = 0.99f, label = "Open the player: ${song.title}", onClick = onOpen).padding(start = MINI_HEIGHT + 2.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      AnimatedContent(song, Modifier.weight(1f), { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) using SizeTransform(false) }, contentKey = { it.id }, label = "mini") { s ->
        Column {
          Text(s.title, style = T.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(p.away?.let { "Playing on $it" } ?: p.streamTitle ?: s.artist.orEmpty(), style = T.small, color = if (p.away != null) c.primary else c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
      SolidButton(Solid.previous, "Previous", size = 20.dp, box = 46.dp) { Playback.back() }
      PlayButton(p.wanted, p.buffering && p.wanted, 48.dp, false) { Playback.toggle() }
      SolidButton(Solid.next, "Next", size = 20.dp, box = 46.dp) { Playback.skip() }
    }
    if (p.duration > 0) Canvas(Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp).fillMaxWidth().height(2.dp)) {
      drawRoundRect(rail.copy(alpha = 0.5f), cornerRadius = CornerRadius(2f))
      drawRoundRect(color, size = Size(size.width * (at.value / p.duration.toFloat()).coerceIn(0f, 1f), size.height), cornerRadius = CornerRadius(2f))
    }
  }
}

/** The flat tone behind the player: the ground with a little of the cover in it. */
@Composable
private fun ground(tint: Tint, much: Float = 1f): Color {
  val s = settings().value
  val part = if (!s.coverColor || s.look == org.foxgirls.tenko.data.Look.BLACK) 0f else if (isDark(s.look)) 0.2f else 0.15f
  return animateColorAsState(androidx.compose.ui.graphics.lerp(c.background, tint.fill, part * much), tween(500), label = "ground").value
}

/**
 * One stage and what belongs under it. The stage holds the cover or the lyrics; title and controls never
 * move. What is needed once in a while is in the menu.
 */
@Composable
private fun BoxWithConstraintsScope.Full(p: PlayerState, song: Song, pane: Pane, onPane: (Pane) -> Unit, open: () -> Float, foot: Dp, rail: Dp, drag: Modifier) {
  val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
  val wide = isWide()
  val w = maxWidth
  val h = maxHeight
  val (edgeLeft, edgeRight) = edges()
  // On its side: the sleeve fills the left from edge to edge, and the controls get the whole rest.
  val sleeve = minOf(h, w * 0.54f)
  val left = if (wide) edgeLeft + sleeve else maxOf(0.dp, (w - 560.dp) / 2)
  val width = if (wide) w - left - edgeRight else minOf(w, 560.dp)
  val stageX = if (wide) edgeLeft else left
  val stageWidth = if (wide) sleeve else width
  val stageTop = if (wide) 8.dp else top + 32.dp
  val stageHeight = h - stageTop - if (wide) 0.dp else CONTROLS + foot
  val big = if (wide) sleeve else minOf(width - 48.dp, stageHeight - 24.dp)
  val bigX = stageX + (stageWidth - big) / 2
  val bigY = if (wide) (h - big) / 2 else stageTop + (stageHeight - big) / 2
  val away by animateFloatAsState(if (pane == Pane.COVER) 0f else 1f, spring(0.9f, 340f), label = "pane")
  val tint = tint(song.coverArt)
  val ground = ground(tint)
  val ink = readable(tint.fill, ground)
  fun late(a: Float, b: Float) = Modifier.graphicsLayer { alpha = ramp(open(), a, b) }

  // A handle instead of a bar: pulling down closes, and so does a tap.
  Box(Modifier.padding(start = left, top = if (wide) 0.dp else top).size(width, 32.dp).then(late(0.5f, 0.9f)).press(scale = 0.9f, label = "Close the player") { Ui.player = false }, Alignment.Center) {
    Box(Modifier.size(36.dp, 4.dp).background(c.foreground.copy(alpha = 0.28f), RoundedCornerShape(2.dp)))
  }

  // The cover, on its way up from the small player
  val drift = remember { Animatable(0f) }
  val scope = rememberCoroutineScope()
  LaunchedEffect(p.key) { drift.snapTo(0f) }
  Box(Modifier.size(big).graphicsLayer {
    val o = open()
    val s = mix((MINI_HEIGHT - 16.dp).toPx(), size.width * (1 - 0.06f * away), o) / size.width
    val inset = size.width * 0.03f * away * o
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = s
    scaleY = s
    translationX = mix((18.dp + rail).toPx(), bigX.toPx() + inset, o) + drift.value
    translationY = mix(8.dp.toPx(), bigY.toPx() + inset, o)
    alpha = 1 - away * ramp(o, 0.4f, 0.9f)
  }.pointerInput(Unit) {
    val far = size.width * 0.28f
    detectHorizontalDragGestures(onDragCancel = { scope.launch { drift.animateTo(0f, settle()) } }, onDragEnd = {
      scope.launch {
        val s = Connect.shown.value
        val go = if (drift.value < -far && (s.index < s.count - 1 || s.repeat == 2)) -1 else if (drift.value > far && s.index > 0) 1 else 0
        if (go == 0) drift.animateTo(0f, settle())
        else {
          drift.animateTo(go * size.width * 1.3f, tween(150))
          if (go < 0) Playback.skip() else Playback.jump(s.index - 1)
        }
      }
    }) { e, d -> e.consume(); scope.launch { drift.snapTo(drift.value + d) } }
  }.then(if (wide) Modifier.clipToBounds() else Modifier)) {
    AnimatedContent(p.key to song, Modifier.fillMaxSize(), {
      val before = Connect.shownQueue.value.indexOfFirst { it.key == initialState.first }
      val on = Connect.shownQueue.value.indexOfFirst { it.key == targetState.first }
      val dir = if (before < 0 || on >= before) 1 else -1
      (slideInHorizontally(tween(320)) { it * dir } + fadeIn(tween(260))) togetherWith (slideOutHorizontally(tween(320)) { -it * dir / 2 } + fadeOut(tween(200))) using SizeTransform(false)
    }, contentKey = { it.first }, label = "cover") { (_, s) ->
      val rest by animateFloatAsState(if (p.wanted || wide) 1f else 0.94f, spring(0.7f, 300f), label = "rest")
      Box(Modifier.fillMaxSize().graphicsLayer { val k = mix(1f, rest, open()); scaleX = k; scaleY = k }) {
        Cover(s.coverArt, Modifier.fillMaxSize(), large = true, corner = if (wide) 0.dp else 4.dp)
      }
    }
  }

  // The lyrics, in the same place
  if (pane != Pane.COVER || away > 0.01f) Box(Modifier.padding(start = stageX, top = stageTop).size(stageWidth, stageHeight).graphicsLayer { alpha = ramp(away, 0.3f, 1f) * ramp(open(), 0.6f, 1f); translationY = (1 - away) * 24.dp.toPx() }.clipToBounds()) { LyricsPane(p, song) }

  Column(Modifier.padding(start = left).width(width).align(if (wide) Alignment.CenterStart else Alignment.BottomStart).then(if (wide) Modifier.heightIn(max = 460.dp).fillMaxHeight().padding(top = 36.dp, start = 12.dp, end = 12.dp) else Modifier).padding(bottom = foot + 6.dp).then(late(0.45f, 0.9f)).then(if (wide) Modifier else drag)) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
      Names(p, song, Modifier.weight(1f), if (wide) T.display else T.title, if (wide) T.section.copy(fontWeight = FontWeight.Normal) else T.body)
      if (!song.isRadio) Heart(song.isStarred, size = 24.dp) { Actions.star("song", song.id, !song.isStarred) }
    }
    Spacer(if (wide) Modifier.weight(1f) else Modifier.height(8.dp))
    SeekBar(p, ink)
    Row(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 420.dp).fillMaxWidth().padding(horizontal = if (wide) 0.dp else 14.dp, vertical = if (wide) 4.dp else 14.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) { Buttons(p, ink, wide) }
    if (wide) Spacer(Modifier.weight(1f))
    p.away?.let { Text("Playing on $it", Modifier.fillMaxWidth().press(label = "Devices") { Ui.devices = true }.padding(horizontal = 24.dp, vertical = 2.dp), style = T.small, color = c.primary, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    val connect = Feature.CONNECT in Repo.features.collectAsStateWithLifecycle().value
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
      val hi = c.foreground
      val lo = c.soft
      IconButton(I.lyrics, "Lyrics", color = if (pane == Pane.LYRICS) hi else lo, on = pane == Pane.LYRICS) { onPane(if (pane == Pane.LYRICS) Pane.COVER else Pane.LYRICS) }
      IconButton(I.full, "Full screen", color = lo) { Ui.full = true }
      if (connect) IconButton(I.devices, "Devices", color = if (p.away != null) c.primary else lo) { Ui.devices = true }
      IconButton(I.queue, "Queue", color = lo) { Ui.queue = true }
      IconButton(I.more, "More", color = lo) { Ui.menu = Menu(listOf(song), From.Player) }
    }
  }
}

private val CONTROLS = 292.dp

/** [tight] is for a phone on its side, where the row is short. Another device cannot be told to shuffle or repeat. */
@Composable
private fun Buttons(p: PlayerState, color: Color, tight: Boolean) {
  val side = if (tight) 40.dp else 46.dp
  val skip = if (tight) 52.dp else 60.dp
  if (p.away == null) Box {
    val on = p.shuffle != Shuffle.OFF
    val smart = p.shuffle == Shuffle.SMART
    IconButton(I.shuffle, if (smart) "Shuffle: smart" else if (on) "Shuffle: on" else "Shuffle: off", box = side, color = if (on) color else c.soft, on = on) { Playback.shuffle() }
    if (smart) Ico(I.mix, Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 2.dp), 13.dp, color)
  }
  SolidButton(Solid.previous, "Previous", size = 28.dp, box = skip) { Playback.back() }
  PlayButton(p.wanted, p.buffering && p.wanted, 72.dp, true, color) { Playback.toggle() }
  SolidButton(Solid.next, "Next", size = 28.dp, box = skip, enabled = p.index < p.count - 1 || p.repeat == 2) { Playback.skip() }
  if (p.away == null) IconButton(if (p.repeat == 1) I.repeatOne else I.repeat, when (p.repeat) { 0 -> "Repeat: off"; 1 -> "Repeat: this song"; else -> "Repeat: the queue" }, box = side, color = if (p.repeat > 0) color else c.soft, on = p.repeat > 0) { Playback.repeat() }
}

/** Hides the system's bars; [status] alone keeps the gestures as they are. */
@Composable
private fun Bars(status: Boolean, all: Boolean) {
  val view = LocalView.current
  val window = androidx.activity.compose.LocalActivity.current?.window ?: return
  val type = if (all) androidx.core.view.WindowInsetsCompat.Type.systemBars() else if (status) androidx.core.view.WindowInsetsCompat.Type.statusBars() else 0
  DisposableEffect(window, type) {
    val bars = androidx.core.view.WindowCompat.getInsetsController(window, view)
    bars.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    if (type != 0) bars.hide(type)
    onDispose { if (type != 0) bars.show(type) }
  }
}

/** Nothing but the words, or the cover when there are none. A tap brings the controls for a moment. */
@Composable
private fun Fullscreen(p: PlayerState, song: Song) {
  BackHandler { Ui.full = false }
  val tint = tint(song.coverArt)
  val ground = ground(tint, 1.3f)
  val ink = readable(tint.fill, ground)
  var shown by remember { mutableStateOf(true) }
  var touches by remember { mutableIntStateOf(0) }
  LaunchedEffect(shown, touches, p.wanted) { if (shown && p.wanted) { kotlinx.coroutines.delay(3500); shown = false } }
  val tap: () -> Unit = { shown = !shown; touches++ }
  val r by remote("lyrics", song.id) { if (song.isRadio) emptyList() else listOfNotNull(lyrics(song.id)) }
  val words = r.data?.firstOrNull()
  BoxWithConstraints(Modifier.fillMaxSize().keepScreenOn().background(ground).pointerInput(Unit) { detectTapGestures { tap() } }.semantics { onClick("Show the controls") { shown = true; touches++; true } }) {
    Backdrop(song.coverArt, Modifier.matchParentSize(), 0.7f, fade = false)
    val wide = maxWidth > maxHeight
    val side = minOf(maxWidth, maxHeight) - if (wide) 64.dp else 48.dp
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
      if (words == null) Column(if (words == null && !wide) Modifier.fillMaxWidth() else Modifier.padding(start = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(side)) {
          Cover(song.coverArt, Modifier.fillMaxSize(), large = true)
        }
      }
      if (words != null) Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = if (wide) 40.dp else 0.dp)) { Lines(p, words, true, tap) }
      else if (wide) {
        // The controls name the song too, so only one of them is there at a time.
        val there by animateFloatAsState(if (shown) 0f else 1f, tween(220), label = "names")
        Names(p, song, Modifier.weight(1f).padding(horizontal = 32.dp).graphicsLayer { alpha = there }.then(if (shown) Modifier.clearAndSetSemantics {} else Modifier), T.display, T.section)
      }
    }
    // The position stays visible as a line along the edge.
    val at = position(p, 250)
    if (p.duration > 0) Canvas(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp)) { drawRect(ink, size = Size(size.width * (at.value / p.duration.toFloat()).coerceIn(0f, 1f), size.height)) }
    AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(180)) + slideInVertically { it / 4 }, exit = fadeOut(tween(260)) + slideOutVertically { it / 4 }) {
      Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to ground.copy(alpha = 0f), 0.2f to ground, 1f to ground)).pointerInput(Unit) { detectTapGestures { touches++ } }.padding(top = if (wide) 36.dp else 60.dp, bottom = if (wide) 12.dp else 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
          Names(p, song, Modifier.weight(1f), T.section, T.body)
          if (wide) Buttons(p, ink, true)
          IconButton(I.unfull, "Leave full screen") { Ui.full = false }
        }
        SeekBar(p, ink)
        if (!wide) Row(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 420.dp).fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) { Buttons(p, ink, false) }
      }
    }
  }
}

@Composable
private fun Names(p: PlayerState, song: Song, modifier: Modifier, title: androidx.compose.ui.text.TextStyle, small: androidx.compose.ui.text.TextStyle) {
  val nav = LocalNav.current
  AnimatedContent(song, modifier, { fadeIn(tween(240, 60)) togetherWith fadeOut(tween(120)) using SizeTransform(false) }, contentKey = { it.id }, label = "names") { s ->
    Column {
      Text(s.title, if (s.albumId != null) Modifier.press(scale = 0.98f) { Ui.player = false; Ui.full = false; nav.open(AlbumRoute(s.albumId)) } else Modifier, style = title, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(
        p.streamTitle ?: s.artist.orEmpty(), Modifier.then(if (s.artistId != null) Modifier.press(scale = 0.98f) { Ui.player = false; Ui.full = false; nav.open(ArtistRoute(s.artistId)) } else Modifier),
        style = small, color = c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/** Drag anywhere on it. The bar grows under the finger, and the time follows. */
@Composable
private fun SeekBar(p: PlayerState, color: Color) {
  val at = position(p)
  var held by remember { mutableStateOf<Float?>(null) }
  val thick by animateFloatAsState(if (held != null) 1f else 0f, settle(), label = "seek")
  val rail = c.input.copy(alpha = 0.55f)
  val d = p.duration
  val can = p.seekable && d > 0
  val seconds by remember(p) { derivedStateOf { (held?.let { (it * d).toLong() } ?: at.value) / 1000 } }
  Column(Modifier.padding(horizontal = 24.dp)) {
    Canvas(Modifier.fillMaxWidth().height(32.dp).semantics {
      contentDescription = "Position"
      stateDescription = "${time(seconds)} of ${time(d / 1000)}"
      progressBarRangeInfoOf(seconds.toFloat(), d / 1000f)
      if (can) setProgress { Playback.seek((it * 1000).toLong()); true }
    }.then(if (!can) Modifier else Modifier.pointerInput(d) {
      detectTapGestures { Playback.seek((it.x / size.width * d).toLong().coerceIn(0, d)) }
    }.pointerInput(d) {
      detectHorizontalDragGestures({ held = (it.x / size.width).coerceIn(0f, 1f) }, { held?.let { Playback.seek((it * d).toLong()) }; held = null }, { held = null }) { e, x -> e.consume(); held = ((held ?: 0f) + x / size.width).coerceIn(0f, 1f) }
    })) {
      val part = if (d <= 0) 0f else held ?: (at.value / d.toFloat()).coerceIn(0f, 1f)
      val line = mix(4.dp.toPx(), 9.dp.toPx(), thick)
      val y = (size.height - line) / 2
      drawRoundRect(rail, Offset(0f, y), Size(size.width, line), CornerRadius(line))
      if (part > 0) drawRoundRect(color, Offset(0f, y), Size(maxOf(line, size.width * part), line), CornerRadius(line))
      if (can) drawCircle(color, mix(6.dp.toPx(), 9.dp.toPx(), thick), Offset((size.width * part).coerceIn(6.dp.toPx(), size.width - 6.dp.toPx()), size.height / 2))
    }
    Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, Arrangement.SpaceBetween) {
      Text(time(seconds), style = T.figures, color = c.soft)
      Text(if (d > 0) time(d / 1000) else "Live", style = T.figures, color = c.soft)
    }
  }
}
private fun androidx.compose.ui.semantics.SemanticsPropertyReceiver.progressBarRangeInfoOf(v: Float, max: Float) {
  if (max > 0) this[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo] = androidx.compose.ui.semantics.ProgressBarRangeInfo(v.coerceIn(0f, max), 0f..max)
}

@Composable
private fun LyricsPane(p: PlayerState, song: Song) {
  if (song.isRadio) return Empty("No lyrics", "A radio station does not send any.")
  var attempt by remember { mutableIntStateOf(0) }
  // An answer without lyrics is an answer too, so it is wrapped to be kept.
  val r by remote("lyrics", song.id, attempt = attempt) { listOfNotNull(lyrics(song.id)) }
  val l = r.data?.firstOrNull()
  if (l == null) return when {
    r.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner() }
    r.offline -> Empty("No connection", "Lyrics come from the server.", action = "Try again") { attempt++ }
    else -> Empty("No lyrics", "The server has none for this song.")
  }
  Box(Modifier.keepScreenOn()) { Lines(p, l, false) }
}

private class Place(val boxes: List<Rect>, val rtl: Boolean)
/** Where a word stands, with one box for each row it runs over. */
private fun TextLayoutResult.place(w: Word) = Place(
  (w.from until minOf(w.to, layoutInput.text.length)).groupBy { getLineForOffset(it) }.values.map { row ->
    val letters = row.map { getBoundingBox(it) }
    Rect(letters.minOf { it.left }, letters.minOf { it.top }, letters.maxOf { it.right }, letters.maxOf { it.bottom })
  },
  getBidiRunDirection(w.from) == ResolvedTextDirection.Rtl,
)

/** How long the haze around a word takes to clear once it has been sung, in ms */
private const val HAZE = 450f

/**
 * Fills a line of lyrics word by word, each for as long as it is sung. The light has no edge: it comes in as a blur
 * that sharpens behind it. [much] is how far the line is lit.
 */
@Composable
private fun Modifier.sung(words: List<Word>, laid: TextLayoutResult?, color: Color, at: State<Long>, much: () -> Float): Modifier {
  val places = remember(words, laid) { laid?.let { l -> words.map { l.place(it) } } }
  val area = remember { Path() }
  val haze = rememberGraphicsLayer()
  return drawWithContent {
    drawContent()
    val lit = much()
    if (laid == null || places == null || lit <= 0f) return@drawWithContent
    val ms = at.value
    val reach = 30.dp.toPx()
    // Before Android 12 there is no blur, and the soft edge has to do.
    if (Build.VERSION.SDK_INT >= 31 && words.any { ms > it.start && ms < it.end + HAZE }) {
      val r = 7.dp.toPx()
      haze.renderEffect = BlurEffect(r, r, TileMode.Decal)
      haze.record {
        words.forEachIndexed { n, w ->
          val left = minOf((ms - w.start) / 150f, 1f - (ms - w.end) / HAZE, 1f)
          // Its edge is steeper than that of the letters, so the blur runs ahead of them.
          if (left > 0f) light(laid, places[n], color, w.part(ms), reach, reach / 3, lit * left)
        }
      }
      drawLayer(haze)
    }
    area.rewind()
    words.forEachIndexed { n, w -> if (w.part(ms) >= 1f) places[n].boxes.forEach { area.addRect(it) } }
    clipPath(area) { drawText(laid, color, alpha = lit) }
    words.forEachIndexed { n, w -> val part = w.part(ms); if (part > 0f && part < 1f) light(laid, places[n], color, part, reach, reach, lit) }
  }
}

/** Lights [part] of a word, fading out over the last [edge]. It ends [reach] past the word, so that all of it is lit by then. */
private fun DrawScope.light(laid: TextLayoutResult, place: Place, color: Color, part: Float, reach: Float, edge: Float, alpha: Float) {
  var head = part * (place.boxes.sumOf { it.width.toDouble() }.toFloat() + reach)
  for (b in place.boxes) {
    if (head <= 0f) break
    val from = if (place.rtl) b.right - head + edge else b.left + head - edge
    val to = if (place.rtl) b.right - head else b.left + head
    // A gradient is always given from left to right.
    val brush = if (place.rtl) Brush.horizontalGradient(listOf(color.copy(alpha = 0f), color), to, from) else Brush.horizontalGradient(listOf(color, color.copy(alpha = 0f)), from, to)
    clipRect(b.left, b.top, b.right, b.bottom) { drawText(laid, brush, alpha = alpha) }
    head -= b.width
  }
}

private const val DOTS = 3

/** Dots that hop slowly one after another while nobody sings, by the clock of the song, so they rest when it does. They fill until the singing goes on. */
@Composable
private fun Dots(x: LyricLine, large: Boolean, at: State<Long>, modifier: Modifier) {
  val color = c.foreground
  Canvas(modifier.height(if (large) 42.dp else 33.dp).clearAndSetSemantics { contentDescription = "Instrumental" }) {
    val start = x.start ?: 0L
    val ms = (at.value - start).coerceAtLeast(0)
    val r = (if (large) 7.dp else 5.5.dp).toPx()
    repeat(DOTS) { n ->
      val hop = maxOf(0f, sin(ms / 320f - n * 0.9f)) * 9.dp.toPx()
      val middle = Offset(r + n * r * 3.6f, size.height * 0.62f - hop)
      val part = if (x.end == null) 1f else (ms.toFloat() / (x.end - start) * DOTS - n).coerceIn(0f, 1f)
      drawCircle(color.copy(alpha = 0.3f), r, middle)
      if (part > 0f) clipRect(right = middle.x - r + 2 * r * part) { drawCircle(color, r, middle) }
    }
  }
}

/** How long dots take to fold away, in ms. The list has to move for longer, to end up in the right place. */
private const val FOLD = 260

/** Brings a line to [top]. Every frame looks where it is by then, because dots above it may be folding away. */
private suspend fun LazyListState.glide(line: Int, top: Int) {
  fun left() = layoutInfo.visibleItemsInfo.find { it.index == line }?.let { (it.offset - top).toFloat() }
  if (left() == null) animateScrollToItem(line, -top)
  val from = left() ?: return
  scroll { animate(0f, 1f, animationSpec = tween(FOLD + 180)) { part, _ -> left()?.let { scrollBy(it - from * (1 - part)) } } }
}

@Composable
private fun Lines(p: PlayerState, l: Lyrics, large: Boolean, onTap: (() -> Unit)? = null) = BoxWithConstraints {
  val list = rememberLazyListState()
  val at = position(p, 80)
  val line by remember(l) { derivedStateOf { if (l.synced) l.lineAt(at.value + 150) else -1 } }
  val touched by list.interactionSource.collectIsDraggedAsState()
  var free by remember { mutableStateOf(false) }
  LaunchedEffect(touched) { if (touched) free = true else if (free) { kotlinx.coroutines.delay(3500); free = false } }
  val middle = with(LocalDensity.current) { (maxHeight * if (large) 0.34f else 0.18f).roundToPx() }
  var first by remember { mutableStateOf(true) }
  // The line that was pressed, until the player gets there. Otherwise the list would first go back to the line before.
  var aim by remember(l) { mutableIntStateOf(-1) }
  LaunchedEffect(aim, line) { if (aim >= 0) { if (line != aim) kotlinx.coroutines.delay(2000); aim = -1 } }
  val target = if (aim >= 0) aim else line
  LaunchedEffect(target, free) {
    if (!l.synced || free) return@LaunchedEffect
    if (first) list.scrollToItem(maxOf(0, target), -middle) else list.glide(maxOf(0, target), middle)
    first = false
  }
  // The last lines dissolve into the ground, so that nothing is cut through the middle.
  val fade = Modifier.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val e = 56.dp.toPx() / size.height
    drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, e / 2 to Color.Black, 1 - e to Color.Black, 1f to Color.Transparent), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
  }
  val type = if (large) T.display.copy(fontSize = 34.sp, lineHeight = 42.sp) else T.display.copy(fontSize = 26.sp, lineHeight = 33.sp)
  LazyColumn(Modifier.fillMaxSize().then(fade), list, PaddingValues(start = 24.dp, end = 24.dp, top = 28.dp, bottom = maxHeight * 0.5f)) {
    itemsIndexed(l.lines) { i, x ->
      val lit by animateFloatAsState(if (!l.synced) 0.6f else if (i == line) 1f else 0f, tween(260), label = "line")
      // The further from the line that is sung, the softer. Sharp again while someone looks through them.
      val soft by animateFloatAsState(if (!l.synced || free || target < 0) 0f else minOf(kotlin.math.abs(i - target), 4) * 0.8f, tween(320), label = "soft")
      val sweep = x.words.isNotEmpty()
      val ink = if (l.synced) c.foreground.copy(alpha = mix(if (i < line) 0.28f else 0.42f, if (sweep) 0.42f else 1f, lit)) else c.foreground.copy(alpha = 0.9f)
      var laid by remember(x) { mutableStateOf<TextLayoutResult?>(null) }
      val shape = Modifier.fillMaxWidth().then(if (onTap != null) Modifier.pointerInput(Unit) { detectTapGestures { onTap() } } else if (x.start != null && !x.pause && p.seekable) Modifier.press(scale = 0.98f) { aim = i; free = false; Playback.seek(x.start) } else Modifier).padding(vertical = if (large) 11.dp else 8.dp)
        .graphicsLayer { val k = if (l.synced) 0.94f + 0.06f * lit else 1f; scaleX = k; scaleY = k; transformOrigin = TransformOrigin(0f, 0.5f); val r = soft.dp.toPx(); renderEffect = if (r > 0.2f) androidx.compose.ui.graphics.BlurEffect(r, r, androidx.compose.ui.graphics.TileMode.Decal) else null }
      // Only the line that is sung needs every frame.
      val clock = if ((sweep || x.pause) && i == line) position(p) else at
      // Dots are there only while the song is in their pause.
      if (x.pause) AnimatedVisibility(i == line, enter = fadeIn(tween(FOLD)) + expandVertically(tween(FOLD), Alignment.Top), exit = fadeOut(tween(FOLD / 2)) + shrinkVertically(tween(FOLD), Alignment.Top)) { Dots(x, large, clock, shape) }
      else Text(
        x.value.ifBlank { "♪" }, shape.then(if (sweep) Modifier.sung(x.words, laid, c.foreground, clock) { lit } else Modifier),
        style = type, color = ink, onTextLayout = { if (sweep) laid = it },
      )
    }
  }
}

/** The queue is a view of its own over the player. [modifier] moves it. */
@Composable
private fun QueueView(p: PlayerState, song: Song, foot: Dp, modifier: Modifier) {
  val wide = isWide()
  val (edgeLeft, edgeRight) = edges()
  val tint = tint(song.coverArt)
  val ground = ground(tint)
  val top = if (wide) 0.dp else WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
  Box(modifier.fillMaxSize().background(ground).padding(start = edgeLeft, end = edgeRight, top = top, bottom = foot + 6.dp), Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
      Box(Modifier.fillMaxWidth().height(32.dp).press(scale = 0.9f, label = "Close the queue") { Ui.queue = false }, Alignment.Center) {
        Box(Modifier.size(36.dp, 4.dp).background(c.foreground.copy(alpha = 0.28f), RoundedCornerShape(2.dp)))
      }
      Box(Modifier.weight(1f).clipToBounds()) { QueueList(p, ground) }
      Row(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 420.dp).fillMaxWidth().padding(horizontal = 14.dp, vertical = if (wide) 2.dp else 10.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) { Buttons(p, readable(tint.fill, ground), wide) }
    }
  }
}

@Composable
private fun QueueList(p: PlayerState, ground: Color) {
  val queue by Connect.shownQueue.collectAsStateWithLifecycle()
  var items by remember { mutableStateOf(queue) }
  var dragging by remember { mutableStateOf(false) }
  LaunchedEffect(queue, dragging) { if (!dragging) items = queue }
  val list = rememberLazyListState(maxOf(0, p.index - 1))
  val haptic = LocalHapticFeedback.current
  val order = rememberReorderableLazyListState(list) { from, to ->
    items = items.toMutableList().apply { val a = indexOfFirst { it.key == from.key }; val b = indexOfFirst { it.key == to.key }; if (a >= 0 && b >= 0) add(b, removeAt(a)) }
    haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
  }
  val left = queue.drop(p.index + 1).sumOf { it.song.duration }
  Column {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 12.dp)) {
      Text("Queue", Modifier.weight(1f).alignByBaseline().semantics { heading() }, style = T.section)
      Text("${p.index + 1} of ${count(p.count, "song")}" + if (left > 0) ", ${length(left)} to come" else "", Modifier.alignByBaseline(), style = T.small, color = c.soft)
    }
    LazyColumn(Modifier.fillMaxSize(), list) {
      itemsIndexed(items, key = { _, q -> q.key }) { i, q ->
        ReorderableItem(order, q.key) { held ->
          val lift by animateFloatAsState(if (held) 1f else 0f, settle(), label = "lift")
          Box(Modifier.graphicsLayer { scaleX = 1 + 0.02f * lift; scaleY = scaleX }.background(androidx.compose.ui.graphics.lerp(ground, c.secondary, lift), RoundedCornerShape(10.dp))) {
            QueueRow(q.song, q.added, q.key == p.key, p.playing, onClick = { Playback.jump(i) }, onMenu = { Ui.menu = Menu(listOf(q.song), if (p.away == null) From.Queue(q.key) else From.Player) }) {
              if (p.away == null) Box(Modifier.size(44.dp).draggableHandle(
                onDragStarted = { dragging = true; haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                onDragStopped = { Playback.move(q.key, items.indexOfFirst { it.key == q.key }); dragging = false },
              ).semantics { contentDescription = "Move ${q.song.title}" }, Alignment.Center) { Ico(I.grip, size = 18.dp, color = c.soft) }
            }
          }
        }
      }
      item("foot") {
        Row(Modifier.padding(start = 12.dp, top = 6.dp, bottom = 12.dp)) {
          Text("Save as a playlist", Modifier.press { Ui.adding = queue.map { it.song }.filter { !it.isRadio } }.padding(12.dp), style = T.small, color = c.soft)
          if (p.away == null) Text("Clear", Modifier.press { Playback.clear() }.padding(12.dp), style = T.small, color = c.soft)
        }
      }
    }
  }
}

@Composable
private fun QueueRow(s: Song, added: Boolean, here: Boolean, playing: Boolean, onClick: () -> Unit, onMenu: () -> Unit, handle: @Composable () -> Unit) =
  Row(Modifier.fillMaxWidth().dimmed(blocked().song(s)).press(scale = 0.985f, onLong = onMenu, onClick = onClick).height(58.dp).padding(start = 24.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Cover(s.coverArt, Modifier.size(42.dp))
    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
      Text(s.title, style = T.body.copy(fontWeight = if (here) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (added) Ico(I.mix, Modifier.padding(end = 5.dp).semantics { contentDescription = "Added by smart shuffle" }, 12.dp, c.soft)
        Text(s.artist.orEmpty(), style = T.small, color = c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
    if (here) Bars(playing) else if (s.duration > 0) Text(time(s.duration), style = T.figures, color = c.soft)
    handle()
  }
