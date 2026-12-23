package org.foxgirls.tenko.engine

import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.ServerException
import org.foxgirls.tenko.data.json
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** Tells the server what was played. Plays without a connection wait on disk and are sent later, with their own time. */
object Scrobbler {
  @Serializable private data class Play(val server: String, val id: String, val time: Long)
  private val lock = Any()

  fun nowPlaying(id: String) = Config.io.execute { runCatching { Repo.api.scrobble(id, null) } }

  fun played(id: String, at: Long) = Config.io.execute {
    synchronized(lock) { write(read() + Play(Repo.serverId, id, at)) }
    flush()
  }

  fun flush() = synchronized(lock) {
    val all = read()
    if (all.isEmpty()) return@synchronized
    var offline = false
    val left = all.filter { p ->
      if (offline || p.server != Repo.serverId) return@filter true
      try {
        Repo.api.scrobble(p.id, p.time)
        false
      } catch (e: IOException) {
        offline = true
        true
      } catch (e: ServerException) {
        // Only what the server knows and refuses is dropped, such as a deleted song. A proxy's error page or a changed password is not that.
        offline = e.code >= 100 || e.code in 40..49
        offline
      }
    }
    if (left.size != all.size) write(left)
  }

  private fun read(): List<Play> = runCatching { json.decodeFromString(ListSerializer(Play.serializer()), Config.file("scrobbles.json").readText()) }.getOrDefault(emptyList())
  private fun write(list: List<Play>) = Config.write("scrobbles.json", json.encodeToString(ListSerializer(Play.serializer()), list))
}
