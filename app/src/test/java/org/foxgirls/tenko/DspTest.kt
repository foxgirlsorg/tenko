package org.foxgirls.tenko

import org.foxgirls.tenko.engine.*

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DspTest {
  private val rate = 48000

  /** RMS change in dB of a sine that passes the chain, left channel, after it has settled. */
  private fun gainAt(freq: Double, config: DspConfig, trackDb: Double = 0.0, amp: Double = 0.1, channel: Int = 0): Double {
    val dsp = Dsp().apply { configure(rate, 2); this.config = config; startTrack(trackDb) }
    val frames = rate
    val buf = FloatArray(frames * 2) { (amp * sin(2 * PI * freq * (it / 2) / rate)).toFloat() }
    // Uneven blocks, as the player delivers them.
    var done = 0
    while (done < frames) {
      val n = minOf(1000 + done % 37, frames - done)
      val part = buf.copyOfRange(done * 2, (done + n) * 2)
      dsp.process(part, n)
      part.copyInto(buf, done * 2)
      done += n
    }
    var sum = 0.0
    for (i in frames / 2 until frames) sum += buf[i * 2 + channel].toDouble().let { it * it }
    return 20 * log10(sqrt(sum / (frames / 2)) / (amp / sqrt(2.0)) + 1e-12)
  }

  private fun eq(vararg b: Band, preamp: Double = 0.0) = DspConfig(eqEnabled = true, bands = b.toList(), preampDb = preamp)

  @Test fun flatChainChangesNothing() = assertEquals(0.0, gainAt(1000.0, DspConfig()), 0.01)

  @Test fun peakBoostsItsFrequencyOnly() {
    val c = eq(Band("PK", 1000.0, 6.0, 1.41))
    assertEquals(6.0, gainAt(1000.0, c), 0.05)
    assertEquals(0.0, gainAt(60.0, c), 0.1)
    assertEquals(0.0, gainAt(15000.0, c), 0.1)
  }

  @Test fun shelves() {
    val low = eq(Band("LS", 105.0, 5.5, 0.7))
    assertEquals(5.5, gainAt(22.0, low), 0.3)
    assertEquals(0.0, gainAt(3000.0, low), 0.05)
    val high = eq(Band("HS", 8000.0, -4.0, 0.7))
    assertEquals(-4.0, gainAt(19000.0, high), 0.3)
    assertEquals(0.0, gainAt(300.0, high), 0.05)
  }

  @Test fun measuredGainMatchesTheDrawnCurve() {
    val bands = arrayOf(Band("LS", 105.0, 3.0, 0.7), Band("PK", 180.0, -3.4, 0.6), Band("PK", 2600.0, 4.1, 2.2), Band("HS", 9000.0, 2.0, 0.7))
    for (f in listOf(50.0, 180.0, 700.0, 2600.0, 12000.0)) {
      val drawn = bands.sumOf { Coefficients.of(it, rate.toDouble()).responseDb(f, rate.toDouble()) }
      assertEquals(drawn, gainAt(f, eq(*bands)), 0.1)
    }
  }

  @Test fun preampAndReplayGainAdd() {
    assertEquals(-9.5, gainAt(1000.0, eq(preamp = -3.0), trackDb = -6.5), 0.02)
    assertEquals(-6.5, gainAt(1000.0, DspConfig(preampDb = -3.0), trackDb = -6.5), 0.02)
  }

  @Test fun switchingEqualizerOffBypassesIt() =
    assertEquals(0.0, gainAt(1000.0, eq(Band("PK", 1000.0, 12.0, 1.0)).copy(eqEnabled = false)), 0.01)

  @Test fun limiterKeepsLoudBoostsBelowFullScale() {
    val dsp = Dsp().apply { configure(rate, 2); config = DspConfig(boostDb = 12.0) }
    val buf = FloatArray(rate * 2) { (0.9 * sin(2 * PI * 220 * (it / 2) / rate)).toFloat() }
    dsp.process(buf, rate)
    assertTrue(buf.all { abs(it) <= 0.986f })
  }

  @Test fun balanceMutesOneSide() {
    assertTrue(gainAt(1000.0, DspConfig(balance = 1.0), channel = 0) < -100)
    assertEquals(0.0, gainAt(1000.0, DspConfig(balance = 1.0), channel = 1), 0.01)
  }

  @Test fun gainStepsExactlyAtTheTrackBoundary() {
    val dsp = Dsp().apply { configure(rate, 2); startTrack(0.0) }
    val a = FloatArray(200) { 0.5f }
    dsp.process(a, 100)
    dsp.startTrack(-6.0206)
    val b = FloatArray(200) { 0.5f }
    dsp.process(b, 100)
    assertEquals(0.5f, a[199], 1e-4f)
    assertEquals(0.25f, b[0], 1e-4f)
  }

  @Test fun changingTheSampleRateKeepsTheFrequency() {
    val dsp = Dsp().apply { configure(44100, 1); config = eq(Band("PK", 1000.0, 6.0, 1.41)) }
    dsp.process(FloatArray(500), 500)
    dsp.configure(96000, 1)
    val buf = FloatArray(96000) { (0.1 * sin(2 * PI * 1000 * it / 96000)).toFloat() }
    dsp.process(buf, 96000)
    var sum = 0.0
    for (i in 48000 until 96000) sum += buf[i].toDouble() * buf[i]
    assertEquals(6.0, 20 * log10(sqrt(sum / 48000) / (0.1 / sqrt(2.0))), 0.05)
  }

  @Test fun spectrumFindsTheTone() {
    val dsp = Dsp().apply { configure(rate, 2) }
    val buf = FloatArray(8192) { (0.5 * sin(2 * PI * 1000 * (it / 2) / rate)).toFloat() }
    dsp.process(buf, 4096)
    val s = dsp.spectrum(48)
    val loudest = s.indices.maxBy { s[it] }
    val f = 25 * Math.pow(18000.0 / 25, (loudest + 0.5) / 48)
    assertTrue("peak at $f", f > 850 && f < 1180)
    assertEquals(-6.0f, s[loudest], 1.5f)
  }
}
