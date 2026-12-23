package org.foxgirls.tenko.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.foxgirls.tenko.data.Effects
import org.foxgirls.tenko.data.Eq
import org.foxgirls.tenko.data.EqBand
import org.foxgirls.tenko.data.EqProfile
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Settings
import org.foxgirls.tenko.engine.Playback
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val LOW = 20.0
private const val HIGH = 20000.0
private const val POINTS = 120
private val FREQS = Eq.logFreqs(POINTS)
private fun place(f: Double) = (ln(f / LOW) / ln(HIGH / LOW)).toFloat()
private fun freqAt(x: Float) = LOW * (HIGH / LOW).pow(x.toDouble().coerceIn(0.0, 1.0))

fun outputName(o: String) = when (o.substringBefore(':')) {
  "bluetooth" -> o.substringAfter(':').ifEmpty { "Bluetooth" }
  "usb" -> o.substringAfter(':').ifEmpty { "USB audio" }
  "wired" -> "Wired headphones"
  else -> "Phone speaker"
}

@Composable
fun EqScreen() {
  val s by settings()
  val output = player().value.output
  val profile = s.profile(output)
  var selected by remember { mutableIntStateOf(0) }
  var picking by remember { mutableStateOf(false) }
  var searching by remember { mutableStateOf(false) }
  var naming by remember { mutableStateOf(false) }
  var typing by remember { mutableStateOf(false) }
  var more by remember { mutableStateOf(false) }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  /** A preset stays as it is: the first change to one makes a copy that belongs to the user. */
  fun edit(to: EqProfile) = change { st ->
    val now = st.profile(output)
    val preset = Eq.PRESETS.any { it.id == now.id }
    val id = if (preset) "own-${now.id}" else now.id
    val next = to.copy(id = id, name = if (preset) (if (now.id == "flat") "My sound" else "${now.name}, changed") else to.name)
    st.copy(eqOn = true, eqProfiles = st.eqProfiles.filter { it.id != id } + next).choose(output, id)
  }
  fun bands(list: List<EqBand>, safe: Boolean = true) = edit(profile.copy(bands = list, preamp = if (safe) Eq.safePreamp(list) else profile.preamp))
  fun take(name: String, text: String) {
    val (preamp, list) = Eq.parse(text) ?: return Repo.say("This file has no filters in it.")
    val p = EqProfile(UUID.randomUUID().toString().take(8), name, false, preamp, list)
    change { it.copy(eqOn = true, eqProfiles = it.eqProfiles + p).choose(output, p.id) }
    Repo.say("$name is on")
  }
  val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) scope.launch {
      val text = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)!!.bufferedReader().use { r -> CharArray(200_000).let { b -> String(b, 0, maxOf(0, r.read(b))) } } }.getOrNull() }
      if (text == null) Repo.say("This file cannot be read.") else take(uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Imported", text)
    }
  }
  val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
    if (uri != null) scope.launch { withContext(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(Eq.write(profile).toByteArray()) } } }.onSuccess { Repo.say("Saved") }.onFailure { Repo.say(it) } }
  }

  Column(Modifier.fillMaxSize()) {
    Title("Equalizer", back = true) {
      Box(Modifier.press(label = "Equalizer ${if (s.eqOn) "on" else "off"}") { change { it.copy(eqOn = !it.eqOn) } }.padding(10.dp)) { Switch(s.eqOn) }
      IconButton(I.more, "More") { more = true }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = LocalChrome.current + 20.dp)) {
      Row(Modifier.padding(horizontal = 12.dp).press(scale = 0.985f) { picking = true }.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(profile.name, style = T.section, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text("${outputName(output)}${if (output in s.eqOutputs) ", with its own sound" else ""}", style = T.small, color = c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Ico(I.down, size = 20.dp, color = c.soft)
      }
      Curve(profile, s.eqOn, selected, { selected = it }) { i, b -> bands(profile.bands.toMutableList().also { it[i] = b }) }

      androidx.compose.animation.AnimatedContent(profile.graphic, label = "bands") { graphic ->
        if (graphic) Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp), Arrangement.SpaceBetween) {
          profile.bands.forEachIndexed { i, b ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
              Text(String.format(java.util.Locale.US, "%+.0f", b.gain).replace("+0", "0").replace("-0", "0").replace("-", "−"), style = T.figures.copy(fontSize = T.tiny.fontSize), color = c.soft)
              Slider(b.gain.toFloat(), -12f..12f, 0.5f, Eq.hz(b.freq), Modifier.height(170.dp), 0f, true, { Eq.db(it.toDouble()) }) { v -> selected = i; bands(profile.bands.toMutableList().also { it[i] = b.copy(gain = v.toDouble()) }) }
              Text(if (b.freq >= 1000) "${(b.freq / 1000).roundToInt()}k" else "${b.freq.roundToInt()}", style = T.tiny, color = c.soft)
            }
          }
        } else Parametric(profile, selected.coerceIn(0, maxOf(0, profile.bands.size - 1)), { selected = it }) { bands(it) }
      }
      Value("Preamp", profile.preamp.toFloat(), -20f..6f, 0.1f, { Eq.db(it.toDouble()) }, 0f, hint = if (profile.preamp > Eq.safePreamp(profile.bands) + 0.05) "Loud passages may be limited" else null) { v -> edit(profile.copy(preamp = v.toDouble())) }
      if (!profile.graphic) {} else Text("Change to free bands", Modifier.padding(horizontal = 12.dp).press { edit(profile.copy(graphic = false)) }.padding(8.dp), style = T.small, color = c.soft)

      Heading("Headphones")
      Line("Find your headphones", hint = "Measured corrections for thousands of models, from AutoEq", icon = I.headphones) { searching = true }

      Heading("Effects", action = if (s.fx != Effects()) "Reset" else null) { change { it.copy(fx = Effects()) } }
      fun fx(e: (Effects) -> Effects) = change { it.copy(fx = e(it.fx)) }
      val f = s.fx
      Value("Crossfeed", f.crossfeed, 0f..1f, 0.05f, { if (it == 0f) "Off" else "${(it * 100).roundToInt()} %" }, hint = "Lets each ear hear a little of the other side, as from speakers") { v -> fx { it.copy(crossfeed = v) } }
      Value("Stereo width", f.width, 0f..2f, 0.05f, { "${(it * 100).roundToInt()} %" }, 1f) { v -> fx { it.copy(width = v) } }
      Value("Balance", f.balance, -1f..1f, 0.05f, { if (abs(it) < 0.01f) "Centre" else "${(abs(it) * 100).roundToInt()} % ${if (it < 0) "left" else "right"}" }, 0f) { v -> fx { it.copy(balance = v) } }
      Value("Louder", f.boost, 0f..15f, 0.5f, { Eq.db(it.toDouble()) }) { v -> fx { it.copy(boost = v) } }
      Toggle("Mono", f.mono, "Both sides the same, for one earphone") { v -> fx { it.copy(mono = v) } }
      Toggle("Limiter", f.limiter, "Turns peaks down before they distort") { v -> fx { it.copy(limiter = v) } }
    }
  }

  if (picking) Sheet({ picking = false }, "Sound for ${outputName(output).let { if (it == "Phone speaker" || it == "Wired headphones") "the " + it.lowercase() else it }}") { close ->
    Toggle("Only for this output", output in s.eqOutputs, "Otherwise the same sound everywhere") { on -> change { if (on) it.copy(eqOutputs = it.eqOutputs + (output to it.profile(output).id)) else it.copy(eqActive = it.profile(output).id, eqOutputs = it.eqOutputs - output) } }
    s.eqProfiles.forEach { p ->
      Line(p.name, hint = if (p.graphic) null else count(p.bands.size), chosen = p.id == profile.id, right = { Spark(p) }) { close { change { it.copy(eqOn = true).choose(output, p.id) } } }
    }
  }
  if (more) Sheet({ more = false }) { close ->
    val own = Eq.PRESETS.none { it.id == profile.id }
    Line("New sound with free bands", icon = I.add) { close { val p = EqProfile(UUID.randomUUID().toString().take(8), "New sound", false, 0.0, listOf(EqBand())); change { it.copy(eqOn = true, eqProfiles = it.eqProfiles + p).choose(output, p.id) } } }
    if (own) Line("Rename", icon = I.edit) { close { naming = true } }
    Line("Import a file", hint = "ParametricEQ.txt from AutoEq or Equalizer APO", icon = I.file) { close { open.launch(arrayOf("text/*", "application/octet-stream")) } }
    Line("Paste as text", icon = I.list) { close { typing = true } }
    Line("Export as a file", icon = I.share) { close { save.launch("${profile.name} ParametricEQ.txt") } }
    if (own) Line("Delete ${profile.name}", icon = I.delete, danger = true) { close { change { st -> st.copy(eqProfiles = st.eqProfiles.filter { it.id != profile.id }, eqOutputs = st.eqOutputs.filterValues { it != profile.id }, eqActive = if (st.eqActive == profile.id) "flat" else st.eqActive) } } }
  }
  if (naming) Sheet({ naming = false }, "Rename") { close ->
    var name by remember { mutableStateOf(profile.name) }
    val done = { if (name.isNotBlank()) close { edit(profile.copy(name = name.trim())) } }
    Field(name, { name = it }, "Name", Modifier.padding(horizontal = 20.dp), showLabel = false, action = ImeAction.Done, onAction = done)
    Button("Save", Modifier.padding(20.dp, 14.dp).fillMaxWidth(), enabled = name.isNotBlank(), onClick = done)
  }
  if (typing) Sheet({ typing = false }, "Paste the filters") { close ->
    var text by remember { mutableStateOf("") }
    Field(text, { text = it }, "Filters", Modifier.padding(horizontal = 20.dp), "Filter 1: ON PK Fc 1000 Hz Gain 3 dB Q 1", showLabel = false, single = false, action = ImeAction.Default)
    Button("Use", Modifier.padding(20.dp, 14.dp).fillMaxWidth(), enabled = text.isNotBlank()) { close { take("Pasted", text) } }
  }
  if (searching) AutoEq({ searching = false }, ::take)
}

private fun count(n: Int) = org.foxgirls.tenko.data.count(n, "band")
private fun Settings.choose(output: String, id: String) = if (output in eqOutputs) copy(eqOutputs = eqOutputs + (output to id)) else copy(eqActive = id)

@Composable
private fun Value(label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, format: (Float) -> String, origin: Float = range.start, hint: String? = null, onChange: (Float) -> Unit) = Column(Modifier.padding(top = 8.dp)) {
  Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.SpaceBetween) { Text(label); Text(format(value), Modifier.press { onChange(origin) }, style = T.figures, color = c.soft) }
  if (hint != null) Text(hint, Modifier.padding(horizontal = 20.dp), style = T.small, color = c.soft)
  Slider(value, range, step, label, Modifier.padding(horizontal = 12.dp), origin, format = format, onChange = onChange)
}

/** The sum of all bands as a line, over what is sounding right now. A handle moves its band, pinching is left out for the width slider. */
@Composable
private fun Curve(p: EqProfile, on: Boolean, selected: Int, onSelect: (Int) -> Unit, onChange: (Int, EqBand) -> Unit) {
  val scale = 15f
  val target = remember(p, on) { if (on) Eq.response(p.bands, FREQS).let { r -> FloatArray(POINTS) { r[it].toFloat() } } else FloatArray(POINTS) }
  // From one sound to the next the line bends over instead of jumping. Under the finger it follows at once.
  val from = remember { mutableStateOf(target) }
  val t = remember { Animatable(1f) }
  var held by remember { mutableStateOf(false) }
  LaunchedEffect(p.id, on) { from.value = from.value.copyOf(); t.snapTo(0f); t.animateTo(1f, tween(320)); from.value = target }
  LaunchedEffect(target) { if (t.value == 1f) from.value = target }
  val bars = remember { mutableStateOf(FloatArray(48) { -90f }) }
  LaunchedEffect(Unit) {
    while (true) {
      val now = Playback.spectrum(48)
      val old = bars.value
      // Rises at once and falls slowly
      if (now != null || old.any { it > -89f }) bars.value = FloatArray(48) { maxOf(now?.get(it) ?: -90f, old[it] - 2.6f, -90f) }
      delay(if (now == null) 60 else 33)
    }
  }
  val lamp = c.lamp
  val soft = c.soft
  val rail = c.border
  val bar = c.secondary
  val ink = c.foreground
  val ground = c.card
  val live by rememberUpdatedState(p)
  val pick by rememberUpdatedState(onSelect)
  val put by rememberUpdatedState(onChange)
  Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).clip(RoundedCornerShape(20.dp)).background(ground).clearAndSetSemantics { contentDescription = "Curve of ${p.name}. Use the sliders below to change it." }) {
    Canvas(Modifier.fillMaxWidth().height(210.dp).pointerInput(Unit) {
      awaitEachGesture {
        val down = awaitFirstDown()
        val h = size.height - 26.dp.toPx()
        fun at(b: EqBand) = Offset(place(b.freq) * size.width, h * (0.5f - (if (Eq.hasGain(b.type)) b.gain.toFloat() else 0f) / (2 * scale)))
        val i = live.bands.indices.minByOrNull { (at(live.bands[it]) - down.position).getDistance() } ?: return@awaitEachGesture
        if ((at(live.bands[i]) - down.position).getDistance() > 44.dp.toPx()) return@awaitEachGesture
        down.consume()
        pick(i)
        held = true
        val start = live.bands[i]
        val origin = down.position
        drag(down.id) { e ->
          e.consume()
          val d = e.position - origin
          val f = if (live.graphic) start.freq else freqAt(place(start.freq) + d.x / size.width).let { if (it < 100) it.roundToInt().toDouble() else (it / 10).roundToInt() * 10.0 }
          val g = if (!Eq.hasGain(start.type)) start.gain else (((start.gain - d.y / h * 2 * scale) * 2).roundToInt() / 2.0).coerceIn(-12.0, 12.0)
          if (f != live.bands[i].freq || g != live.bands[i].gain) put(i, live.bands[i].copy(freq = f, gain = g))
        }
        held = false
      }
    }) {
      val h = size.height - 26.dp.toPx()
      fun y(db: Float) = h * (0.5f - db.coerceIn(-scale, scale) / (2 * scale))
      val n = bars.value.size
      val w = size.width / n
      bars.value.forEachIndexed { i, v -> val top = h * ((v + 84f) / 84f).coerceIn(0f, 1f); if (top > 1) drawRect(bar, Offset(i * w + 1.dp.toPx(), h - top), androidx.compose.ui.geometry.Size(w - 2.dp.toPx(), top)) }
      for (g in listOf(-10f, 0f, 10f)) drawLine(rail, Offset(0f, y(g)), Offset(size.width, y(g)), 1.dp.toPx())
      val line = Path()
      for (i in 0 until POINTS) {
        val v = from.value[i] + (target[i] - from.value[i]) * t.value
        val x = size.width * i / (POINTS - 1)
        if (i == 0) line.moveTo(x, y(v)) else line.lineTo(x, y(v))
      }
      val fill = Path().apply { addPath(line); lineTo(size.width, y(0f)); lineTo(0f, y(0f)); close() }
      drawPath(fill, lamp.copy(alpha = if (on) 0.14f else 0f))
      drawPath(line, if (on) lamp else soft, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
      if (on) p.bands.forEachIndexed { i, b ->
        val o = Offset(place(b.freq) * size.width, y(if (Eq.hasGain(b.type)) b.gain.toFloat() else 0f))
        val r = (if (i == selected) if (held) 11f else 8f else 5.5f).dp.toPx()
        drawCircle(ground, r + 2.dp.toPx(), o)
        drawCircle(if (!b.on) soft else if (i == selected) ink else lamp, r, o)
      }
    }
    BoxWithConstraints(Modifier.matchParentSize()) {
      for ((f, label) in listOf(50.0 to "50", 200.0 to "200", 1000.0 to "1k", 5000.0 to "5k", 15000.0 to "15k"))
        Box(Modifier.align(Alignment.BottomStart).offset(x = maxWidth * place(f) - 20.dp, y = (-5).dp).width(40.dp), Alignment.Center) { Text(label, style = T.tiny, color = c.soft) }
      for (g in listOf(10, -10)) Text(if (g > 0) "+$g" else "−${-g}", Modifier.padding(start = 8.dp).offset(y = (210.dp - 26.dp) * (0.5f - g / 30f) - 17.dp), style = T.tiny, color = c.soft)
    }
  }
}

@Composable
private fun Spark(p: EqProfile) {
  val r = remember(p) { Eq.response(p.bands, Eq.logFreqs(28)) }
  val ink = c.soft
  Canvas(Modifier.size(58.dp, 24.dp)) {
    val line = Path()
    r.forEachIndexed { i, v -> val x = size.width * i / (r.size - 1); val y = size.height * (0.5f - (v / 20).toFloat()).coerceIn(0f, 1f); if (i == 0) line.moveTo(x, y) else line.lineTo(x, y) }
    drawPath(line, ink, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
  }
}

@Composable
private fun Parametric(p: EqProfile, selected: Int, onSelect: (Int) -> Unit, onChange: (List<EqBand>) -> Unit) = Column {
  var picking by remember { mutableStateOf(false) }
  Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
    p.bands.forEachIndexed { i, b -> Chip(Eq.hz(b.freq), i == selected, detail = if (!b.on) "off" else if (Eq.hasGain(b.type)) Eq.db(b.gain).removeSuffix(" dB") else null) { onSelect(i) } }
    if (p.bands.size < Eq.MAX_BANDS) Chip("Add", false, icon = I.add) { onChange(p.bands + EqBand()); onSelect(p.bands.size) }
  }
  val b = p.bands.getOrNull(selected) ?: return@Column
  fun put(x: EqBand) = onChange(p.bands.toMutableList().also { it[selected] = x })
  Column(Modifier.background(Color.Transparent)) {
    Line("Shape", hint = Eq.TYPES.first { it.first == b.type }.second, right = {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (b.on) "On" else "Off", Modifier.press { put(b.copy(on = !b.on)) }.padding(8.dp), style = T.small)
        if (p.bands.size > 1) IconButton(I.delete, "Remove this band", size = 18.dp, color = c.soft) { onSelect(maxOf(0, selected - 1)); onChange(p.bands.filterIndexed { i, _ -> i != selected }) }
      }
    }) { picking = true }
    Value("Frequency", place(b.freq), 0f..1f, 0.002f, { Eq.hz(freqAt(it)) }, onChange = { v -> put(b.copy(freq = freqAt(v).let { if (it < 200) it.roundToInt().toDouble() else (it / 10).roundToInt() * 10.0 })) })
    if (Eq.hasGain(b.type)) Value("Gain", b.gain.toFloat(), -15f..15f, 0.1f, { Eq.db(it.toDouble()) }, 0f) { put(b.copy(gain = it.toDouble())) }
    val lo = ln(0.1f)
    val hi = ln(10f)
    Value("Q", ((ln(b.q.toFloat()) - lo) / (hi - lo)).coerceIn(0f, 1f), 0f..1f, 0.005f, { String.format(java.util.Locale.US, "%.2f", kotlin.math.exp(lo + it * (hi - lo))) }, hint = "Higher is narrower") { v -> put(b.copy(q = ((kotlin.math.exp(lo + v * (hi - lo)) * 100).roundToInt() / 100.0))) }
  }
  if (picking) Choice("Shape", Eq.TYPES.map { Triple(it.first, it.second, null) }, b.type, { picking = false }) { put(b.copy(type = it)) }
}

private fun fetch(url: String): String {
  val x = URL(url).openConnection() as HttpURLConnection
  x.connectTimeout = 10000
  x.readTimeout = 20000
  try { if (x.responseCode != 200) throw java.io.IOException("HTTP ${x.responseCode}"); return x.inputStream.bufferedReader().use { it.readText() } } finally { x.disconnect() }
}

/** The index of AutoEq is fetched once a month and searched on the phone. */
@Composable
private fun AutoEq(onClose: () -> Unit, onTake: (String, String) -> Unit) {
  var text by remember { mutableStateOf("") }
  var all by remember { mutableStateOf<List<Eq.Headphone>?>(null) }
  var failed by remember { mutableStateOf(false) }
  var attempt by remember { mutableIntStateOf(0) }
  var loading by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  LaunchedEffect(attempt) {
    failed = false
    all = withContext(Dispatchers.IO) {
      runCatching {
        val f = File(Repo.context.filesDir, "autoeq.md")
        if (System.currentTimeMillis() - f.lastModified() > 30L * 86_400_000 || f.length() < 1000) runCatching { fetch(Eq.INDEX) }.onSuccess { f.writeText(it) }.onFailure { if (f.length() < 1000) throw it }
        Eq.parseIndex(f.readText())
      }.getOrNull()
    }
    failed = all == null
  }
  val words = text.trim().lowercase().split(' ').filter { it.isNotEmpty() }
  val found = remember(all, text) { if (words.isEmpty()) emptyList() else all.orEmpty().filter { h -> words.all { h.name.lowercase().contains(it) } }.sortedBy { it.name.length }.take(60) }
  Sheet(onClose, "Find your headphones", scroll = false) { close ->
    Field(text, { text = it }, "Model", Modifier.padding(horizontal = 20.dp), "HD 600, WH-1000XM5", showLabel = false, action = ImeAction.Search, leading = { Ico(I.search, size = 18.dp, color = c.soft) })
    Box(Modifier.fillMaxWidth().height(380.dp).imePadding()) {
      when {
        failed -> Empty("The list cannot be loaded", "It comes from GitHub and needs a connection the first time.", action = "Try again") { attempt++ }
        all == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner() }
        words.isEmpty() -> Empty("${org.foxgirls.tenko.data.count(all!!.size, "measurement")}", "Type the maker or the model.")
        found.isEmpty() -> Empty("Not measured yet", "Try a shorter name.")
        else -> LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
          items(found, key = { it.path }) { h ->
            Line(h.name, hint = "Measured by ${h.source}", enabled = loading == null, right = { if (loading == h.path) Spinner(size = 18.dp) }) {
              loading = h.path
              scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { fetch(h.file) } }
                loading = null
                r.onSuccess { close { onTake(h.name, it) } }.onFailure { Repo.say("This correction cannot be loaded.") }
              }
            }
          }
        }
      }
    }
  }
}
