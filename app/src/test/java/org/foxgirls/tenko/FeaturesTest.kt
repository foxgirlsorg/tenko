package org.foxgirls.tenko

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.foxgirls.tenko.data.*
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class FeaturesTest {
  private fun answer(text: String) = json.parseToJsonElement(text).jsonObject

  @Test fun onlyAServerThatSaysSoHasTheExtras() {
    val ours = extensionNames(answer("""{"openSubsonicExtensions":[{"name":"formPost","versions":[1]},{"name":"foxgirlsConnect","versions":[1]},{"name":"foxgirlsBlockedArtists","versions":[1]}]}"""))
    assertTrue(Feature.CONNECT in ours && Feature.BLOCKED in ours)
    val stock = extensionNames(answer("""{"openSubsonicExtensions":[{"name":"formPost","versions":[1]}]}"""))
    assertFalse(Feature.CONNECT in stock || Feature.BLOCKED in stock)
    assertTrue(extensionNames(answer("{}")).isEmpty())
  }

  @Test fun songsThatSoundAlikeAreReadInOrder() {
    val found = sonicMatches(answer("""{"status":"ok","sonicMatch":[{"entry":{"id":"a","title":"Near"},"similarity":0.9},{"entry":{"id":"b"},"similarity":-1}]}"""))
    assertEquals(listOf("a", "b"), found.map { it.id })
    assertTrue(sonicMatches(answer("""{"status":"ok"}""")).isEmpty())
    assertTrue(Feature.SONIC in extensionNames(answer("""{"openSubsonicExtensions":[{"name":"sonicSimilarity","versions":[1]}]}""")))
  }

  @Test fun blockedSongsAreLeftOutUnlessAskedFor() {
    val blocked: (String) -> Boolean = { it.startsWith("x") }
    assertEquals(listOf("a", "b") to -1, allowed(listOf("a", "x1", "b"), -1, blocked))
    assertEquals(listOf("a", "x2", "b") to 1, allowed(listOf("x1", "a", "x2", "b"), 2, blocked))
    assertEquals(listOf("x1", "x2") to -1, allowed(listOf("x1", "x2"), -1, blocked))
  }

  @Test fun songsAreFoundByAnyCreditAsArtist() {
    Library(BundledSQLiteDriver(), ":memory:").use { db ->
      fun put(id: String, artist: String, json: String) = db.run("INSERT INTO songs (id, artistId, json) VALUES (?, ?, ?)", id, artist, json)
      put("own", "bad", "{}")
      put("guest", "ok", """{"artists":[{"id":"ok"},{"id":"bad"}]}""")
      put("onTheirAlbum", "ok", """{"albumArtists":[{"id":"bad"}]}""")
      put("composed", "ok", """{"contributors":[{"role":"composer","artist":{"id":"bad"}}]}""")
      assertEquals(setOf("own", "guest", "onTheirAlbum"), db.songsOf(listOf("bad")))
      assertTrue(db.songsOf(emptyList()).isEmpty())
    }
  }

  @Test fun onlyANewerSignedReleaseIsOffered() {
    assertTrue(newer("v1.0.1", "1.0.0"))
    assertTrue(newer("1.10", "1.9.3"))
    assertFalse(newer("v1.0.0", "1.0.0"))
    fun release(tag: String, vararg names: String) = releaseIn(
      answer("""{"tag_name":"$tag","assets":[${names.joinToString { """{"name":"$it","browser_download_url":"https://example.org/$it"}""" }}]}"""), "1.0.0", "arm64-v8a")
    assertEquals("https://example.org/Tenko-1.1.0-arm64.apk", release("v1.1.0", "Tenko-1.1.0-arm64-unsigned.apk", "Tenko-1.1.0-x86_64.apk", "Tenko-1.1.0-arm64.apk")!!.apk)
    assertNull(release("v1.0.0", "Tenko-1.0.0-arm64.apk"))
    assertNull(release("v1.1.0", "Tenko-1.1.0-x86_64.apk"))
  }

  @Test fun aReleaseSaysWhatIsNew() {
    val files = """"assets":[{"name":"Tenko-1.1.0-arm64.apk","browser_download_url":"https://example.org/a.apk"}]"""
    fun notes(body: String) = releaseIn(answer("""{"tag_name":"v1.1.0",$files,"body":$body}"""), "1.0.0", "arm64-v8a")!!.notes
    assertEquals(listOf("First", "Second"), notes(""""## What's new\r\n\r\n- First\r\n  With more\r\n  - and more\r\n- Second\r\n\r\n**All changes:** https://example.org""""))
    assertTrue(notes("null").isEmpty())
  }
}
