package org.foxgirls.tenko

import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.engine.fresh
import org.foxgirls.tenko.engine.gaps
import org.junit.Assert.assertEquals
import org.junit.Test

class SimilarTest {
  /** A dot is one of the user's own songs, a plus is one that was added. */
  private fun gaps(queue: String, current: Int = 0, waiting: Int = 0): List<Int> = gaps(queue.map { it == '+' }, current, waiting)

  @Test fun everyThirdSongIsFollowedByAnAddedOne() {
    assertEquals(listOf(2, 5, 7), gaps("........"))
    assertEquals(listOf(2, 5, 8, 11), gaps(".".repeat(100)))
    assertEquals(listOf(52, 55, 58, 61), gaps(".".repeat(100), 50))
  }

  @Test fun whatWasAddedBeforeIsNotAddedAgain() {
    assertEquals(emptyList<Int>(), gaps("...+...+"))
    assertEquals(emptyList<Int>(), gaps("...+...+", 1))
    assertEquals(emptyList<Int>(), gaps("...+", 3))
    assertEquals(listOf(6), gaps("...+....+", 3).take(1))
  }

  @Test fun songsAskedToPlayNextStayTogether() {
    assertEquals(4, gaps(".".repeat(20), 0, 4).first())
  }

  @Test fun anEmptyQueueStaysEmpty() = assertEquals(emptyList<Int>(), gaps(""))

  @Test fun theSameSongIsNotAddedTwice() {
    val queue = listOf(Song("1", "Fox", "Ann"))
    val found = listOf(Song("1", "Fox", "Ann"), Song("2", "FOX", "ann"), Song("3", "Fox", "Bob"), Song("4", "Owl", "Ann"), Song("5", "Owl", "Ann"))
    assertEquals(listOf("3", "4"), fresh(found, queue).map { it.id })
  }
}
