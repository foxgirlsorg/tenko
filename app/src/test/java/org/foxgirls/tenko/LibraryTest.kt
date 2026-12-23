package org.foxgirls.tenko

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.foxgirls.tenko.data.*
import java.io.File
import java.io.IOException
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test

/** Against the real test server: container kissa-test, account in .tools/rig/test.json. Skipped where it does not run. */
class LibraryTest {
  companion object {
    private lateinit var server: Server
    private lateinit var api: Api
    private val db by lazy { Library(BundledSQLiteDriver(), ":memory:") }

    @BeforeClass @JvmStatic fun open() {
      val rig = File("../.tools/rig/test.json")
      assumeTrue(rig.exists())
      val r = json.parseToJsonElement(rig.readText()).jsonObject.mapValues { it.value.jsonPrimitive.content }
      server = Server("t", "t", listOf(r["url"]!!), "admin", md5(r["password"] + "abcdef"), "abcdef")
      api = Api(server)
      assumeTrue(runCatching { api.ping() }.isSuccess)
      assertTrue(db.sync(api, false))
    }
  }

  @Test fun refusalAndSilenceAreToldApart() {
    try { Api(server.copy(token = "x")).ping(); fail() } catch (e: ServerException) { assertEquals(40, e.code) }
    try { Api(server.copy(urls = listOf("http://127.0.0.1:1"))).ping(); fail() } catch (e: IOException) {}
  }

  @Test fun secondAddressIsUsedWhenTheFirstIsDead() = Api(server.copy(urls = listOf("http://127.0.0.1:1") + server.urls)).ping()

  @Test fun wholeLibraryArrives() {
    val c = db.counts()
    assertEquals(listOf(12, 8, 44, 7), listOf(c.albums, c.artists, c.songs, c.genres))
    assertFalse(db.sync(api, false))
    assertEquals(c, db.counts())
  }

  @Test fun songsKeepReplayGainAndOrder() {
    val album = db.albums("a.name = ?", listOf("Rain on Yotsuya")).single()
    val songs = db.albumSongs(album.id)
    assertEquals(listOf("Low Lamp", "Rain on Yotsuya", "Second Cup", "Matchbook", "Last Train Home"), songs.map { it.title })
    assertEquals(-7.7, songs[0].replayGain!!.trackGain!!, 0.001)
    assertEquals(96000, songs[0].samplingRate)
    assertEquals("flac", album.suffix)
    assertNotNull(db.details(songs[0].id)?.path)
  }

  @Test fun searchNeedsEveryWordAndTakesAnyCharacter() {
    val r = db.search("night paper")
    assertEquals("Night Buses", r.albums[0].name)
    assertEquals("Night Buses", r.songs[0].title)
    db.search("it's 100%_ \\")
    assertEquals(1, db.search("Éclat").songs.size)
  }

  @Test fun smartPlaylists() {
    fun run(root: Rule) = db.songs(Smart("x", "x", root, SmartSort.YEAR, true, 100).query())
    val old = run(Rule(rules = listOf(Rule(Field.YEAR, Op.LESS, "1980"), Rule(all = false, rules = listOf(Rule(Field.GENRE, Op.IS, "jazz"), Rule(Field.GENRE, Op.CONTAINS, "high"))))))
    assertEquals(13, old.size)
    assertEquals(1977, old[0].year)
    assertTrue(run(Rule(rules = listOf(Rule(Field.ADDED, Op.WITHIN, "30")))).isNotEmpty())
    assertTrue(run(Rule(rules = listOf(Rule(Field.DOWNLOADED, Op.YES)))).isEmpty())
    val some = run(Rule(rules = listOf(Rule(Field.TYPE, Op.IS_NOT, "mp3"), Rule(Field.LENGTH, Op.BETWEEN, "1", "900"))))
    assertTrue(some.isNotEmpty() && some.none { it.suffix == "mp3" })
    assertEquals("an unfinished rule is ignored", 44, run(Rule(rules = listOf(Rule(Field.YEAR, Op.MORE, "")))).size)
  }

  @Test fun playlistsFromStartToEnd() {
    val ids = db.songs(SongQuery(limit = 3)).map { it.id }
    val p = api.createPlaylist("Test & Trial", ids.take(2))
    api.addToPlaylist(p.id, listOf(ids[2]))
    api.setPlaylistSongs(p.id, listOf(ids[2], ids[0], ids[1]))
    api.editPlaylist(p.id, "Renamed", "note", false)
    db.syncPlaylists(api)
    assertEquals(listOf(ids[2], ids[0], ids[1]), db.playlistSongs(p.id).map { it.id })
    assertEquals("Renamed", db.playlists("id = ?", p.id).single().name)
    api.setPlaylistSongs(p.id, emptyList())
    assertEquals(0, api.playlist(p.id).entry.size)
    api.deletePlaylist(p.id)
    db.syncPlaylists(api)
    assertTrue(db.playlists("id = ?", p.id).isEmpty())
  }

  @Test fun favouritesAndRatings() {
    val s = db.songs(SongQuery(limit = 1)).single()
    api.star("song", s.id, true)
    db.sync(api, false)
    assertTrue(db.songsByIds(listOf(s.id)).single().isStarred)
    api.rate(s.id, 4)
    db.sync(api, true)
    assertEquals(4, db.songsByIds(listOf(s.id)).single().userRating)
    api.star("song", s.id, false)
    api.rate(s.id, 0)
    db.sync(api, false)
    assertFalse(db.songsByIds(listOf(s.id)).single().isStarred)
  }

  @Test fun lyricsQueueRadioShareAndMix() {
    val s = db.songs(SongQuery("s.title = ?", listOf("Night Buses"))).single()
    val l = api.lyrics(s.id)!!
    assertTrue(l.synced)
    assertEquals(5100L, l.lines[1].start)
    assertEquals(listOf(-1, 0, 1), listOf(0L, 2000L, 5100L).map(l::lineAt))
    api.savePlayQueue(listOf(s.id), s.id, 1234)
    assertEquals(1234L, api.playQueue()?.position)
    api.saveStation(null, "Rig FM", "http://127.0.0.1/x")
    api.deleteStation(api.stations().first { it.name == "Rig FM" }.id)
    assertTrue(api.share(s.albumId!!).startsWith("http"))
    assertTrue(db.mixFrom(s).size > 5)
  }
}
