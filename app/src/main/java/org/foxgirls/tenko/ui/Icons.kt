package org.foxgirls.tenko.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R.drawable as L

/** Lucide, by what they stand for here. */
object I {
  val home = L.lucide_ic_house
  val library = L.lucide_ic_library
  val playlist = L.lucide_ic_list_music
  val search = L.lucide_ic_search
  val settings = L.lucide_ic_settings
  val back = L.lucide_ic_arrow_left
  val down = L.lucide_ic_chevron_down
  val right = L.lucide_ic_chevron_right
  val more = L.lucide_ic_ellipsis_vertical
  val close = L.lucide_ic_x
  val check = L.lucide_ic_check
  val add = L.lucide_ic_plus
  val heart = L.lucide_ic_heart
  val play = L.lucide_ic_play
  val shuffle = L.lucide_ic_shuffle
  val repeat = L.lucide_ic_repeat
  val repeatOne = L.lucide_ic_repeat_1
  val queue = L.lucide_ic_list_video
  val queueNext = L.lucide_ic_list_start
  val queueLast = L.lucide_ic_list_end
  val lyrics = L.lucide_ic_mic_vocal
  val full = L.lucide_ic_maximize
  val unfull = L.lucide_ic_minimize
  val eq = L.lucide_ic_sliders_vertical
  val moon = L.lucide_ic_moon
  val cast = L.lucide_ic_cast
  val volume = L.lucide_ic_volume_2
  val muted = L.lucide_ic_volume_x
  val devices = L.lucide_ic_monitor_speaker
  val download = L.lucide_ic_download
  val downloaded = L.lucide_ic_circle_check
  val failed = L.lucide_ic_circle_alert
  val delete = L.lucide_ic_trash_2
  val edit = L.lucide_ic_pencil
  val share = L.lucide_ic_share_2
  val info = L.lucide_ic_info
  val star = L.lucide_ic_star
  val radio = L.lucide_ic_radio
  val mix = L.lucide_ic_sparkles
  val disc = L.lucide_ic_disc_3
  val person = L.lucide_ic_user_round
  val sort = L.lucide_ic_arrow_up_down
  val grid = L.lucide_ic_layout_grid
  val list = L.lucide_ic_list
  val grip = L.lucide_ic_grip_vertical
  val offline = L.lucide_ic_cloud_off
  val sync = L.lucide_ic_refresh_cw
  val rules = L.lucide_ic_list_filter
  val server = L.lucide_ic_server
  val sound = L.lucide_ic_audio_lines
  val look = L.lucide_ic_palette
  val storage = L.lucide_ic_hard_drive
  val playback = L.lucide_ic_circle_play
  val speed = L.lucide_ic_gauge
  val restore = L.lucide_ic_history
  val headphones = L.lucide_ic_headphones
  val fresh = L.lucide_ic_disc_album
  val file = L.lucide_ic_file_input
}

/** Solid shapes for what is pressed most. */
object Solid {
  private fun of(name: String, vararg paths: String, stroke: Boolean = true) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
    val ink = SolidColor(Color.Black)
    for (p in paths) addPath(addPathNodes(p), fill = ink, stroke = if (stroke) ink else null, strokeLineWidth = 2f, strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round, strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round)
  }.build()
  val heart by lazy { of("heart", "M2 9.5a5.5 5.5 0 0 1 9.591 -3.676a0.56 0.56 0 0 0 0.818 0A5.49 5.49 0 0 1 22 9.5c0 2.29 -1.5 4 -3 5.5l-5.492 5.313a2 2 0 0 1 -3 0.019L5 15c-1.5 -1.5 -3 -3.2 -3 -5.5") }
  val next by lazy { of("next", "M5 5L15 12L5 19Z", "M19 5V19") }
  val previous by lazy { of("previous", "M19 5L9 12L19 19Z", "M5 5V19") }
  val star by lazy { of("star", "M12 2.6L14.9 8.6L21.5 9.5L16.7 14.1L17.9 20.7L12 17.5L6.1 20.7L7.3 14.1L2.5 9.5L9.1 8.6Z") }
}
