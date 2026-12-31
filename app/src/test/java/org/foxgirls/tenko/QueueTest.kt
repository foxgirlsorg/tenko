package org.foxgirls.tenko

import org.foxgirls.tenko.engine.waiting
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueTest {
  private val queue = listOf("a", "x", "y", "b", "z")

  @Test fun whatPlaysNextWaitsBehindWhatWasAskedForBefore() {
    assertEquals(2, waiting(queue, 0, setOf("x", "y")))
    assertEquals(1, waiting(queue, 1, setOf("y")))
    assertEquals(0, waiting(queue, 0, emptySet()))
  }

  @Test fun aSongMovedFurtherDownDoesNotCount() {
    assertEquals(1, waiting(queue, 0, setOf("x", "z")))
    assertEquals(0, waiting(queue, 4, setOf("x", "y")))
  }
}
