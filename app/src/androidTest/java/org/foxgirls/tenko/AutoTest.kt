package org.foxgirls.tenko

import android.content.ComponentName
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.foxgirls.tenko.engine.PlayerService
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Walks through the library the way a car does. Needs a phone that is signed in to a server with music. */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class AutoTest {
  private val ins = InstrumentationRegistry.getInstrumentation()
  private fun <T> main(work: () -> T): T { var r: T? = null; ins.runOnMainSync { r = work() }; @Suppress("UNCHECKED_CAST") return r as T }
  private fun <T> wait(f: ListenableFuture<T>): T = f.get(20, TimeUnit.SECONDS)

  @Test fun browseSearchAndPlay() {
    val c = ins.targetContext
    val b = wait(main { MediaBrowser.Builder(c, SessionToken(c, ComponentName(c, PlayerService::class.java))).buildAsync() })
    fun children(id: String) = wait(main { b.getChildren(id, 0, 200, null) }).value.orEmpty().toList()
    try {
      val root = wait(main { b.getLibraryRoot(null) }).value!!
      val top = children(root.mediaId)
      assertTrue("tabs: ${top.map { it.mediaMetadata.title }}", top.size in 2..4)
      var played: MediaItem? = null
      for (t in top) {
        var at = t
        // Down to something that can be played
        for (depth in 0..4) {
          if (at.mediaMetadata.isBrowsable != true) break
          val next = children(at.mediaId)
          println("${at.mediaMetadata.title}: ${next.size}")
          at = next.firstOrNull() ?: break
        }
        if (at.mediaMetadata.isPlayable == true) played = at
      }
      assertTrue("nothing to play", played != null)
      main { b.setMediaItem(played!!); b.prepare(); b.play() }
      var ok = false
      for (i in 0 until 40) { Thread.sleep(250); if (main { b.isPlaying && b.currentPosition > 300 }) { ok = true; break } }
      assertTrue("does not play ${played!!.mediaMetadata.title}", ok)

      // The car draws its progress bar from this.
      assertTrue("no length: ${main { b.duration }}", main { b.duration } > 0)

      wait(main { b.search("rain", null) })
      val found = wait(main { b.getSearchResult("rain", 0, 50, null) }).value.orEmpty()
      assertTrue("search finds nothing", found.isNotEmpty())
      assertEquals(true, found.any { it.mediaMetadata.title.toString().contains("rain", true) })
    } finally { main { b.pause(); b.release() } }
  }
}
