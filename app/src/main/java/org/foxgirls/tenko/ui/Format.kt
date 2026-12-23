package org.foxgirls.tenko.ui

import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.count
import org.foxgirls.tenko.data.millis
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** 3:05, or 1:02:05 */
fun time(seconds: Long): String {
  val s = maxOf(0, seconds)
  val h = s / 3600
  val m = s % 3600 / 60
  return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s % 60) else String.format(Locale.US, "%d:%02d", m, s % 60)
}
fun time(seconds: Int) = time(seconds.toLong())

/** 48 min, or 2 h 5 min */
fun length(seconds: Int): String {
  val m = maxOf(1, (seconds / 60f).roundToInt())
  return if (m < 60) "$m min" else "${m / 60} h" + if (m % 60 > 0) " ${m % 60} min" else ""
}

fun bytes(n: Long): String {
  var x = n.toDouble()
  var i = 0
  while (x >= 1000 && i < 4) { x /= 1000; i++ }
  return (if (x >= 100 || i == 0) "${x.roundToInt()}" else String.format(Locale.US, "%.1f", x)) + " " + listOf("B", "KB", "MB", "GB", "TB")[i]
}

fun ago(iso: String?): String {
  val t = millis(iso)
  if (t == 0L) return "Never"
  val s = (System.currentTimeMillis() - t) / 1000.0
  return when {
    s < 90 -> "Just now"
    s < 5400 -> "${(s / 60).roundToInt()} min ago"
    s < 86400 -> "${(s / 3600).roundToInt()} h ago"
    s < 86400 * 45 -> count((s / 86400).roundToInt(), "day") + " ago"
    else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(t))
  }
}

private val LOSSLESS = setOf("flac", "alac", "wav", "aiff", "ape", "wv", "dsf", "dff", "tta")
/** FLAC 24/96 for lossless files, MP3 320 for the others. */
fun quality(s: Song): String {
  val name = s.suffix?.uppercase().orEmpty()
  if (s.suffix?.lowercase() in LOSSLESS && s.bitDepth > 0 && s.samplingRate > 0) return "$name ${s.bitDepth}/${khz(s.samplingRate)}"
  return if (s.bitRate > 0) "$name ${s.bitRate}" else name
}
fun khz(rate: Int) = if (rate % 1000 == 0) "${rate / 1000}" else String.format(Locale.US, "%.1f", rate / 1000f)

/** The server's texts come as small pieces of HTML. */
fun plain(html: String?) = html?.let { androidx.core.text.HtmlCompat.fromHtml(it.replace(Regex("<a [^>]*>Read more[^<]*</a>\\.?"), ""), 0).toString().trim() }?.takeIf { it.isNotEmpty() }
