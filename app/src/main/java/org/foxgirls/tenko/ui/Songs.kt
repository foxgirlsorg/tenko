package org.foxgirls.tenko.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.Swipe
import org.foxgirls.tenko.data.count
import org.foxgirls.tenko.engine.Actions
import org.foxgirls.tenko.engine.Playback
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The rows that are marked in a list, by position. */
class Selection {
  var rows by mutableStateOf(emptySet<Int>())
  val on get() = rows.isNotEmpty()
  fun flip(i: Int) { rows = if (i in rows) rows - i else rows + i }
  fun clear() { rows = emptySet() }
}
@Composable fun rememberSelection(of: Any?) = remember(of) { Selection() }

/** [number] replaces the cover with the place on the album. */
@Composable
fun SongRow(song: Song, modifier: Modifier = Modifier, number: Int? = null, marked: Boolean? = null, detail: String? = null, from: From? = null, handle: @Composable (() -> Unit)? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
  val now = LocalCurrent.current
  val here = now.id == song.id
  val back by animateColorAsState(if (marked == true) c.secondary else c.background.copy(alpha = 0f), label = "mark")
  SwipeAction(song, marked == null) {
    Row(modifier.fillMaxWidth().background(back).dimmed(blocked().song(song)).press(scale = 0.985f, onLong = onLong, onClick = onClick).semantics(mergeDescendants = true) {
      if (marked != null) selected = marked
      customActions = listOf(CustomAccessibilityAction("More") { Ui.menu = Menu(listOf(song), from); true })
    }.heightIn(min = 62.dp).padding(start = 20.dp, end = if (handle == null) 6.dp else 0.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
      if (number != null) Box(Modifier.width(26.dp), Alignment.CenterStart) { if (here) Bars(now.playing) else Text(if (number > 0) "$number" else "·", style = T.figures, color = c.soft) }
      else Box(Modifier.size(46.dp)) {
        Cover(song.coverArt, Modifier.fillMaxSize())
        if (here) Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.62f), RoundedCornerShape(4.dp)), Alignment.Center) { Bars(now.playing, androidx.compose.ui.graphics.Color(0xFFF0B14A)) }
      }
      Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
        Text(song.title, style = T.body.copy(fontWeight = if (here) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
          DownloadMark(song)
          if (song.isStarred) androidx.compose.material3.Icon(Solid.heart, "Favourite", Modifier.padding(end = 5.dp).size(11.dp), c.soft)
          Text(detail ?: song.artist.orEmpty(), style = T.small, color = c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
      if (song.duration > 0) Text(time(song.duration), style = T.figures, color = c.soft)
      if (handle != null && marked == null) handle()
      else if (marked != null) Box(Modifier.size(44.dp), Alignment.Center) {
        Box(Modifier.size(22.dp).background(if (marked) c.primary else c.secondary, CircleShape), Alignment.Center) { if (marked) Ico(I.check, size = 14.dp, color = c.onPrimary) }
      } else IconButton(I.more, "More about ${song.title}", Modifier.clearAndSetSemantics {}, 18.dp, 44.dp, c.soft) { Ui.menu = Menu(listOf(song), from) }
    }
  }
}

@Composable
private fun DownloadMark(s: Song) = when (s.state) {
  "done" -> Ico(I.downloaded, Modifier.padding(end = 5.dp), 12.dp, c.soft)
  "failed" -> Ico(I.failed, Modifier.padding(end = 5.dp), 12.dp, c.destructive)
  null -> {}
  else -> Box(Modifier.padding(end = 5.dp)) { Spinner(c.soft, 10.dp) }
}

/** Pulling a row to the right does what the settings say. */
@Composable
private fun SwipeAction(song: Song, enabled: Boolean, content: @Composable () -> Unit) {
  val what = settings().value.swipe
  if (!enabled || what == Swipe.NONE || song.isRadio) return content()
  val x = remember { Animatable(0f) }
  val scope = rememberCoroutineScope()
  val haptic = LocalHapticFeedback.current
  val far = with(LocalDensity.current) { 84.dp.toPx() }
  val now by rememberUpdatedState(song)
  Box(Modifier.clipToBounds().pointerInput(what) {
    var armed = false
    var sum = 0f
    detectHorizontalDragGestures(
      onDragStart = { armed = false; sum = 0f },
      onDragCancel = { scope.launch { x.animateTo(0f, settle()) } },
      onDragEnd = {
        if (armed) when (what) {
          Swipe.NEXT -> Actions.queueNext(listOf(now))
          Swipe.LAST -> Actions.queueLast(listOf(now))
          Swipe.STAR -> Actions.star("song", now.id, !now.isStarred)
          Swipe.NONE -> {}
        }
        scope.launch { x.animateTo(0f, settle()) }
      },
    ) { e, d ->
      sum = maxOf(0f, sum + d)
      if (sum > 0) e.consume()
      // Past the point where it counts it gets heavier.
      val at = if (sum < far) sum else far + (sum - far) * 0.25f
      if ((sum >= far) != armed) { armed = !armed; haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
      scope.launch { x.snapTo(at) }
    }
  }) {
    Box(Modifier.matchParentSize().padding(start = 24.dp).graphicsLayer { val p = (x.value / far).coerceIn(0f, 1f); alpha = p; scaleX = 0.7f + 0.3f * p; scaleY = scaleX }, Alignment.CenterStart) {
      Ico(when (what) { Swipe.NEXT -> I.queueNext; Swipe.LAST -> I.queueLast; else -> I.heart }, size = 22.dp)
    }
    Box(Modifier.graphicsLayer { translationX = x.value }) { content() }
  }
}

/** Rows of songs for any list. A tap plays from there, holding starts marking. */
fun LazyListScope.songRows(songs: List<Song>, selection: Selection, numbered: Boolean = false, from: (Int) -> From? = { null }, detail: (Song) -> String? = { null }) =
  itemsIndexed(songs, key = { i, s -> "${s.id}#$i" }, contentType = { _, _ -> "song" }) { i, s ->
    SongRow(s, number = if (numbered) s.track else null, marked = if (selection.on) i in selection.rows else null, detail = detail(s), from = from(i), onLong = { selection.flip(i) }) {
      if (selection.on) selection.flip(i) else Playback.play(songs, i, tapped = true)
    }
  }

/** Takes the place of the title bar while rows are marked. */
@Composable
fun SelectionBar(selection: Selection, songs: List<Song>, inset: Boolean = true, onRemove: ((Set<Int>) -> Unit)? = null) {
  BackHandler(selection.on) { selection.clear() }
  var kept by remember { mutableStateOf(emptySet<Int>()) }
  if (selection.on) kept = selection.rows
  fun chosen() = selection.rows.sorted().mapNotNull(songs::getOrNull)
  AnimatedVisibility(selection.on, enter = slideInVertically(settle()) { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
    Row(Modifier.fillMaxWidth().background(c.popover).then(if (inset) Modifier.statusBarsPadding() else Modifier).height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(I.close, "Stop marking") { selection.clear() }
      Text("${kept.size}", Modifier.weight(1f).padding(start = 6.dp), style = T.section)
      IconButton(I.check, "Mark all") { selection.rows = songs.indices.toSet() }
      IconButton(I.queueNext, "Play next") { Actions.queueNext(chosen()); selection.clear() }
      IconButton(I.add, "Add to a playlist") { Ui.adding = chosen(); selection.clear() }
      IconButton(I.download, "Download") { Actions.download(chosen()); selection.clear() }
      if (onRemove != null) IconButton(I.delete, "Remove") { onRemove(selection.rows); selection.clear() }
      IconButton(I.more, "More") { Ui.menu = Menu(chosen()); selection.clear() }
    }
  }
}

/** The bar over a screen. Its title appears once the large one has scrolled away. */
@Composable
fun TopBar(title: String, shown: Boolean, back: Boolean = true, actions: @Composable RowScope.() -> Unit = {}) {
  val nav = LocalNav.current
  val back1 by animateColorAsState(if (shown) c.background else c.background.copy(alpha = 0f), label = "bar")
  Row(Modifier.fillMaxWidth().background(back1).statusBarsPadding().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    if (back) IconButton(I.back, "Back") { nav.popBackStack() }
    Fade(shown, Modifier.weight(1f)) { Text(title, Modifier.fillMaxWidth().padding(horizontal = 8.dp), style = T.section, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    if (!shown) Spacer(Modifier.weight(0.001f))
    actions()
  }
}
/** For screens without a large picture: the title stands still. */
@Composable
fun Title(title: String, back: Boolean = false, actions: @Composable RowScope.() -> Unit = {}) {
  val nav = LocalNav.current
  Row(Modifier.fillMaxWidth().background(c.background).statusBarsPadding().height(60.dp).padding(start = if (back) 8.dp else 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    if (back) IconButton(I.back, "Back") { nav.popBackStack() }
    Text(title, Modifier.weight(1f).padding(start = if (back) 6.dp else 0.dp).semantics { heading() }, style = T.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
    actions()
  }
}

val LazyListState.pastHead: Boolean @Composable get() = remember(this) { derivedStateOf { firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 700 } }.value

/** Letters along the edge of a long list. Sliding over them runs through it. */
@Composable
fun BoxScope.Letters(names: List<String>, top: Dp, onJump: suspend (Int) -> Unit) {
  if (names.size < 40) return
  val places = remember(names) {
    val m = LinkedHashMap<Char, Int>()
    names.forEachIndexed { i, n -> val ch = java.text.Normalizer.normalize(n.take(1), java.text.Normalizer.Form.NFD).firstOrNull()?.uppercaseChar()?.let { if (it in 'A'..'Z') it else if (it.isLetter()) it else '#' } ?: '#'; m.putIfAbsent(ch, i) }
    m.toList()
  }
  if (places.size < 4) return
  val scope = rememberCoroutineScope()
  val haptic = LocalHapticFeedback.current
  var at by remember { mutableStateOf<Int?>(null) }
  fun go(y: Float, h: Int) {
    val i = (y / h * places.size).toInt().coerceIn(0, places.size - 1)
    if (i != at) { at = i; haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick); scope.launch { onJump(places[i].second) } }
  }
  BoxWithConstraints(Modifier.align(Alignment.CenterEnd).padding(top = top, bottom = LocalChrome.current).fillMaxHeight().width(24.dp).clearAndSetSemantics {}.pointerInput(places) {
    detectVerticalDragGestures({ go(it.y, size.height) }, { at = null }, { at = null }) { e, _ -> e.consume(); go(e.position.y, size.height) }
  }) {
    val every = maxOf(1, (places.size * 15 / maxHeight.value).toInt() + if (places.size * 15 > maxHeight.value) 1 else 0)
    Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly, Alignment.CenterHorizontally) {
      places.forEachIndexed { i, (ch, _) -> if (i % every == 0) Text("$ch", style = T.tiny.copy(fontSize = androidx.compose.ui.unit.TextUnit(10f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(12f, androidx.compose.ui.unit.TextUnitType.Sp)), color = if (at == i) c.foreground else c.soft) }
    }
    at?.let { i ->
      val y = maxHeight * ((i + 0.5f) / places.size) - 28.dp
      Box(Modifier.requiredSize(56.dp).offset(x = (-56).dp, y = y - maxHeight / 2 + 28.dp).background(c.primary, CircleShape), Alignment.Center) { Text("${places[i].first}", style = T.title, color = c.onPrimary) }
    }
  }
}

@Composable
fun SongList(songs: List<Song>, selection: Selection, state: LazyListState = rememberLazyListState(), numbered: Boolean = false, from: (Int) -> From? = { null }, detail: (Song) -> String? = { null }, edge: Dp = 0.dp, foot: LazyListScope.() -> Unit = {}, head: LazyListScope.() -> Unit = {}) =
  LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(end = edge, bottom = LocalChrome.current + 12.dp)) {
    head()
    songRows(songs, selection, numbered, from, detail)
    foot()
  }
