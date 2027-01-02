package org.foxgirls.tenko

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import org.foxgirls.tenko.data.Look
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Update
import org.foxgirls.tenko.engine.Connect
import org.foxgirls.tenko.engine.Playback
import org.foxgirls.tenko.ui.Root
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

  override fun onCreate(savedInstanceState: Bundle?) {
    installSplashScreen()
    super.onCreate(savedInstanceState)
    bars(Repo.settings.look)
    setContent { Root() }
    lifecycleScope.launch { Repo.prefs.settings.map { it.look }.distinctUntilChanged().collect(::bars) }
    // Asked for when the first song plays, since that is what the notification is for.
    lifecycleScope.launch {
      Playback.state.first { it.wanted }
      if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    fresh = savedInstanceState == null
  }

  private var fresh = false

  override fun onStart() {
    super.onStart()
    Repo.opened(fresh)
    if (fresh) Update.atStart()
    fresh = false
    Playback.connect()
    Connect.visible = true
    Connect.start()
  }

  override fun onStop() {
    super.onStop()
    Connect.visible = false
    if (!isChangingConfigurations) Playback.saveToServer()
  }

  override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
    super.onConfigurationChanged(newConfig)
    // Turning the phone brings back the style of the first call.
    bars(Repo.settings.look)
    window.decorView.post { bars(Repo.settings.look) }
  }

  private fun bars(look: Look) {
    val style = when (look) {
      Look.SYSTEM -> SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
      Look.LIGHT -> SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
      else -> SystemBarStyle.dark(Color.TRANSPARENT)
    }
    enableEdgeToEdge(style, style)
  }
}
