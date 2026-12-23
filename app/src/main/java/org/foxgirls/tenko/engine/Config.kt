package org.foxgirls.tenko.engine

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.foxgirls.tenko.data.Quality
import org.foxgirls.tenko.data.Repo
import java.io.File
import java.util.concurrent.Executors

/** What the player derives from the settings. */
object Config {
  val context get() = Repo.context
  val settings get() = Repo.settings
  val io = Executors.newFixedThreadPool(4)

  fun onMeteredNetwork(): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
  }

  fun streamQuality(): Quality = if (onMeteredNetwork()) settings.mobile else settings.wifi

  /** The signal path for the given output, for example "bluetooth:WH-1000XM5". */
  fun dsp(output: String): DspConfig {
    val s = settings
    val profile = s.profile(output)
    return DspConfig(
      eqEnabled = s.eqOn,
      preampDb = profile.preamp,
      bands = profile.bands.filter { it.on }.map { it.forPlayer() },
      balance = s.fx.balance.toDouble(),
      mono = s.fx.mono,
      width = s.fx.width.toDouble(),
      crossfeed = s.fx.crossfeed.toDouble(),
      boostDb = s.fx.boost.toDouble(),
      limiter = s.fx.limiter,
    )
  }

  fun file(name: String) = File(context.filesDir, name)

  /** Written beside the old file first, so that a crash never leaves half of one. */
  fun write(name: String, text: String) {
    val tmp = file("$name.tmp")
    tmp.writeText(text)
    tmp.renameTo(file(name))
  }
}
