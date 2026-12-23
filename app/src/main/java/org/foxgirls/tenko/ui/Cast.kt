package org.foxgirls.tenko.ui

import android.content.Context
import android.view.ContextThemeWrapper
import androidx.mediarouter.app.MediaRouteChooserDialog
import androidx.mediarouter.app.MediaRouteControllerDialog
import org.foxgirls.tenko.R
import org.foxgirls.tenko.data.Repo
import com.google.android.gms.cast.framework.CastContext

/** The system's own list of devices, since it also asks for what it needs. */
fun castDialog(context: Context, casting: Boolean) {
  try {
    val selector = CastContext.getSharedInstance(context).mergedSelector!!
    val themed = ContextThemeWrapper(context, R.style.CastDialog)
    if (casting) MediaRouteControllerDialog(themed).show() else MediaRouteChooserDialog(themed).apply { routeSelector = selector }.show()
  } catch (e: Throwable) {
    Repo.say("Casting needs Google Play services on this phone.")
  }
}
