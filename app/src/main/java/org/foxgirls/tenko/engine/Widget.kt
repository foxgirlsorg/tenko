package org.foxgirls.tenko.engine

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.widget.RemoteViews
import androidx.media3.common.util.UnstableApi
import org.foxgirls.tenko.R
import org.foxgirls.tenko.data.Repo

@UnstableApi
class Widget : AppWidgetProvider() {
  override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
    Repo.init(context)
    val done = goAsync()
    Config.io.execute { try { draw(context) } finally { done.finish() } }
  }

  companion object {
    /** Blocking, because of the cover. Shows the saved queue when the player is not running. */
    fun draw(context: Context) {
      val manager = AppWidgetManager.getInstance(context) ?: return
      val ids = manager.getAppWidgetIds(ComponentName(context, Widget::class.java))
      if (ids.isEmpty()) return
      val song = PlayerService.nowPlaying ?: Queue.savedSong()
      val v = RemoteViews(context.packageName, R.layout.tenko_widget)
      v.setTextViewText(R.id.w_title, song?.title ?: context.getString(R.string.tenko_nothing))
      v.setTextViewText(R.id.w_artist, song?.artist.orEmpty())
      v.setImageViewResource(R.id.w_play, if (PlayerService.isPlaying) R.drawable.tenko_ic_pause else R.drawable.tenko_ic_play)
      val cover = Covers.bitmap(song?.coverArt)
      if (cover != null) v.setImageViewBitmap(R.id.w_cover, cover) else v.setImageViewResource(R.id.w_cover, R.drawable.tenko_mark)
      v.setOnClickPendingIntent(R.id.w_root, PlayerService.openApp(context))
      for ((view, action) in listOf(R.id.w_prev to "prev", R.id.w_play to "toggle", R.id.w_next to "next")) {
        val i = Intent(context, WidgetButton::class.java).setAction(action)
        v.setOnClickPendingIntent(view, PendingIntent.getBroadcast(context, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
      }
      manager.updateAppWidget(ids, v)
    }
  }
}

@UnstableApi
class WidgetButton : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val p = PlayerService.instance
    if (p != null) {
      when (intent.action) { "prev" -> p.previous(); "next" -> p.next(); else -> p.toggle() }
      return
    }
    val key = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)
    context.startForegroundService(Intent(Intent.ACTION_MEDIA_BUTTON).setClass(context, PlayerService::class.java).putExtra(Intent.EXTRA_KEY_EVENT, key))
  }
}
