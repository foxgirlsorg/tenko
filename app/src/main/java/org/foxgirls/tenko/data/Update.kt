package org.foxgirls.tenko.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import org.foxgirls.tenko.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A published version of the app that is newer than this one. [notes] says what is new, one line for each change. */
data class Release(val version: String, val apk: String, val notes: List<String> = emptyList())

/** The changes in the text of a release. What is indented under them only explains them further. */
fun notesIn(text: String): List<String> = text.lines().filter { it.startsWith("- ") || it.startsWith("* ") }.map { it.drop(2).trim() }.filter { it.isNotEmpty() }

/** Whether "v1.2.0" is newer than "1.1.9". */
fun newer(tag: String, than: String): Boolean {
  fun parts(v: String) = v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
  val a = parts(tag)
  val b = parts(than)
  for (i in 0 until maxOf(a.size, b.size)) {
    val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
    if (d != 0) return d > 0
  }
  return false
}

/** The update in GitHub's answer for the latest release: a signed APK for this processor, or for all. */
fun releaseIn(answer: JsonObject, current: String, abi: String): Release? {
  val tag = answer["tag_name"]?.jsonPrimitive?.content ?: return null
  if (!newer(tag, current)) return null
  val files = (answer["assets"] as? JsonArray).orEmpty().map { it.jsonObject }.mapNotNull { a ->
    val name = a["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
    val url = a["browser_download_url"]?.jsonPrimitive?.content ?: return@mapNotNull null
    if (name.endsWith(".apk") && "unsigned" !in name && "-dev" !in name && url.startsWith("https://")) name to url else null
  }
  val other = listOf("arm64-v8a", "arm64", "armeabi", "x86").filter { it !in abi }
  val file = files.find { abi in it.first || abi.substringBefore('-') in it.first } ?: files.find { f -> other.none { it in f.first } } ?: return null
  return Release(tag.removePrefix("v"), file.second, notesIn(answer["body"]?.jsonPrimitive?.contentOrNull.orEmpty()))
}

enum class UpdateStep { IDLE, CHECKING, CURRENT, NONE, FOUND, LOADING, FAILED }
data class UpdateState(val step: UpdateStep = UpdateStep.IDLE, val release: Release? = null)

/** Newer versions of Tenko from its GitHub releases. Android only installs one that is signed like this one. */
object Update {
  private const val TOLD = "updateTold"
  private const val LATEST = "https://api.github.com/repos/foxgirlsorg/tenko/releases/latest"
  private val mutable = MutableStateFlow(UpdateState())
  val state: StateFlow<UpdateState> = mutable.asStateFlow()
  private val mutableOffer = MutableStateFlow<Release?>(null)
  /** What the popup is about. Every version gets one, and after that only a short note. */
  val offer: StateFlow<Release?> = mutableOffer.asStateFlow()

  /** The popup was closed, whatever was chosen. */
  fun told() {
    mutableOffer.value?.let { Repo.prefs.setStrings(TOLD, setOf(it.version)) }
    mutableOffer.value = null
  }

  private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = 10000
    readTimeout = 30000
    setRequestProperty("User-Agent", "Tenko")
  }

  /** Once a day, and quietly unless there is something. */
  fun daily() {
    val now = System.currentTimeMillis()
    if (!Repo.settings.updates || now - Repo.prefs.number("updateAsked") < 86_400_000) return
    Repo.prefs.setNumber("updateAsked", now)
    check(quiet = true)
  }

  fun check(quiet: Boolean = false) {
    if (state.value.step == UpdateStep.CHECKING || state.value.step == UpdateStep.LOADING) return
    mutable.value = UpdateState(UpdateStep.CHECKING)
    Repo.scope.launch {
      mutable.value = try {
        val c = open(LATEST)
        // No release yet, or a repository that is not public, answers with 404.
        val release = if (c.responseCode == 404) null
          else releaseIn(json.parseToJsonElement(c.inputStream.bufferedReader().use { it.readText() }).jsonObject, BuildConfig.VERSION_NAME, Build.SUPPORTED_ABIS[0])
        if (release != null && quiet) {
          if (release.version in Repo.prefs.strings(TOLD)) Repo.say("Tenko ${release.version} is out. Get it in the settings.") else mutableOffer.value = release
        }
        if (release != null) UpdateState(UpdateStep.FOUND, release) else UpdateState(if (c.responseCode == 404) UpdateStep.NONE else UpdateStep.CURRENT)
      } catch (e: Exception) {
        // Without an answer, the next start asks again.
        if (quiet) Repo.prefs.setNumber("updateAsked", null)
        UpdateState(if (quiet) UpdateStep.IDLE else UpdateStep.FAILED)
      }
    }
  }

  /** Downloads the found version and hands it to Android, which asks before installing. */
  fun install() {
    val release = state.value.release ?: return
    if (state.value.step == UpdateStep.LOADING) return
    mutable.value = UpdateState(UpdateStep.LOADING, release)
    Repo.scope.launch {
      try {
        val context = Repo.context
        val file = File(context.cacheDir, "update.apk")
        open(release.apk).inputStream.use { from -> file.outputStream().use { from.copyTo(it) } }
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
          session.openWrite("tenko.apk", 0, file.length()).use { to -> file.inputStream().use { it.copyTo(to) }; session.fsync(to) }
          val done = PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
          session.commit(done.intentSender)
        }
        file.delete()
        mutable.value = UpdateState(UpdateStep.FOUND, release)
      } catch (e: Exception) {
        mutable.value = UpdateState(UpdateStep.FOUND, release)
        Repo.say("The update could not be downloaded.")
      }
    }
  }
}

/** Android's answers to an install. */
class UpdateReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
      PackageInstaller.STATUS_PENDING_USER_ACTION -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
      PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
      else -> { Repo.init(context); Repo.say("Android did not accept the update.") }
    }
  }
}
