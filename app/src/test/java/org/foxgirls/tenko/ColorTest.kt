package org.foxgirls.tenko

import org.foxgirls.tenko.data.ACCENT
import org.foxgirls.tenko.data.Settings
import org.foxgirls.tenko.ui.colorOf
import org.foxgirls.tenko.ui.hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ColorTest {
  @Test fun codes() {
    assertEquals(0xDE6161, colorOf("#DE6161")); assertEquals(0xDE6161, colorOf(" de6161 ")); assertEquals(0xDD6666, colorOf("#d66"))
    for (bad in listOf("", "#", "de616", "de61611", "zzzzzz", "-12345")) assertNull(bad, colorOf(bad))
    assertEquals("#00000a", hex(10)); assertEquals("#de6161", hex(Settings().accent)); assertEquals(ACCENT, Settings().accent)
  }
}
