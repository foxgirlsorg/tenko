package org.foxgirls.tenko

import android.app.Application
import org.foxgirls.tenko.data.Repo

class App : Application() {
  override fun onCreate() {
    super.onCreate()
    Repo.init(this)
  }
}
