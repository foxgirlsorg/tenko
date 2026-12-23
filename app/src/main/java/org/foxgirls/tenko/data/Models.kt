package org.foxgirls.tenko.data

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Reads the server's answers and the app's own files. Fields that are not known here are skipped. */
val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false; isLenient = true }

@Serializable
data class ReplayGain(val trackGain: Double? = null, val albumGain: Double? = null, val trackPeak: Double? = null, val albumPeak: Double? = null)

/** A song, named as the server names it. A radio station travels the same way, with a [streamUrl]. */
@Serializable
data class Song(
  val id: String,
  val title: String = "",
  val artist: String? = null,
  val artistId: String? = null,
  val album: String? = null,
  val albumId: String? = null,
  val coverArt: String? = null,
  val duration: Int = 0,
  val track: Int = 0,
  val discNumber: Int = 0,
  val year: Int = 0,
  val genre: String? = null,
  val suffix: String? = null,
  val bitRate: Int = 0,
  val bitDepth: Int = 0,
  val samplingRate: Int = 0,
  val channelCount: Int = 0,
  val size: Long = 0,
  val path: String? = null,
  val bpm: Int = 0,
  val comment: String? = null,
  val playCount: Int = 0,
  val played: String? = null,
  val created: String? = null,
  val starred: String? = null,
  val userRating: Int = 0,
  val replayGain: ReplayGain? = null,
  val streamUrl: String? = null,
  /** State of the download: queued, running, done or failed */
  val state: String? = null,
) {
  val isRadio get() = streamUrl != null
  val isStarred get() = starred != null
}

@Serializable
data class Album(
  val id: String,
  val name: String = "",
  val artist: String? = null,
  val artistId: String? = null,
  val coverArt: String? = null,
  val songCount: Int = 0,
  val duration: Int = 0,
  val year: Int = 0,
  val genre: String? = null,
  val created: String? = null,
  val starred: String? = null,
  val userRating: Int = 0,
  val playCount: Int = 0,
  val played: String? = null,
  val suffix: String? = null,
)

@Serializable
data class Artist(val id: String, val name: String = "", val coverArt: String? = null, val albumCount: Int = 0, val starred: String? = null)

@Serializable
data class Playlist(
  val id: String,
  val name: String = "",
  val comment: String? = null,
  val owner: String? = null,
  val public: Boolean = false,
  val songCount: Int = 0,
  val duration: Int = 0,
  val coverArt: String? = null,
  val changed: String? = null,
  val entry: List<Song> = emptyList(),
)

@Serializable
data class Station(val id: String, val name: String = "", val streamUrl: String = "", val homePageUrl: String? = null) {
  fun asSong() = Song(id = "radio-$id", title = name, artist = "Radio", streamUrl = streamUrl)
}

data class Genre(val name: String, val songs: Int, val albums: Int, val coverArt: String?)

@Serializable
data class LyricLine(val start: Long? = null, val value: String = "")
data class Lyrics(val synced: Boolean, val lines: List<LyricLine>) {
  /** The line that is being sung at [ms], or -1 before the first. */
  fun lineAt(ms: Long): Int = lines.indexOfLast { (it.start ?: 0) <= ms }
}

fun millis(iso: String?): Long = iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() ?: runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0
fun iso(ms: Long): String? = if (ms > 0) Instant.ofEpochMilli(ms).toString() else null

fun count(n: Int, what: String) = "${String.format(java.util.Locale.US, "%,d", n)} $what${if (n == 1) "" else "s"}"
