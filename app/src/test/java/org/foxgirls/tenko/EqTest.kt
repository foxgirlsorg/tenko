package org.foxgirls.tenko

import org.foxgirls.tenko.data.*
import org.junit.Assert.*
import org.junit.Test

class EqTest {
  @Test fun autoEqFilesAreReadAndWrittenBack() {
    val (preamp, bands) = Eq.parse("Preamp: -6.2 dB\nFilter 1: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.70\nFilter 2: ON PK Fc 193 Hz Gain -2.9 dB Q 0.55\nFilter 3: OFF HSC Fc 10000 Hz Gain -3.1 dB Q 0.70")!!
    assertEquals(-6.2, preamp, 0.0)
    assertEquals(EqBand("LS", 105.0, 5.5, 0.7), bands[0])
    assertFalse(bands[2].on)
    assertEquals(preamp to bands, Eq.parse(Eq.write(EqProfile("x", "x", false, preamp, bands))))
    assertNull(Eq.parse("hello"))
  }

  @Test fun presetsNeverPassFullScale() = Eq.PRESETS.forEach { p -> assertTrue(p.name, Eq.response(p.bands, Eq.logFreqs(300)).max() + p.preamp <= 0.06) }

  @Test fun headphoneIndex() {
    val h = Eq.parseIndex("# Index\n- [1MORE Aero (ANC Off)](./HypetheSonics/GRAS%20in-ear/1MORE%20Aero%20(ANC%20Off)) by HypetheSonics on GRAS").single()
    assertEquals("1MORE Aero (ANC Off)", h.name)
    assertEquals("HypetheSonics on GRAS", h.source)
    assertTrue(h.file.endsWith("/1MORE%20Aero%20%28ANC%20Off%29%20ParametricEQ.txt"))
  }

  @Test fun addressesAreTidied() {
    assertEquals("http://music.example.com", cleanUrl(" music.example.com/ "))
    assertEquals("https://a.b/music", cleanUrl("https://a.b/music/app/#/album"))
    assertEquals("", cleanUrl(" "))
  }

  @Test fun settingsSurviveAnOlderFile() {
    val s = json.decodeFromString<Settings>("""{"look":"BLACK","unknown":1,"swipe":"GONE"}""")
    assertEquals(Look.BLACK, s.look)
    assertEquals(Swipe.NEXT, s.swipe)
    assertEquals(s, json.decodeFromString<Settings>(json.encodeToString(Settings.serializer(), s)))
  }
}
