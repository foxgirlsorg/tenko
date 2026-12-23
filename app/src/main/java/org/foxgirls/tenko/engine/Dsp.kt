package org.foxgirls.tenko.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One filter of the equalizer. [type] is PK, LS, HS, LP, HP or NO. */
data class Band(val type: String, val freq: Double, val gain: Double, val q: Double)

/** Everything the signal path needs to know. Immutable: the audio thread reads one snapshot per buffer. */
data class DspConfig(
  val eqEnabled: Boolean = false,
  val preampDb: Double = 0.0,
  val bands: List<Band> = emptyList(),
  val balance: Double = 0.0,
  val mono: Boolean = false,
  val width: Double = 1.0,
  val crossfeed: Double = 0.0,
  val boostDb: Double = 0.0,
  val limiter: Boolean = true,
)

fun dbToGain(db: Double) = 10.0.pow(db / 20.0)

/** RBJ cookbook biquad, normalised to a0 = 1. */
class Coefficients(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
  /** Gain in dB at [freq]. */
  fun responseDb(freq: Double, rate: Double): Double {
    val w = 2 * PI * freq / rate
    val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
    val nr = b0 + b1 * c1 + b2 * c2; val ni = -(b1 * s1 + b2 * s2)
    val dr = 1 + a1 * c1 + a2 * c2; val di = -(a1 * s1 + a2 * s2)
    return 10 * log10((nr * nr + ni * ni) / (dr * dr + di * di))
  }

  companion object {
    val FLAT = Coefficients(1.0, 0.0, 0.0, 0.0, 0.0)

    fun of(band: Band, rate: Double): Coefficients {
      if (band.freq >= rate * 0.49 || band.freq <= 0) return FLAT
      val a = 10.0.pow(band.gain / 40)
      val w = 2 * PI * band.freq / rate
      val c = cos(w)
      val alpha = sin(w) / (2 * max(0.05, band.q))
      val sq = 2 * sqrt(a) * alpha
      val v = when (band.type) {
        "LS" -> doubleArrayOf(
          a * ((a + 1) - (a - 1) * c + sq), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - sq),
          (a + 1) + (a - 1) * c + sq, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - sq,
        )
        "HS" -> doubleArrayOf(
          a * ((a + 1) + (a - 1) * c + sq), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - sq),
          (a + 1) - (a - 1) * c + sq, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - sq,
        )
        "LP" -> doubleArrayOf((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + alpha, -2 * c, 1 - alpha)
        "HP" -> doubleArrayOf((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
        "NO" -> doubleArrayOf(1.0, -2 * c, 1.0, 1 + alpha, -2 * c, 1 - alpha)
        else -> doubleArrayOf(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
      }
      return Coefficients(v[0] / v[3], v[1] / v[3], v[2] / v[3], v[4] / v[3], v[5] / v[3])
    }
  }
}

/** The signal path: ReplayGain and preamp, equalizer, crossfeed, width, mono, balance, boost, limiter. */
class Dsp {
  @Volatile var config = DspConfig()

  /** ReplayGain of the track that is passing through right now, in dB. */
  @Volatile var trackGainDb = 0.0

  private var rate = 0
  private var channels = 0
  private var applied: DspConfig? = null
  private var filters: Array<Coefficients> = emptyArray()
  private var z = DoubleArray(0)
  private var gain = -1.0
  private var limiterGain = 1.0
  private var release = 0.0
  private var glide = 0.0
  private var lpL = 0.0
  private var lpR = 0.0
  private var lpK = 0.0

  // The last samples that left the chain, for the spectrum. Written by the audio thread only.
  private val ring = FloatArray(4096)
  @Volatile private var ringPos = 0

  fun configure(sampleRate: Int, channelCount: Int) {
    if (sampleRate == rate && channelCount == channels) return
    rate = sampleRate
    channels = channelCount
    release = 1 - exp(-1.0 / (0.12 * rate))
    glide = 1 - exp(-1.0 / (0.015 * rate))
    lpK = 1 - exp(-2 * PI * 700 / rate)
    applied = null
    reset()
  }

  /** Forgets the past. For a seek; never between two gapless tracks. */
  fun reset() {
    z.fill(0.0)
    limiterGain = 1.0
    gain = -1.0
    lpL = 0.0
    lpR = 0.0
  }

  /** Steps straight to the next track's level, at the exact sample where that track starts. */
  fun startTrack(gainDb: Double) {
    trackGainDb = gainDb
    gain = -1.0
  }

  private fun apply(c: DspConfig) {
    filters = if (c.eqEnabled) Array(c.bands.size) { Coefficients.of(c.bands[it], rate.toDouble()) } else emptyArray()
    val need = filters.size * channels * 2
    if (z.size != need) z = DoubleArray(need)
    applied = c
  }

  fun process(buf: FloatArray, frames: Int) {
    val c = config
    if (c !== applied) apply(c)
    val target = dbToGain(trackGainDb + (if (c.eqEnabled) c.preampDb else 0.0) + c.boostDb)
    if (gain < 0) gain = target
    val stereo = channels == 2
    val left = if (c.balance > 0) 1 - c.balance else 1.0
    val right = if (c.balance < 0) 1 + c.balance else 1.0
    val feed = c.crossfeed * 0.6
    val norm = 1 / (1 + feed)
    var pos = ringPos
    var i = 0
    for (f in 0 until frames) {
      gain += (target - gain) * glide
      var peak = 0.0
      for (ch in 0 until channels) {
        var x = buf[i + ch] * gain
        var s = ch * filters.size * 2
        for (k in filters) {
          val y = k.b0 * x + z[s]
          z[s] = k.b1 * x - k.a1 * y + z[s + 1]
          z[s + 1] = k.b2 * x - k.a2 * y
          x = y
          s += 2
        }
        buf[i + ch] = x.toFloat()
      }
      if (stereo) {
        var l = buf[i].toDouble()
        var r = buf[i + 1].toDouble()
        if (feed > 0) {
          lpL += (l - lpL) * lpK
          lpR += (r - lpR) * lpK
          val nl = (l + lpR * feed) * norm
          r = (r + lpL * feed) * norm
          l = nl
        }
        if (c.width != 1.0) {
          val m = (l + r) / 2
          val d = (l - r) / 2 * c.width
          l = m + d
          r = m - d
        }
        if (c.mono) {
          l = (l + r) / 2
          r = l
        }
        buf[i] = (l * left).toFloat()
        buf[i + 1] = (r * right).toFloat()
      }
      if (c.limiter) {
        for (ch in 0 until channels) peak = max(peak, abs(buf[i + ch].toDouble()))
        val allowed = if (peak > CEILING) CEILING / peak else 1.0
        limiterGain = if (allowed < limiterGain) allowed else limiterGain + (min(1.0, allowed) - limiterGain) * release
        if (limiterGain < 1) for (ch in 0 until channels) buf[i + ch] = (buf[i + ch] * limiterGain).toFloat()
      }
      ring[pos and 4095] = if (stereo) (buf[i] + buf[i + 1]) / 2 else buf[i]
      pos++
      i += channels
    }
    ringPos = pos
  }

  /** Level per band in dB (about -90 to 0), log-spaced from 25 Hz to 18 kHz. */
  fun spectrum(count: Int): FloatArray {
    val n = 2048
    val sampleRate = rate
    val out = FloatArray(count) { -90f }
    if (sampleRate == 0) return out
    val re = DoubleArray(n)
    val im = DoubleArray(n)
    val end = ringPos
    for (k in 0 until n) re[k] = ring[(end - n + k) and 4095] * (0.5 - 0.5 * cos(2 * PI * k / n))
    fft(re, im)
    val lo = ln(25.0)
    val hi = ln(18000.0)
    for (b in 0 until count) {
      val f0 = exp(lo + (hi - lo) * b / count)
      val f1 = exp(lo + (hi - lo) * (b + 1) / count)
      val i0 = (f0 * n / sampleRate).toInt().coerceIn(1, n / 2 - 1)
      val i1 = max(i0, (f1 * n / sampleRate).toInt().coerceAtMost(n / 2 - 1))
      var m = 0.0
      for (k in i0..i1) m = max(m, sqrt(re[k] * re[k] + im[k] * im[k]))
      out[b] = max(-90.0, 20 * log10(m * 4 / n + 1e-9)).toFloat()
    }
    return out
  }

  private fun fft(re: DoubleArray, im: DoubleArray) {
    val n = re.size
    var j = 0
    for (i in 1 until n) {
      var bit = n shr 1
      while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
      j = j or bit
      if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
    }
    var len = 2
    while (len <= n) {
      val a = -2 * PI / len
      for (i in 0 until n step len) for (k in 0 until len / 2) {
        val wr = cos(a * k); val wi = sin(a * k)
        val p = i + k; val q = p + len / 2
        val xr = re[q] * wr - im[q] * wi; val xi = re[q] * wi + im[q] * wr
        re[q] = re[p] - xr; im[q] = im[p] - xi
        re[p] += xr; im[p] += xi
      }
      len = len shl 1
    }
  }

  companion object { const val CEILING = 0.985 }
}
