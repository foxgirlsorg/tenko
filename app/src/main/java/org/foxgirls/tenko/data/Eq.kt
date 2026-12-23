package org.foxgirls.tenko.data

import org.foxgirls.tenko.engine.Band
import org.foxgirls.tenko.engine.Coefficients
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

@Serializable
data class EqBand(val type: String = "PK", val freq: Double = 1000.0, val gain: Double = 0.0, val q: Double = 1.0, val on: Boolean = true) {
  fun forPlayer() = Band(type, freq, gain, q)
}

@Serializable
data class EqProfile(val id: String, val name: String, val graphic: Boolean, val preamp: Double, val bands: List<EqBand>)

object Eq {
  val TYPES = listOf("PK" to "Peak", "LS" to "Low shelf", "HS" to "High shelf", "HP" to "Low cut", "LP" to "High cut", "NO" to "Notch")
  val FREQS = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
  const val MAX_BANDS = 20
  const val GAIN_LIMIT = 15.0
  fun hasGain(type: String) = type == "PK" || type == "LS" || type == "HS"

  fun graphic(gains: List<Double>) = FREQS.mapIndexed { i, f -> EqBand("PK", f.toDouble(), gains.getOrElse(i) { 0.0 }, 1.41) }

  /** Gain in dB of all filters together, computed with the very filters the player runs. */
  fun response(bands: List<EqBand>, freqs: DoubleArray, rate: Double = 48000.0): DoubleArray {
    val filters = bands.filter { it.on }.map { Coefficients.of(it.forPlayer(), rate) }
    return DoubleArray(freqs.size) { i -> filters.sumOf { it.responseDb(freqs[i], rate) } }
  }

  fun logFreqs(n: Int, lo: Double = 20.0, hi: Double = 20000.0) = DoubleArray(n) { lo * (hi / lo).pow(it / (n - 1.0)) }

  /** The preamp that keeps the loudest point of the curve at 0 dB. */
  fun safePreamp(bands: List<EqBand>): Double {
    val peak = response(bands, logFreqs(200)).max()
    return if (peak < 0.05) 0.0 else -ceil(peak * 10) / 10
  }

  /** Reads the ParametricEQ.txt and FixedBandEQ.txt files of AutoEq, and what Equalizer APO writes. */
  fun parse(text: String): Pair<Double, List<EqBand>>? {
    fun number(pattern: String, line: String) = Regex(pattern, RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
    val types = mapOf("PK" to "PK", "PEQ" to "PK", "LS" to "LS", "LSC" to "LS", "LSQ" to "LS", "HS" to "HS", "HSC" to "HS", "HSQ" to "HS", "LP" to "LP", "LPQ" to "LP", "HP" to "HP", "HPQ" to "HP", "NO" to "NO")
    var preamp: Double? = null
    val bands = ArrayList<EqBand>()
    for (line in text.lines()) {
      if (preamp == null) preamp = number("""^\s*Preamp:\s*(-?[\d.,]+)""", line)
      val m = Regex("""^\s*Filter\s*\d*\s*:\s*(ON|OFF)\s+([A-Z]+)""", RegexOption.IGNORE_CASE).find(line) ?: continue
      val type = types[m.groupValues[2].uppercase()] ?: continue
      val freq = number("""Fc\s+([\d.,]+)""", line) ?: continue
      if (bands.size >= MAX_BANDS) break
      bands += EqBand(type, freq, number("""Gain\s+(-?[\d.,]+)""", line) ?: 0.0, number("""\bQ\s+([\d.,]+)""", line) ?: 0.707, m.groupValues[1].equals("ON", true))
    }
    if (bands.isEmpty()) return null
    return (preamp ?: safePreamp(bands)) to bands
  }

  fun write(p: EqProfile) = buildString {
    append(String.format(Locale.US, "Preamp: %.1f dB", p.preamp))
    p.bands.forEachIndexed { i, b ->
      val type = if (b.type == "LS" || b.type == "HS") "${b.type}C" else b.type
      append(String.format(Locale.US, "\nFilter %d: %s %s Fc %d Hz", i + 1, if (b.on) "ON" else "OFF", type, b.freq.roundToInt()))
      if (hasGain(b.type)) append(String.format(Locale.US, " Gain %.1f dB", b.gain))
      append(String.format(Locale.US, " Q %.2f", b.q))
    }
  }

  private fun preset(id: String, name: String, vararg gains: Double) = graphic(gains.toList()).let { EqProfile(id, name, true, safePreamp(it), it) }
  val PRESETS = listOf(
    preset("flat", "Flat"),
    preset("bass", "More bass", 5.0, 4.5, 3.0, 1.0),
    preset("lessbass", "Less bass", -5.0, -4.0, -3.0, -1.5),
    preset("late", "Late at night", 3.5, 2.5, 0.5, 0.0, 0.0, 0.0, 0.5, 1.0, 1.5, 2.0),
    preset("warm", "Warm", 2.0, 2.5, 2.5, 1.5, 0.5, 0.0, -0.5, -1.5, -2.0, -2.5),
    preset("voice", "Voices", -4.0, -3.0, -1.0, 0.5, 2.0, 3.0, 3.0, 1.5, 0.0, -1.0),
    preset("bright", "Bright", 0.0, 0.0, 0.0, -0.5, 0.0, 0.5, 1.5, 3.0, 3.5, 4.0),
  )

  fun hz(f: Double) = if (f >= 1000) "${if (f % 1000 != 0.0 && f < 10000) String.format(Locale.US, "%.1f", f / 1000) else (f / 1000).roundToInt()} kHz" else "${f.roundToInt()} Hz"
  fun db(g: Double) = (if (g > 0.04) "+" else if (g < -0.04) "−" else "") + String.format(Locale.US, "%.1f dB", abs(g))

  /** One line of the AutoEq index: the headphone, who measured it and where its files are. */
  data class Headphone(val name: String, val source: String, val path: String) {
    val file get() = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/$path/${URLEncoder.encode(name, "UTF-8").replace("+", "%20")}%20ParametricEQ.txt"
  }
  const val INDEX = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/INDEX.md"
  private val LINE = Regex("""^- \[(.+)]\(\./(.+)\) by (.+)$""")
  fun parseIndex(text: String) = text.lineSequence().mapNotNull { LINE.find(it)?.destructured?.let { (n, p, s) -> Headphone(n, s, p) } }.toList()
}
