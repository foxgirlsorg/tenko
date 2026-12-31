package org.foxgirls.tenko.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What only some servers can do, by the name they announce it under. */
object Feature {
  const val CONNECT = "foxgirlsConnect"
  const val BLOCKED = "foxgirlsBlockedArtists"
  /** Songs compared by their sound. Navidrome has it with a plugin such as AudioMuse-AI. */
  const val SONIC = "sonicSimilarity"
}

/** The names in an answer to getOpenSubsonicExtensions. */
fun extensionNames(answer: JsonObject): Set<String> =
  (answer["openSubsonicExtensions"] as? JsonArray).orEmpty().mapNotNullTo(HashSet()) { (it as? JsonObject)?.get("name")?.jsonPrimitive?.content }

/** Artists never to be picked unasked, and the songs that are theirs. */
data class Blocked(val artists: Set<String> = emptySet(), val songs: Set<String> = emptySet()) {
  fun song(s: Song) = s.id in songs || s.artistId in artists
  fun artist(id: String?) = id in artists
}

/**
 * The list without what is blocked, and where [picked] ended up in it. The picked entry stays,
 * and a list of nothing but blocked songs stays whole: then it was asked for.
 */
fun <T> allowed(list: List<T>, picked: Int, blocked: (T) -> Boolean): Pair<List<T>, Int> {
  val keep = list.indices.filter { it == picked || !blocked(list[it]) }
  return if (keep.isEmpty() || keep.size == list.size) list to picked else keep.map { list[it] } to keep.indexOf(picked)
}
