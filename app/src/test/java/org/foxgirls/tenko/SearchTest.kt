package org.foxgirls.tenko

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.foxgirls.tenko.data.*
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTest {
  private fun with(vararg titles: String, work: (Library) -> Unit) = Library(BundledSQLiteDriver(), ":memory:").use { db ->
    for (t in titles) db.run("INSERT INTO songs (id, title, artist) VALUES (?, ?, ?)", t, t, "Кино")
    work(db)
  }

  @Test fun caseDoesNotMatterInAnyAlphabet() = with("Группа крови", "ÉCLAT", "Night Buses") { db ->
    fun found(text: String) = db.search(text).songs.map { it.title }
    for (text in listOf("группа", "ГРУППА", "крОВИ", "группа кино")) assertEquals(text, listOf("Группа крови"), found(text))
    assertEquals(listOf("ÉCLAT"), found("éclat"))
    assertEquals(listOf("Night Buses"), found("nIGHT"))
    assertEquals(emptyList<String>(), found("ночь"))
  }

  @Test fun signsStandForThemselves() {
    val titles = listOf("a*b", "a?b", "a[b", "a]b", "a^b", "a-b", "a%b", "a_b", "a\\b")
    with(*titles.toTypedArray(), "axb") { db -> for (t in titles) assertEquals(listOf(t), db.search(t.uppercase()).songs.map { it.title }) }
  }

  @Test fun smartPlaylistsDoNotMindTheCaseEither() = with("Группа крови", "Пачка сигарет") { db ->
    fun count(op: Op, value: String) = db.songs(Smart("x", "x", Rule(Field.TITLE, op, value)).query()).size
    assertEquals(1, count(Op.IS, "группа КРОВИ"))
    assertEquals(1, count(Op.IS_NOT, "группа крови"))
    assertEquals(1, count(Op.STARTS, "пачка"))
    assertEquals(0, count(Op.STARTS, "сигарет"))
    assertEquals(1, count(Op.CONTAINS, "СИГ"))
    assertEquals(1, count(Op.LACKS, "СИГ"))
  }
}
