package app.kissa

import android.app.Application
import app.kissa.data.Repo

class App : Application() {
  override fun onCreate() {
    super.onCreate()
    Repo.init(this)
  }
}
