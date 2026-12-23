package org.foxgirls.tenko.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray

data class SongQuery(val where: String = "1", val args: List<Any> = emptyList(), val order: String = "s.title COLLATE NOCASE", val limit: Int = 50000, val join: String = "")

enum class AlbumSort(val label: String, val sql: String, val down: Boolean) {
  NAME("Name", "a.name COLLATE NOCASE", false), ARTIST("Artist", "a.artist COLLATE NOCASE", false), YEAR("Year", "a.year", true), ADDED("Date added", "a.created", true),
  PLAYS("Times played", "a.playCount", true), PLAYED("Last played", "a.played", true), RATING("Rating", "a.rating", true), RANDOM("Random", "RANDOM()", false),
}

/** The copy of the server's library on the phone. Every call blocks. */
class Library(driver: SQLiteDriver, file: String) : AutoCloseable {
  private val writer = driver.open(file)
  private val reader: SQLiteConnection
  private val readLock = Any()

  init {
    writer.execSQL("PRAGMA journal_mode = WAL")
    writer.execSQL("PRAGMA synchronous = NORMAL")
    writer.execSQL("PRAGMA busy_timeout = 5000")
    SCHEMA.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach(writer::execSQL)
    reader = if (file == ":memory:") writer else driver.open(file).also { it.execSQL("PRAGMA busy_timeout = 5000") }
  }

  override fun close() {
    synchronized(readLock) { if (reader !== writer) reader.close() }
    synchronized(writer) { writer.close() }
  }

  private fun SQLiteStatement.bind(args: List<Any?>) = args.forEachIndexed { i, a ->
    when (a) {
      null -> bindNull(i + 1)
      is Long -> bindLong(i + 1, a)
      is Int -> bindLong(i + 1, a.toLong())
      is Boolean -> bindLong(i + 1, if (a) 1 else 0)
      is Double -> bindDouble(i + 1, a)
      else -> bindText(i + 1, a.toString())
    }
  }

  fun run(sql: String, vararg args: Any?) = synchronized(writer) { writer.prepare(sql).use { it.bind(args.toList()); it.step(); Unit } }

  private fun <T> transaction(work: () -> T): T = synchronized(writer) {
    writer.execSQL("BEGIN IMMEDIATE")
    try { work().also { writer.execSQL("COMMIT") } } catch (e: Throwable) { writer.execSQL("ROLLBACK"); throw e }
  }

  fun <T> all(sql: String, args: List<Any?> = emptyList(), read: (SQLiteStatement) -> T): List<T> = synchronized(readLock) {
    reader.prepare(sql).use { s ->
      s.bind(args)
      ArrayList<T>().apply { while (s.step()) add(read(s)) }
    }
  }

  private fun SQLiteStatement.text(i: Int) = if (isNull(i)) null else getText(i)
  private fun SQLiteStatement.num(i: Int) = if (isNull(i)) 0 else getLong(i).toInt()
  private fun SQLiteStatement.long(i: Int) = if (isNull(i)) 0L else getLong(i)

  fun meta(key: String) = all("SELECT value FROM meta WHERE key = ?", listOf(key)) { it.text(0) }.firstOrNull()
  fun setMeta(key: String, value: String) = run("INSERT OR REPLACE INTO meta VALUES (?, ?)", key, value)

  // Copying

  /** Without a new scan on the server only favourites and playlists are read again. Returns whether everything was. */
  fun sync(api: Api, full: Boolean, stamp: Long = System.currentTimeMillis(), report: (Int, Int) -> Unit = { _, _ -> }): Boolean {
    val scan = api.scan()
    val mark = "${scan.lastScan}/${scan.count}"
    // Play counts change without a scan, so a full copy is made once a day anyway.
    val whole = full || meta("scan") != mark || stamp - (meta("synced")?.toLongOrNull() ?: 0) > 86_400_000
    if (whole) {
      pages({ api.songPage(it, PAGE) }) { page, n ->
        run(PUT_SONGS, stamp, page.toString())
        report(n, maxOf(scan.count.toInt(), n))
      }
      pages({ api.albumPage(it, PAGE) }) { page, _ -> run(PUT_ALBUMS, stamp, page.toString()) }
      run(PUT_ARTISTS, stamp, api.allArtists().toString())
      transaction {
        for (t in listOf("songs", "albums", "artists")) run("DELETE FROM $t WHERE seen <> ?", stamp)
        setMeta("scan", mark)
        setMeta("synced", stamp.toString())
      }
    } else {
      val s = api.starredIds()
      for ((table, list) in listOf("songs" to s.songs, "albums" to s.albums, "artists" to s.artists)) transaction {
        val ids = text(list)
        run("UPDATE $table SET starred = 0 WHERE starred > 0 AND id NOT IN (SELECT value FROM json_each(?))", ids)
        run("UPDATE $table SET starred = ? WHERE COALESCE(starred, 0) = 0 AND id IN (SELECT value FROM json_each(?))", stamp, ids)
      }
    }
    syncPlaylists(api)
    return whole
  }

  private fun pages(ask: (Int) -> JsonArray, store: (JsonArray, Int) -> Unit) {
    var offset = 0
    while (true) {
      val page = ask(offset)
      offset += page.size
      if (page.isNotEmpty()) store(page, offset)
      if (page.size < PAGE) return
    }
  }

  private fun text(ids: List<String>) = json.encodeToString(ListSerializer(String.serializer()), ids)

  fun syncPlaylists(api: Api) {
    val page = api.playlistPage()
    val list = page.map { json.decodeFromJsonElement(Playlist.serializer(), it) }
    val before = all("SELECT id, changed FROM playlists") { it.getText(0) to it.text(1) }.toMap()
    val songs = list.filter { it.id !in before || before[it.id] != it.changed }.associate { p -> p.id to api.playlist(p.id).entry.map { it.id } }
    transaction {
      songs.forEach { (id, s) -> putPlaylistSongs(id, s) }
      val ids = text(list.map { it.id })
      run("DELETE FROM playlists WHERE id NOT IN (SELECT value FROM json_each(?))", ids)
      run("DELETE FROM playlist_songs WHERE playlistId NOT IN (SELECT value FROM json_each(?))", ids)
      run(PUT_PLAYLISTS, page.toString())
    }
  }

  private fun putPlaylistSongs(id: String, songs: List<String>) {
    run("DELETE FROM playlist_songs WHERE playlistId = ?", id)
    run("INSERT INTO playlist_songs SELECT ?, key, value FROM json_each(?)", id, text(songs))
  }
  fun setPlaylistSongs(id: String, songs: List<String>) = transaction { putPlaylistSongs(id, songs) }

  // Reading

  fun songs(q: SongQuery = SongQuery()): List<Song> =
    all("SELECT $SONG FROM songs s ${q.join} WHERE ${q.where} ORDER BY ${q.order} LIMIT ${q.limit}", q.args) { r ->
      val gain = (22..25).map { if (r.isNull(it)) null else r.getDouble(it) }
      Song(
        r.getText(0), r.text(1).orEmpty(), r.text(2), r.text(3), r.text(4), r.text(5), r.text(6), r.num(7), r.num(8), r.num(9), r.num(10), r.text(11), r.text(12), r.num(13), r.num(14), r.num(15),
        size = r.long(16), bpm = r.num(17), playCount = r.num(18), played = iso(r.long(19)), starred = iso(r.long(20)), userRating = r.num(21),
        replayGain = if (gain.any { it != null }) ReplayGain(gain[0], gain[1], gain[2], gain[3]) else null, state = r.text(26),
      )
    }

  fun albumSongs(id: String) = songs(SongQuery("s.albumId = ?", listOf(id), IN_ALBUM))
  fun playlistSongs(id: String) = songs(SongQuery("p.playlistId = ?", listOf(id), "p.pos", join = "JOIN playlist_songs p ON p.songId = s.id"))
  fun songsByIds(ids: List<String>) = songs(SongQuery(args = listOf(text(ids)), order = "w.key", join = "JOIN json_each(?) w ON w.value = s.id"))
  /** What the lists leave out: path, comment, channels and the day it was added. */
  fun details(id: String): Song? = all("SELECT json FROM songs WHERE id = ?", listOf(id)) { json.decodeFromString<Song>(it.getText(0)) }.firstOrNull()

  fun albums(where: String = "1", args: List<Any> = emptyList(), sort: AlbumSort = AlbumSort.NAME, flip: Boolean = false, limit: Int = 50000): List<Album> {
    val desc = if (sort != AlbumSort.RANDOM && sort.down != flip) " DESC" else ""
    val then = if (sort == AlbumSort.ARTIST) "a.year" else "a.name COLLATE NOCASE"
    return all("SELECT a.id, a.name, a.artist, a.artistId, a.coverArt, a.songCount, a.duration, a.year, a.genre, a.created, a.starred, a.rating, a.playCount, a.played, (SELECT x.suffix FROM songs x WHERE x.albumId = a.id LIMIT 1) FROM albums a WHERE $where ORDER BY ${sort.sql}$desc, $then LIMIT $limit", args) { r ->
      Album(r.getText(0), r.text(1).orEmpty(), r.text(2), r.text(3), r.text(4), r.num(5), r.num(6), r.num(7), r.text(8), iso(r.long(9)), iso(r.long(10)), r.num(11), r.num(12), iso(r.long(13)), r.text(14))
    }
  }

  fun artists(where: String = "a.albumCount > 0", args: List<Any> = emptyList(), byCount: Boolean = false, flip: Boolean = false, limit: Int = 50000): List<Artist> =
    all("SELECT a.id, a.name, a.coverArt, a.albumCount, a.starred FROM artists a WHERE $where ORDER BY ${if (byCount) "a.albumCount ${if (flip) "" else "DESC"}, " else ""}a.name COLLATE NOCASE ${if (!byCount && flip) "DESC" else ""} LIMIT $limit", args) { r ->
      Artist(r.getText(0), r.text(1).orEmpty(), r.text(2), r.num(3), iso(r.long(4)))
    }

  fun genres(): List<Genre> =
    all("SELECT genre, COUNT(*), COUNT(DISTINCT albumId), MIN(coverArt) FROM songs WHERE COALESCE(genre, '') <> '' GROUP BY genre COLLATE NOCASE ORDER BY genre COLLATE NOCASE") { Genre(it.getText(0), it.num(1), it.num(2), it.text(3)) }

  fun playlists(where: String = "1", vararg args: Any): List<Playlist> =
    all("SELECT id, name, comment, owner, public, songCount, duration, coverArt, changed FROM playlists WHERE $where ORDER BY name COLLATE NOCASE", args.toList()) { r ->
      Playlist(r.getText(0), r.text(1).orEmpty(), r.text(2), r.text(3), r.num(4) == 1, r.num(5), r.num(6), r.text(7), r.text(8))
    }

  data class Counts(val albums: Int = 0, val artists: Int = 0, val songs: Int = 0, val genres: Int = 0, val starred: Int = 0, val downloads: Int = 0)
  fun counts() = all(
    """SELECT (SELECT COUNT(*) FROM albums), (SELECT COUNT(*) FROM artists WHERE albumCount > 0), (SELECT COUNT(*) FROM songs), (SELECT COUNT(DISTINCT genre COLLATE NOCASE) FROM songs WHERE COALESCE(genre, '') <> ''),
    (SELECT COUNT(*) FROM songs WHERE starred > 0) + (SELECT COUNT(*) FROM albums WHERE starred > 0) + (SELECT COUNT(*) FROM artists WHERE starred > 0), (SELECT COUNT(*) FROM downloads)""") { Counts(it.num(0), it.num(1), it.num(2), it.num(3), it.num(4), it.num(5)) }.first()

  fun smarts(): List<Smart> = all("SELECT body FROM smart ORDER BY name COLLATE NOCASE") { json.decodeFromString<Smart>(it.getText(0)) }
  fun saveSmart(s: Smart) = run("INSERT OR REPLACE INTO smart VALUES (?, ?, ?)", s.id, s.name, json.encodeToString(Smart.serializer(), s))
  fun deleteSmart(id: String) = run("DELETE FROM smart WHERE id = ?", id)

  data class Found(val songs: List<Song> = emptyList(), val albums: List<Album> = emptyList(), val artists: List<Artist> = emptyList())
  /** Every word has to appear somewhere in the names; songs with it in the title come first. */
  fun search(text: String): Found {
    val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(6)
    if (words.isEmpty()) return Found()
    val like = words.map { "%${Smart.like(it)}%" }
    fun has(vararg columns: String) = words.joinToString(" AND ") { "(${columns.joinToString(" || ' ' || ") { c -> "COALESCE($c, '')" }}) LIKE ? ESCAPE '\\'" }
    return Found(
      songs(SongQuery(has("s.title", "s.artist", "s.album"), like + listOf(like[0], like[0].drop(1)), "(s.title LIKE ? ESCAPE '\\') DESC, (s.title LIKE ? ESCAPE '\\') DESC, s.playCount DESC, s.title COLLATE NOCASE", 60)),
      albums(has("a.name", "a.artist"), like, limit = 24),
      artists(has("a.name"), like, limit = 12),
    )
  }

  /** Songs like this one from the phone's own library, for servers that know no similar songs. */
  fun mixFrom(s: Song, limit: Int = 60) = songs(SongQuery(
    "s.id <> ? AND (s.artistId = ? OR s.genre = ? COLLATE NOCASE OR ABS(COALESCE(s.year, 0) - ?) <= 3)",
    listOf(s.id, s.artistId.orEmpty(), s.genre.orEmpty(), if (s.year > 0) s.year else -99, s.genre.orEmpty(), s.artistId.orEmpty()),
    "(COALESCE(s.genre = ?, 0) + COALESCE(s.artistId = ?, 0) * 0.5 + (ABS(RANDOM()) % 1000) / 700.0) DESC", limit))

  // What changes on the phone

  fun setStarred(kind: String, id: String, on: Boolean) = run("UPDATE ${kind}s SET starred = ? WHERE id = ?", if (on) System.currentTimeMillis() else 0L, id)
  fun setRating(kind: String, id: String, rating: Int) = run("UPDATE ${kind}s SET rating = ? WHERE id = ?", rating, id)
  fun played(id: String, time: Long) = transaction {
    run("UPDATE songs SET playCount = playCount + 1, played = ? WHERE id = ?", time, id)
    run("UPDATE albums SET playCount = playCount + 1, played = ? WHERE id = (SELECT albumId FROM songs WHERE id = ?)", time, id)
  }

  data class Row(val id: String, val state: String, val bytes: Long, val percent: Int, val time: Long)
  fun putDownloads(list: List<Row>, replaceAll: Boolean) = transaction {
    if (replaceAll) run("DELETE FROM downloads")
    for (d in list) if (d.state == "removed") run("DELETE FROM downloads WHERE id = ?", d.id) else run("INSERT OR REPLACE INTO downloads VALUES (?, ?, ?, ?, ?)", d.id, d.state, d.bytes, d.percent, d.time)
  }

  companion object {
    private const val PAGE = 500
    const val IN_ALBUM = "s.disc, s.track, s.title COLLATE NOCASE"
    const val DOWNLOADED = "EXISTS (SELECT 1 FROM downloads d WHERE d.id = s.id AND d.state = 'done')"

    private const val SONG = "s.id, s.title, s.artist, s.artistId, s.album, s.albumId, s.coverArt, s.duration, s.track, s.disc, s.year, s.genre, s.suffix, s.bitRate, s.bitDepth, s.samplingRate, s.size, s.bpm, s.playCount, s.played, s.starred, s.rating, s.trackGain, s.albumGain, s.trackPeak, s.albumPeak, (SELECT d.state FROM downloads d WHERE d.id = s.id)"

    const val SCHEMA = """
CREATE TABLE IF NOT EXISTS songs (id TEXT PRIMARY KEY, title TEXT, artist TEXT, artistId TEXT, album TEXT, albumId TEXT, genre TEXT, year INTEGER, track INTEGER, disc INTEGER,
  duration INTEGER, bitRate INTEGER, bitDepth INTEGER, samplingRate INTEGER, suffix TEXT, size INTEGER, coverArt TEXT, bpm INTEGER, comment TEXT, path TEXT,
  trackGain REAL, albumGain REAL, trackPeak REAL, albumPeak REAL, starred INTEGER, rating INTEGER, playCount INTEGER, played INTEGER, created INTEGER, json TEXT, seen INTEGER) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS songs_album ON songs(albumId, suffix);
CREATE INDEX IF NOT EXISTS songs_artist ON songs(artistId);
CREATE TABLE IF NOT EXISTS albums (id TEXT PRIMARY KEY, name TEXT, artist TEXT, artistId TEXT, coverArt TEXT, songCount INTEGER, duration INTEGER, year INTEGER, genre TEXT,
  starred INTEGER, rating INTEGER, playCount INTEGER, played INTEGER, created INTEGER, seen INTEGER) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS albums_artist ON albums(artistId);
CREATE TABLE IF NOT EXISTS artists (id TEXT PRIMARY KEY, name TEXT, coverArt TEXT, albumCount INTEGER, starred INTEGER, seen INTEGER) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS playlists (id TEXT PRIMARY KEY, name TEXT, comment TEXT, owner TEXT, public INTEGER, songCount INTEGER, duration INTEGER, coverArt TEXT, changed TEXT) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS playlist_songs (playlistId TEXT, pos INTEGER, songId TEXT, PRIMARY KEY (playlistId, pos)) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS smart (id TEXT PRIMARY KEY, name TEXT, body TEXT) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS downloads (id TEXT PRIMARY KEY, state TEXT, bytes INTEGER, percent INTEGER, time INTEGER) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT) WITHOUT ROWID
"""

    private fun j(name: String) = "json_extract(value, '$.$name')"
    private fun j(vararg names: String) = names.joinToString(", ") { j(it) }
    private fun ms(name: String) = "CAST(COALESCE((julianday(${j(name)}) - 2440587.5) * 86400000, 0) AS INTEGER)"

    // One statement for a whole page of the server's answer: SQLite reads the JSON itself.
    private val PUT_SONGS = "INSERT OR REPLACE INTO songs SELECT ${j("id", "title", "artist", "artistId", "album", "albumId", "genre", "year", "track", "discNumber", "duration", "bitRate", "bitDepth", "samplingRate", "suffix", "size", "coverArt", "bpm", "comment", "path", "replayGain.trackGain", "replayGain.albumGain", "replayGain.trackPeak", "replayGain.albumPeak")}, " +
      "${ms("starred")}, COALESCE(${j("userRating")}, 0), COALESCE(${j("playCount")}, 0), ${ms("played")}, ${ms("created")}, value, ?1 FROM json_each(?2)"
    private val PUT_ALBUMS = "INSERT OR REPLACE INTO albums SELECT ${j("id", "name", "artist", "artistId", "coverArt", "songCount", "duration", "year", "genre")}, " +
      "${ms("starred")}, COALESCE(${j("userRating")}, 0), COALESCE(${j("playCount")}, 0), ${ms("played")}, ${ms("created")}, ?1 FROM json_each(?2)"
    private val PUT_ARTISTS = "INSERT OR REPLACE INTO artists SELECT ${j("id", "name", "coverArt")}, COALESCE(${j("albumCount")}, 0), ${ms("starred")}, ?1 FROM json_each(?2)"
    private val PUT_PLAYLISTS = "INSERT OR REPLACE INTO playlists SELECT ${j("id", "name", "comment", "owner", "public", "songCount", "duration", "coverArt", "changed")} FROM json_each(?1)"
  }
}
