package org.foxgirls.tenko

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.foxgirls.tenko.data.*
import java.io.File
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Against a server with two libraries: container kissa-test2, 44 songs in "Music Library" and 5 in "Audiobooks". Skipped where it does not run. */
class FoldersTest {
  @Test fun librariesCanBeSwitchedOff() {
    val rig = File("../.tools/rig/test.json")
    assumeTrue(rig.exists())
    val password = json.parseToJsonElement(rig.readText()).jsonObject["password"]!!.jsonPrimitive.content
    val api = Api(Server("t", "t", listOf("http://127.0.0.1:4601"), "admin", md5(password + "abcdef"), "abcdef"))
    assumeTrue(runCatching { api.ping() }.isSuccess)
    val file = File.createTempFile("tenko", ".db").apply { delete() }
    // A copy from an older version has no column for the library.
    BundledSQLiteDriver().open(file.path).use { c -> Library.SCHEMA.split(";").filter { it.isNotBlank() }.forEach { s -> c.prepare(s).use { it.step() } } }
    var db = Library(BundledSQLiteDriver(), file.path)
    assertTrue(db.sync(api, false))
    assertEquals(listOf("Audiobooks" to 5, "Music Library" to 44), db.folders().map { it.name to it.songs })
    assertEquals(listOf(14, 9, 49), db.counts().let { listOf(it.albums, it.artists, it.songs) })
    val (books, music) = db.folders()
    fun hana() = db.artists("a.name = ?", listOf("Hana Mori Trio")).single().albumCount
    assertEquals(3, hana())

    db.show(listOf(music.id))
    assertEquals(listOf(12, 8, 44, 7), db.counts().let { listOf(it.albums, it.artists, it.songs, it.genres) })
    assertEquals(2, hana())
    assertEquals(7, db.genres().size)
    assertEquals(44, db.songs().size)
    assertTrue(db.search("lighthouse").let { it.albums.isEmpty() && it.songs.isEmpty() })
    val chapter = db.songs(SongQuery("s.title = ?", listOf("Chapter One"), every = true)).single()
    assertEquals("the queue still finds it", 1, db.songsByIds(listOf(chapter.id)).size)
    assertTrue(db.shown(listOf(chapter)).isEmpty())

    // The choice survives a restart and a new copy.
    db.close(); db = Library(BundledSQLiteDriver(), file.path)
    assertEquals(44, db.counts().songs)
    db.sync(api, true)
    assertEquals(listOf(44, 49), listOf(db.counts().songs, db.counts(every = true).songs))

    db.show(listOf(books.id))
    assertEquals(listOf(2, 2, 5), db.counts().let { listOf(it.albums, it.artists, it.songs) })
    assertEquals(listOf("Hana Mori Trio", "Ada Quill"), db.artists(byCount = true).map { it.name }.sortedDescending())
    db.show(emptyList())
    assertEquals("never nothing at all", 49, db.counts().songs)
    db.close(); file.delete()
  }
}
