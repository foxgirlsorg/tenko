package org.foxgirls.tenko.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** An account on a server. The password itself is never kept, only the salted token. */
@Serializable
data class Server(
  val id: String,
  val name: String,
  /** Tried in this order: the address at home, then the public one. */
  val urls: List<String>,
  val user: String,
  val token: String,
  val salt: String,
  val headers: Map<String, String> = emptyMap(),
)

/** The server answered, and refused. */
class ServerException(message: String, val code: Int) : Exception(message)

fun md5(text: String) = MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

fun cleanUrl(text: String): String {
  val t = text.trim().trimEnd('/').replace(Regex("""/(app|rest)(/.*)?$"""), "")
  return if (t.isEmpty() || Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(t)) t else "http://$t"
}

/** The songs in an answer to getSonicSimilarTracks, the closest first. */
fun sonicMatches(answer: JsonObject): List<Song> =
  (answer["sonicMatch"] as? JsonArray).orEmpty().mapNotNull { m -> (m as? JsonObject)?.get("entry")?.let { json.decodeFromJsonElement<Song>(it) } }

/** The Subsonic API as Navidrome speaks it. Every call blocks; an [IOException] means that no address answered. */
class Api(val server: Server) {
  @Volatile private var base: String? = if (server.urls.size == 1) server.urls[0] else null
  @Volatile private var checkedAt = 0L

  fun forgetAddress() { if (server.urls.size > 1) base = null }

  /** The address that answers. The one at home is asked first, again every few minutes. */
  private fun baseUrl(): String {
    val known = base
    if (known != null && (server.urls.size == 1 || System.currentTimeMillis() - checkedAt < 300_000)) return known
    val found = server.urls.dropLast(1).firstOrNull { u -> runCatching { ask(u, "ping", emptyList(), 1500) }.isSuccess } ?: server.urls.last()
    base = found
    checkedAt = System.currentTimeMillis()
    return found
  }

  private fun encode(query: List<Pair<String, Any?>>) =
    (listOf("u" to server.user, "t" to server.token, "s" to server.salt, "v" to "1.16.1", "c" to "Tenko", "f" to "json") + query)
      .filter { it.second != null }.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v.toString(), "UTF-8")}" }

  /** For players that fetch by themselves. */
  fun url(method: String, vararg query: Pair<String, Any?>) = "${baseUrl()}/rest/$method?${encode(query.toList())}"
  /** The same without asking the network which address answers, for the main thread. */
  fun quickUrl(method: String, vararg query: Pair<String, Any?>) = "${base ?: server.urls.last()}/rest/$method?${encode(query.toList())}"

  fun open(url: String, timeout: Int = 15000) = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = minOf(timeout, 10000)
    readTimeout = timeout
    setRequestProperty("User-Agent", "Tenko")
    server.headers.forEach { (k, v) -> setRequestProperty(k, v) }
  }

  private fun ask(base: String, method: String, query: List<Pair<String, Any?>>, timeout: Int): JsonObject {
    val c = open("$base/rest/$method", timeout)
    try {
      // POST, because a playlist's songs do not fit into an address.
      c.requestMethod = "POST"
      c.doOutput = true
      c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
      c.outputStream.use { it.write(encode(query).toByteArray()) }
      val ok = c.responseCode in 200..299
      val text = (if (ok) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
      val r = runCatching { json.parseToJsonElement(text).jsonObject["subsonic-response"]!!.jsonObject }.getOrNull()
        ?: throw ServerException(if (ok) "This address does not answer like a Navidrome server." else "The server answered with error ${c.responseCode}.", c.responseCode)
      if (r["status"]?.jsonPrimitive?.content != "ok") {
        val e = r["error"]?.jsonObject
        throw ServerException(e?.get("message")?.jsonPrimitive?.content ?: "The server refused.", e?.get("code")?.jsonPrimitive?.int ?: 0)
      }
      return r
    } catch (e: IllegalArgumentException) {
      throw IOException(e)
    } finally {
      c.disconnect()
    }
  }

  fun call(method: String, vararg query: Pair<String, Any?>, timeout: Int = 20000): JsonObject = try {
    ask(baseUrl(), method, query.toList(), timeout)
  } catch (e: IOException) {
    if (server.urls.size < 2) throw e
    forgetAddress()
    ask(baseUrl(), method, query.toList(), timeout)
  }

  private fun many(key: String, values: List<Any>) = values.map { key to it }.toTypedArray()
  private operator fun JsonObject.div(key: String): JsonObject? = this[key] as? JsonObject
  private inline fun <reified T> JsonObject?.list(key: String): List<T> = (this?.get(key) as? JsonArray)?.map { json.decodeFromJsonElement<T>(it) }.orEmpty()
  private inline fun <reified T> JsonElement?.one(): T = json.decodeFromJsonElement(this ?: throw ServerException("The server left something out.", 0))

  /** Empty for a server that has none, or does not know the question. */
  fun extensions(): Set<String> = try { extensionNames(call("getOpenSubsonicExtensions", timeout = 10000)) } catch (e: ServerException) { emptySet() }
  private fun JsonObject.blocked() = (this / "blockedArtists").array("id").map { it.jsonPrimitive.content }.toSet()
  fun blockedArtists(): Set<String> = call("getBlockedArtists").blocked()
  fun setArtistBlocked(id: String, on: Boolean): Set<String> = call("setArtistBlocked", "id" to id, "blocked" to on).blocked()
  fun ping() { call("ping", timeout = 10000) }
  /** One page of all songs, as the server's own JSON. */
  fun songPage(offset: Int, count: Int, folder: String? = null) = call("search3", "musicFolderId" to folder, "query" to "", "songCount" to count, "songOffset" to offset, "albumCount" to 0, "artistCount" to 0, timeout = 60000).div("searchResult3").array("song")
  fun albumPage(offset: Int, size: Int, folder: String? = null) = call("getAlbumList2", "musicFolderId" to folder, "type" to "alphabeticalByName", "size" to size, "offset" to offset, timeout = 60000).div("albumList2").array("album")
  /** The libraries on the server that this account may use, by id. */
  fun folders(): Map<String, String> = (call("getMusicFolders") / "musicFolders").array("musicFolder").map { it.jsonObject }.associate { f -> f["id"]!!.jsonPrimitive.content.let { it to (f["name"]?.jsonPrimitive?.content ?: "Library $it") } }
  /** Navidrome answers with an error for a library without music. */
  fun artistsIn(folder: String) = try { allArtists(folder) } catch (e: ServerException) { if (e.code == 70) JsonArray(emptyList()) else throw e }
  fun allArtists(folder: String? = null) = JsonArray(call("getArtists", "musicFolderId" to folder, timeout = 60000).div("artists").array("index").flatMap { (it as? JsonObject).array("artist") })
  private fun JsonObject?.array(key: String) = this?.get(key) as? JsonArray ?: JsonArray(emptyList())

  data class Starred(val songs: List<String>, val albums: List<String>, val artists: List<String>)
  fun starredIds(): Starred {
    val s = call("getStarred2", timeout = 60000) / "starred2"
    fun ids(key: String) = s.array(key).map { it.jsonObject["id"]!!.jsonPrimitive.content }
    return Starred(ids("song"), ids("album"), ids("artist"))
  }
  fun starredSongs(): List<Song> = (call("getStarred2") / "starred2").list("song")
  fun search(text: String, count: Int = 50): List<Song> = (call("search3", "query" to text, "songCount" to count, "albumCount" to 0, "artistCount" to 0) / "searchResult3").list("song")
  fun randomSongs(count: Int): List<Song> = (call("getRandomSongs", "size" to count) / "randomSongs").list("song")
  fun newestAlbums(count: Int): List<Album> = (call("getAlbumList2", "type" to "newest", "size" to count) / "albumList2").list("album")
  fun artists(): List<Artist> = allArtists().map { json.decodeFromJsonElement(it) }
  fun artistAlbums(id: String): List<Album> = (call("getArtist", "id" to id) / "artist").list("album")
  fun albumSongs(id: String): List<Song> = (call("getAlbum", "id" to id) / "album").list("song")
  fun song(id: String): Song = call("getSong", "id" to id)["song"].one()

  @Serializable data class Scan(val count: Long = 0, val lastScan: String? = null)
  fun scan(): Scan = call("getScanStatus")["scanStatus"].one()

  fun playlistPage() = (call("getPlaylists") / "playlists").array("playlist")
  fun playlists(): List<Playlist> = playlistPage().map { json.decodeFromJsonElement(it) }
  fun playlist(id: String): Playlist = call("getPlaylist", "id" to id)["playlist"].one()
  fun createPlaylist(name: String, songs: List<String>): Playlist = call("createPlaylist", "name" to name, *many("songId", songs))["playlist"].one()
  fun addToPlaylist(id: String, songs: List<String>) { call("updatePlaylist", "playlistId" to id, *many("songIdToAdd", songs)) }
  /** Replaces all songs, which is how the API moves one. */
  fun setPlaylistSongs(id: String, songs: List<String>) {
    if (songs.isNotEmpty()) call("createPlaylist", "playlistId" to id, *many("songId", songs))
    else call("updatePlaylist", "playlistId" to id, *many("songIndexToRemove", playlist(id).entry.indices.toList()))
  }
  fun editPlaylist(id: String, name: String, comment: String, public: Boolean) { call("updatePlaylist", "playlistId" to id, "name" to name, "comment" to comment, "public" to public) }
  fun deletePlaylist(id: String) { call("deletePlaylist", "id" to id) }

  /** [kind] is song, album or artist. */
  fun star(kind: String, id: String, on: Boolean) { call(if (on) "star" else "unstar", (if (kind == "song") "id" else "${kind}Id") to id) }
  fun rate(id: String, rating: Int) { call("setRating", "id" to id, "rating" to rating) }
  fun scrobble(id: String, time: Long?) { call("scrobble", "id" to id, "time" to time, "submission" to (time != null)) }

  /** Only where the server has [Feature.SONIC]. */
  fun sonicSimilar(id: String, count: Int = 60): List<Song> = sonicMatches(call("getSonicSimilarTracks", "id" to id, "count" to count))
  /** [id] may be an artist too: then their own songs and those of others like them. */
  fun similar(id: String, count: Int = 60): List<Song> = (call("getSimilarSongs2", "id" to id, "count" to count) / "similarSongs2").list("song")
  fun topSongs(artist: String, count: Int = 10): List<Song> = (call("getTopSongs", "artist" to artist, "count" to count) / "topSongs").list("song")
  @Serializable data class ArtistInfo(val biography: String? = null, val similarArtist: List<Artist> = emptyList())
  fun artistInfo(id: String): ArtistInfo = call("getArtistInfo2", "id" to id, "count" to 12)["artistInfo2"].one()
  fun albumNotes(id: String): String? = (call("getAlbumInfo2", "id" to id) / "albumInfo")?.get("notes")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

  /** Asks for the time of every word too, which older servers leave out. */
  fun lyrics(id: String): Lyrics? = lyricsOf((call("getLyricsBySongId", "id" to id, "enhanced" to true) / "lyricsList").list("structuredLyrics"))

  fun stations(): List<Station> = (call("getInternetRadioStations") / "internetRadioStations").list("internetRadioStation")
  fun saveStation(id: String?, name: String, url: String) { call(if (id == null) "createInternetRadioStation" else "updateInternetRadioStation", "id" to id, "name" to name, "streamUrl" to url) }
  fun deleteStation(id: String) { call("deleteInternetRadioStation", "id" to id) }

  @Serializable data class SavedQueue(val current: String? = null, val position: Long = 0, val changed: String? = null, val changedBy: String? = null, val entry: List<Song> = emptyList())
  fun playQueue(): SavedQueue? = call("getPlayQueue")["playQueue"]?.one()
  fun savePlayQueue(songs: List<String>, current: String, position: Long) { call("savePlayQueue", *many("id", songs), "current" to current, "position" to position) }
  fun share(id: String): String = (call("createShare", "id" to id) / "shares").array("share")[0].jsonObject["url"]!!.jsonPrimitive.content
}
