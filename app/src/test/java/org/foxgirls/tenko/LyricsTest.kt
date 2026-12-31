package org.foxgirls.tenko

import org.foxgirls.tenko.data.SentLyrics
import org.foxgirls.tenko.data.Word
import org.foxgirls.tenko.data.json
import org.foxgirls.tenko.data.lyricsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTest {
  private fun read(vararg text: String) = lyricsOf(text.map { json.decodeFromString<SentLyrics>(it) })

  @Test fun bytesBecomeLettersAndTheOffsetMovesEverything() {
    val l = read("""{"kind":"main","synced":true,"offset":100,"line":[{"start":2700,"value":"눈을 뜬"}],"cueLine":[{"index":0,"value":"눈을 뜬","cue":[
      {"start":2700,"end":3000,"value":"눈","byteStart":0,"byteEnd":2},{"start":3000,"end":3100,"value":"을","byteStart":3,"byteEnd":5},
      {"start":3100,"end":3500,"value":" ","byteStart":6,"byteEnd":6},{"start":3500,"end":4100,"value":"뜬","byteStart":7,"byteEnd":9}]}]}""")!!
    assertEquals(2600L, l.lines[0].start)
    assertEquals(listOf(Word(2600, 2900, 0, 1), Word(2900, 3000, 1, 2), Word(3400, 4000, 3, 4)), l.lines[0].words)
  }

  @Test fun missingEndsLastUntilTheNextWordButNotThroughAPause() {
    val l = read("""{"synced":true,"line":[{"start":0,"value":"Oh my love"},{"start":60000,"value":"Next"}],"cueLine":[{"index":0,"value":"Oh my love","cue":[
      {"start":0,"value":"Oh","byteStart":0,"byteEnd":1},{"start":900,"value":"love","byteStart":6,"byteEnd":9}]}]}""")!!
    // "my" has no time of its own and goes with "Oh".
    assertEquals(listOf(Word(0, 900, 0, 5), Word(900, 2400, 6, 10)), l.lines[0].words)
    assertTrue(l.lines[1].words.isEmpty())
  }

  @Test fun twoVoicesShareALine() {
    val l = read("""{"synced":true,"line":[{"start":0,"value":"Stay (stay) here"}],"cueLine":[
      {"index":0,"agentId":"a","value":"Stay here","cue":[{"start":0,"end":500,"value":"Stay","byteStart":0,"byteEnd":3},{"start":800,"end":1200,"value":"here","byteStart":5,"byteEnd":8}]},
      {"index":0,"agentId":"b","value":"(stay)","cue":[{"start":400,"end":900,"value":"(stay)","byteStart":0,"byteEnd":5}]}]}""")!!
    assertEquals("Stay (stay) here", l.lines[0].value)
    assertEquals(listOf(Word(0, 500, 0, 4), Word(400, 900, 5, 11), Word(800, 1200, 12, 16)), l.lines[0].words)
  }

  @Test fun translationsAreSkippedAndWordsWin() {
    val lines = """{"kind":"main","synced":true,"line":[{"start":0,"value":"By line"}]}"""
    val words = """{"kind":"main","synced":true,"line":[{"start":0,"value":"By word"}],"cueLine":[{"index":0,"value":"By word","cue":[{"start":0,"end":9,"value":"By","byteStart":0,"byteEnd":1}]}]}"""
    val other = """{"kind":"translation","synced":true,"line":[{"start":0,"value":"Anders"}]}"""
    assertEquals("By word", read(other, lines, words)!!.lines[0].value)
    assertEquals("By line", read(other, """{"line":[{"value":"Plain"}]}""", lines)!!.lines[0].value)
    assertNull(read(other))
  }

  @Test fun aWordFillsWhileItIsSung() {
    val w = Word(1000, 2000, 0, 1)
    assertEquals(listOf(0f, 0f, 0.25f, 1f), listOf(0L, 1000L, 1250L, 2000L).map(w::part))
  }
}
