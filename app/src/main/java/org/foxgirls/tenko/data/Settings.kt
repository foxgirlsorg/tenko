package org.foxgirls.tenko.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

enum class Look(val label: String) { SYSTEM("Like the phone"), LIGHT("Light"), DARK("Dark"), BLACK("Black") }
enum class GainMode(val label: String, val hint: String) {
  OFF("Off", "Every song at its own level"), TRACK("By song", "All songs equally loud"), ALBUM("By album", "Quiet songs on an album stay quiet"),
  AUTO("Automatic", "By album while an album plays, otherwise by song"),
}
enum class HomeRow(val label: String) {
  SHELF("From the shelf"), MIXES("Mixes"), RECENT("Played lately"), ADDED("New in the library"), MOST("Played most"), FORGOTTEN("Not heard for a while"), SONGS("Your songs"),
}
/** When the app asks the server for new music by itself */
enum class Check(val label: String, val hint: String) {
  OPEN("Whenever the app is opened", "Also when you come back to it"), START("When the app starts", "Not when you come back to it"), NEVER("Never", "Only when you pull down the first screen or update by hand"),
}
enum class Swipe(val label: String) { NEXT("Play next"), LAST("Add to the queue"), STAR("Favourite"), NONE("Nothing") }

/** [format] is raw for the original file. */
@Serializable data class Quality(val format: String = "raw", val bitrate: Int = 0) {
  val label get() = if (format == "raw") "Original file" else "${format.replaceFirstChar { it.uppercase() }.let { if (it == "Mp3") "MP3" else it }} at $bitrate kbps"
}
@Serializable data class Shown(val row: HomeRow, val on: Boolean = true)
@Serializable data class Effects(val balance: Float = 0f, val mono: Boolean = false, val width: Float = 1f, val crossfeed: Float = 0f, val boost: Float = 0f, val limiter: Boolean = true)

const val ACCENT = 0xDE6161

@Serializable
data class Settings(
  val look: Look = Look.SYSTEM,
  /** RGB, for buttons, switches and progress */
  val accent: Int = ACCENT,
  val coverColor: Boolean = true,
  val obi: Boolean = true,
  val home: List<Shown> = HomeRow.entries.map { Shown(it) },
  val swipe: Swipe = Swipe.NEXT,
  val grid: Boolean = true,
  val albumSort: AlbumSort = AlbumSort.NAME,
  val albumFlip: Boolean = false,
  val searches: List<String> = emptyList(),
  val syncQueue: Boolean = true,
  val check: Check = Check.OPEN,
  /** Looks on GitHub once a day for a newer Tenko */
  val updates: Boolean = true,

  val wifi: Quality = Quality(),
  val mobile: Quality = Quality("mp3", 192),
  val download: Quality = Quality(),
  val cacheMb: Int = 1024,
  val prefetch: Int = 1,
  val downloadWifiOnly: Boolean = true,

  val gain: GainMode = GainMode.AUTO,
  val gainPreamp: Float = 0f,
  val gainFallback: Float = -6f,
  val gainNoClipping: Boolean = true,
  val crossfade: Float = 0f,
  val crossfadeAlbums: Boolean = false,
  val skipSilence: Boolean = false,
  val hiRes: Boolean = false,
  val speed: Float = 1f,
  val pitch: Float = 1f,
  val scrobble: Boolean = true,
  val resumeLong: Boolean = true,

  val eqOn: Boolean = false,
  val eqActive: String = "flat",
  val eqProfiles: List<EqProfile> = Eq.PRESETS,
  /** Profile per output, for example "bluetooth:WH-1000XM5" */
  val eqOutputs: Map<String, String> = emptyMap(),
  val fx: Effects = Effects(),
) {
  fun profile(output: String) = (eqOutputs[output] ?: eqActive).let { id -> eqProfiles.find { it.id == id } } ?: eqProfiles.first()
}

/** Settings and accounts on disk. */
class Prefs(context: Context) {
  private val store = context.getSharedPreferences("tenko", Context.MODE_PRIVATE)
  private val state = MutableStateFlow(load())
  val settings: StateFlow<Settings> = state.asStateFlow()

  private fun load(): Settings {
    val s = store.getString("settings", null)?.let { runCatching { json.decodeFromString<Settings>(it) }.getOrNull() } ?: return Settings()
    // Rows that a newer version adds appear at the end.
    return s.copy(home = s.home + HomeRow.entries.filter { r -> s.home.none { it.row == r } }.map { Shown(it) })
  }

  fun change(edit: (Settings) -> Settings) {
    state.update(edit)
    store.edit().putString("settings", json.encodeToString(Settings.serializer(), state.value)).apply()
  }

  fun strings(key: String): Set<String> = store.getStringSet(key, null).orEmpty().toSet()
  fun setStrings(key: String, value: Set<String>) = store.edit().putStringSet(key, value).apply()

  fun number(key: String, fallback: Long = 0) = store.getLong(key, fallback)
  fun setNumber(key: String, value: Long?) = store.edit().apply { if (value == null) remove(key) else putLong(key, value) }.apply()

  @Serializable data class Accounts(val servers: List<Server> = emptyList(), val active: String? = null)
  /** Accounts are encrypted with a key that never leaves the phone's key store. */
  var accounts: Accounts
    get() = runCatching { json.decodeFromString<Accounts>(decrypt(store.getString("accounts", null)!!)) }.getOrDefault(Accounts())
    set(value) = store.edit().putString("accounts", encrypt(json.encodeToString(Accounts.serializer(), value))).apply()

  private fun key(): SecretKey {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
      init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
    }.generateKey()
  }
  private fun encrypt(text: String): String {
    val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
    return Base64.encodeToString(c.iv + c.doFinal(text.toByteArray()), Base64.NO_WRAP)
  }
  private fun decrypt(text: String): String {
    val b = Base64.decode(text, Base64.NO_WRAP)
    val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
    return String(c.doFinal(b, 12, b.size - 12))
  }

  private companion object { const val ALIAS = "accounts" }
}
