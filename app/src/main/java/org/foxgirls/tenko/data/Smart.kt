package org.foxgirls.tenko.data

import kotlinx.serialization.Serializable

/** Smart playlists: rules over the library on the phone, turned into SQL. */
enum class Kind { TEXT, NUMBER, DATE, FLAG }

enum class Field(val label: String, val kind: Kind, val sql: String) {
  TITLE("Title", Kind.TEXT, "s.title"), ARTIST("Artist", Kind.TEXT, "s.artist"), ALBUM("Album", Kind.TEXT, "s.album"), GENRE("Genre", Kind.TEXT, "s.genre"),
  COMMENT("Comment", Kind.TEXT, "s.comment"), PATH("File path", Kind.TEXT, "s.path"), TYPE("File type", Kind.TEXT, "s.suffix"),
  YEAR("Year", Kind.NUMBER, "s.year"), RATING("Rating", Kind.NUMBER, "s.rating"), PLAYS("Times played", Kind.NUMBER, "s.playCount"),
  LENGTH("Length in seconds", Kind.NUMBER, "s.duration"), BITRATE("Bitrate in kbps", Kind.NUMBER, "s.bitRate"), BPM("Tempo in BPM", Kind.NUMBER, "s.bpm"), RATE("Sample rate in Hz", Kind.NUMBER, "s.samplingRate"),
  PLAYED("Last played", Kind.DATE, "s.played"), ADDED("Added", Kind.DATE, "s.created"),
  FAVOURITE("Favourite", Kind.FLAG, "(COALESCE(s.starred, 0) > 0)"), DOWNLOADED("Downloaded", Kind.FLAG, "EXISTS (SELECT 1 FROM downloads d WHERE d.id = s.id AND d.state = 'done')"),
}

enum class Op(val label: String, val kinds: Set<Kind>) {
  CONTAINS("contains", setOf(Kind.TEXT)), LACKS("does not contain", setOf(Kind.TEXT)), STARTS("starts with", setOf(Kind.TEXT)),
  IS("is", setOf(Kind.TEXT, Kind.NUMBER)), IS_NOT("is not", setOf(Kind.TEXT, Kind.NUMBER)),
  MORE("is more than", setOf(Kind.NUMBER)), LESS("is less than", setOf(Kind.NUMBER)), BETWEEN("is between", setOf(Kind.NUMBER)),
  WITHIN("in the last days", setOf(Kind.DATE)), BEFORE("not in the last days", setOf(Kind.DATE)), NEVER("never", setOf(Kind.DATE)),
  YES("yes", setOf(Kind.FLAG)), NO("no", setOf(Kind.FLAG)),
}

/** Either one condition, or a group of them when [rules] is set. */
@Serializable
data class Rule(val field: Field = Field.GENRE, val op: Op = Op.IS, val value: String = "", val to: String = "", val rules: List<Rule>? = null, val all: Boolean = true)

enum class SmartSort(val label: String, val sql: String) {
  RANDOM("Random", "RANDOM()"), TITLE("Title", "s.title COLLATE NOCASE"), ARTIST("Artist", "s.artist COLLATE NOCASE"), ALBUM("Album", "s.album COLLATE NOCASE"), YEAR("Year", "s.year"),
  RATING("Rating", "s.rating"), PLAYS("Times played", "s.playCount"), PLAYED("Last played", "s.played"), ADDED("Date added", "s.created"),
}

@Serializable
data class Smart(val id: String, val name: String, val root: Rule, val sort: SmartSort = SmartSort.RANDOM, val desc: Boolean = false, val limit: Int = 100) {
  fun query(now: Long = System.currentTimeMillis()): SongQuery {
    val args = ArrayList<Any>()
    val where = sql(root, args, now) ?: "1"
    val tail = if (sort == SmartSort.RANDOM) "" else "${if (desc) " DESC" else ""}, s.album COLLATE NOCASE, s.disc, s.track"
    return SongQuery(where = where, args = args, order = sort.sql + tail, limit = if (limit > 0) limit else 5000)
  }

  companion object {
    /**
     * [v] as a pattern for GLOB that takes every letter in either case. LIKE and NOCASE do so for the English ones
     * only, and the case functions of SQLite are no better.
     */
    fun glob(v: String) = buildString {
      for (c in v.codePoints().toArray()) {
        val upper = Character.toUpperCase(c)
        val all = linkedSetOf(c, upper, Character.toLowerCase(c), Character.toLowerCase(upper))
        // In brackets, what has a meaning in a pattern stands for itself.
        val bare = all.size == 1 && c != '*'.code && c != '?'.code && c != '['.code
        if (!bare) append('[')
        for (x in all) appendCodePoint(x)
        if (!bare) append(']')
      }
    }

    /** A condition without a usable value says nothing, so it is left out rather than matching nothing. */
    private fun sql(r: Rule, args: MutableList<Any>, now: Long): String? {
      if (r.rules != null) {
        val parts = r.rules.mapNotNull { sql(it, args, now) }
        return if (parts.isEmpty()) null else parts.joinToString(if (r.all) " AND " else " OR ", "(", ")")
      }
      val f = r.field.sql
      val text = r.value.trim()
      return when (r.field.kind) {
        Kind.FLAG -> if (r.op == Op.NO) "NOT $f" else f
        Kind.DATE -> {
          if (r.op == Op.NEVER) return "COALESCE($f, 0) = 0"
          val days = text.toDoubleOrNull() ?: return null
          args += now - (days * 86_400_000).toLong()
          if (r.op == Op.BEFORE) "COALESCE($f, 0) < ?" else "COALESCE($f, 0) >= ?"
        }
        Kind.NUMBER -> {
          val n = text.toDoubleOrNull() ?: return null
          args += n
          when (r.op) {
            Op.BETWEEN -> { args += r.to.trim().toDoubleOrNull() ?: n; "COALESCE($f, 0) BETWEEN ? AND ?" }
            Op.MORE -> "COALESCE($f, 0) > ?"
            Op.LESS -> "COALESCE($f, 0) < ?"
            Op.IS_NOT -> "COALESCE($f, 0) <> ?"
            else -> "COALESCE($f, 0) = ?"
          }
        }
        Kind.TEXT -> {
          if (text.isEmpty()) return null
          when (r.op) {
            Op.IS -> { args += glob(text); "COALESCE($f, '') GLOB ?" }
            Op.IS_NOT -> { args += glob(text); "COALESCE($f, '') NOT GLOB ?" }
            Op.STARTS -> { args += "${glob(text)}*"; "COALESCE($f, '') GLOB ?" }
            Op.LACKS -> { args += "*${glob(text)}*"; "COALESCE($f, '') NOT GLOB ?" }
            else -> { args += "*${glob(text)}*"; "COALESCE($f, '') GLOB ?" }
          }
        }
      }
    }
  }
}
