package org.foxgirls.tenko.data

import kotlinx.serialization.Serializable

/** What is sung from [start] to [end], in ms: the letters of the line from [from] up to, not including, [to]. */
data class Word(val start: Long, val end: Long, val from: Int, val to: Int) {
  /** How much of it has been sung at [ms], from 0 to 1. */
  fun part(ms: Long): Float = if (ms >= end) 1f else if (ms <= start) 0f else (ms - start).toFloat() / (end - start)
}

/**
 * [words] is empty when only the line as a whole has a time. A [pause] is where nobody sings but the music goes on,
 * up to [end], which is null when it is not known.
 */
data class LyricLine(val start: Long? = null, val value: String = "", val words: List<Word> = emptyList(), val pause: Boolean = false, val end: Long? = null)
data class Lyrics(val synced: Boolean, val lines: List<LyricLine>) {
  /** The line that is being sung at [ms], or -1 before the first. */
  fun lineAt(ms: Long): Int = lines.indexOfLast { (it.start ?: 0) <= ms }
}

/** Lyrics as OpenSubsonic sends them: version 2 of its extension songLyrics, where version 1 leaves out the cues. */
@Serializable
data class SentLyrics(val kind: String? = null, val synced: Boolean = false, val offset: Long = 0, val line: List<SentLine> = emptyList(), val cueLine: List<CueLine> = emptyList())
@Serializable data class SentLine(val start: Long? = null, val end: Long? = null, val value: String = "")
/** The times in the line at [index]. A line that several voices share has one for each of them. */
@Serializable data class CueLine(val index: Int = 0, val end: Long? = null, val value: String = "", val cue: List<Cue> = emptyList())
/** The bytes are counted in the UTF-8 of [CueLine.value], both ends included. */
@Serializable data class Cue(val start: Long = 0, val end: Long? = null, val byteStart: Int = 0, val byteEnd: Int = 0, val value: String = "")

/** A word whose end is not known fills no longer than this, so that it does not creep through a pause. */
private const val LONGEST = 1500L
/** Shorter than this, silence between two lines is a breath and not a pause. */
private const val PAUSE = 5000L

/** The best of what the server has: timed by word, then by line, then plain. Translations are not the lyrics. */
fun lyricsOf(sent: List<SentLyrics>): Lyrics? {
  val all = sent.filter { it.line.isNotEmpty() && (it.kind == null || it.kind == "main") }
  val best = all.find { s -> s.synced && s.cueLine.any { it.cue.isNotEmpty() } } ?: all.find { it.synced } ?: all.firstOrNull() ?: return null
  val cues = if (best.synced) best.cueLine.groupBy { it.index } else emptyMap()
  val lines = best.line.mapIndexed { i, l ->
    val voices = cues[i].orEmpty()
    val text = voices.singleOrNull()?.value?.ifBlank { null } ?: l.value
    LyricLine(l.start?.minus(best.offset), text, words(text, voices, l.end ?: best.line.getOrNull(i + 1)?.start, best.offset), end = l.end?.minus(best.offset))
  }
  return Lyrics(best.synced, if (best.synced) pauses(lines) else lines)
}

/** Puts a pause wherever nobody sings for long. Lines without words only say where the singing stops. */
private fun pauses(lines: List<LyricLine>): List<LyricLine> = buildList {
  var quiet = 0L
  var still = false
  lines.forEachIndexed { i, l ->
    val start = l.start
    if (start == null) { add(l); return@forEachIndexed }
    if (l.value.all { it.isWhitespace() || it in "♩♪♫♬" }) {
      if (!still) quiet = start
      still = true
      if (i == lines.lastIndex) add(LyricLine(quiet, pause = true))
      return@forEachIndexed
    }
    if (start - quiet >= PAUSE) add(LyricLine(quiet, pause = true, end = start))
    add(l)
    still = false
    quiet = maxOf(quiet, l.sungUntil(lines.getOrNull(i + 1)?.start))
  }
}

/** An end that only repeats where the [next] line starts says nothing, and then the length of the text has to do. */
private fun LyricLine.sungUntil(next: Long?): Long {
  val known = words.maxOfOrNull { it.end } ?: end
  if (known != null && (next == null || known < next)) return known
  val last = words.maxByOrNull { it.start }
  return (last?.start ?: start ?: 0L) + LONGEST + 90 * (last?.let { it.to - it.from } ?: value.length)
}

private fun words(text: String, voices: List<CueLine>, until: Long?, offset: Long): List<Word> {
  val found = voices.flatMap { v ->
    val bytes = v.value.encodeToByteArray()
    val base = text.indexOf(v.value)
    var after = 0
    v.cue.mapIndexedNotNull { n, cue ->
      if (cue.value.isBlank()) return@mapIndexedNotNull null
      // The words of one voice may lie scattered over the line; then they are looked up one after another.
      val from = if (base >= 0) base + bytes.decodeToString(0, cue.byteStart.coerceIn(0, bytes.size)).length else text.indexOf(cue.value.trim(), after)
      if (from !in text.indices) return@mapIndexedNotNull null
      after = from + cue.value.trim().length
      val end = cue.end ?: minOf(v.cue.getOrNull(n + 1)?.start ?: v.end ?: until ?: Long.MAX_VALUE, cue.start + LONGEST)
      Word(cue.start - offset, maxOf(cue.start, end) - offset, from, text.length)
    }
  }.sortedBy { it.from }
  // Letters without a time of their own go with the word before them, and those at the start with the first word.
  return found.mapIndexedNotNull { n, w ->
    val from = if (n == 0) 0 else w.from
    val to = found.getOrNull(n + 1)?.from ?: text.length
    val length = text.substring(from, to).trimEnd().length
    if (length == 0) null else w.copy(from = from, to = from + length)
  }
}
