package org.foxgirls.tenko.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Song
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute
@Serializable data class LibraryRoute(val tab: String = "ALBUMS")
@Serializable data object PlaylistsRoute
@Serializable data object SearchRoute
/** [tag] names the row the cover came from, so that it can fly from there. */
@Serializable data class AlbumRoute(val id: String, val tag: String = "")
@Serializable data class ArtistRoute(val id: String, val tag: String = "")
@Serializable data class PlaylistRoute(val id: String, val tag: String = "")
@Serializable data class SmartRoute(val id: String)
@Serializable data class RulesRoute(val id: String? = null)
@Serializable data class GenreRoute(val name: String)
@Serializable data class CollectionRoute(val row: String, val mix: String = "")
@Serializable data object RadioRoute
@Serializable data object EqRoute
@Serializable data class SettingsRoute(val page: String = "")

/** Where a menu was opened, for what can only be done there. */
sealed interface From {
  data class List(val id: String, val index: Int) : From
  data class Queue(val key: String) : From
  /** The full player, whose menu also holds the tools for playing */
  data object Player : From
}
data class Menu(val songs: List<Song>, val from: From? = null)

/** What lies over all screens. */
object Ui {
  var menu by mutableStateOf<Menu?>(null)
  var adding by mutableStateOf<List<Song>?>(null)
  var info by mutableStateOf<Song?>(null)
  var sleep by mutableStateOf(false)
  var speed by mutableStateOf(false)
  var libraries by mutableStateOf(false)
  var devices by mutableStateOf(false)
  /** Opens or closes the full player */
  var player by mutableStateOf(false)
  var full by mutableStateOf(false)
  /** The queue over the full player */
  var queue by mutableStateOf(false)
  /** The cover that is looked at in its full size */
  var cover by mutableStateOf<String?>(null)
}

data class Current(val id: String?, val playing: Boolean)
val LocalCurrent = compositionLocalOf { Current(null, false) }
val LocalNav = staticCompositionLocalOf<NavHostController> { error("no nav") }
/** Room that the tab bar and the small player take at the foot of every screen. */
val LocalChrome = compositionLocalOf { 0.dp }

@OptIn(ExperimentalSharedTransitionApi::class) private val LocalShared = staticCompositionLocalOf<SharedTransitionScope?> { null }
private val LocalScreen = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** A cover that flies from a list to the screen of its album and back. The one on the [page] lies on top and fades, so that an obi in the list comes and goes softly. */
@OptIn(ExperimentalSharedTransitionApi::class)
fun Modifier.flying(key: String, page: Boolean = false) = composed {
  val shared = LocalShared.current ?: return@composed this
  val screen = LocalScreen.current ?: return@composed this
  if (key.startsWith(":")) return@composed this
  with(shared) {
    this@composed.sharedBounds(
      rememberSharedContentState(key), screen, if (page) fadeIn(tween(TURN)) else androidx.compose.animation.EnterTransition.None, if (page) fadeOut(tween(TURN)) else androidx.compose.animation.ExitTransition.None,
      boundsTransform = { _, _ -> tween(TURN) }, zIndexInOverlay = if (page) 1f else 0f,
    )
  }
}

/** How long turning to another page takes, in ms */
private const val TURN = 320

private var opened: Pair<Any, Long>? = null
/** A double tap opens a page once. An album can still lead to another album, which single top would replace. */
fun NavHostController.open(route: Any) {
  val now = android.os.SystemClock.uptimeMillis()
  if (opened?.let { it.first == route && now - it.second < 500 } == true) return
  opened = route to now
  navigate(route)
}

private data class Tab(val label: String, val icon: Int, val route: Any)
private val TABS = listOf(Tab("Home", I.home, HomeRoute), Tab("Library", I.library, LibraryRoute()), Tab("Playlists", I.playlist, PlaylistsRoute), Tab("Search", I.search, SearchRoute))
val TAB_HEIGHT = 58.dp
val RAIL_WIDTH = 80.dp
/** On its side the screen is low, so the tabs stand at the left. */
@Composable fun isWide() = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
/** What cameras and buttons take at the left and the right. */
@Composable fun edges(): Pair<Dp, Dp> = WindowInsets.navigationBars.union(WindowInsets.displayCutout).asPaddingValues().let { it.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) to it.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) }
val MINI_HEIGHT = 62.dp

@Composable
fun Root() {
  val s by settings()
  Theme(s.look, s.accent) {
    val session by Repo.session.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().background(c.background)) {
      androidx.compose.animation.Crossfade(session?.server?.id, animationSpec = tween(350), label = "session") { id -> if (id == null) Login() else key(id) { Arrive { Shell() } } }
      CoverView()
      Notes(Modifier.align(Alignment.BottomCenter))
      VolumeKeys()
      VolumeNote(Modifier.align(Alignment.TopCenter))
    }
  }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Shell() {
  val nav = rememberNavController()
  val p by player()
  val current = remember(p.song?.id, p.playing) { Current(p.song?.id, p.playing) }
  val foot = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
  // The tab stays lit on the pages that were opened from it, also when the phone is turned.
  val lit = androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
  val wide = isWide()
  val (edgeLeft, edgeRight) = edges()
  val rail = if (wide) RAIL_WIDTH + edgeLeft else 0.dp
  val invite = invited()
  val chrome = foot + (if (wide) 0.dp else TAB_HEIGHT) + (if (p.song != null) MINI_HEIGHT + 8.dp else 0.dp) + if (invite != null) INVITE_HEIGHT + 8.dp else 0.dp
  CompositionLocalProvider(LocalNav provides nav, LocalCurrent provides current, LocalChrome provides chrome) {
    // What lies behind the open player is not there for a screen reader either.
    SharedTransitionLayout((if (Ui.player) Modifier.clearAndSetSemantics {} else Modifier).padding(start = rail, end = if (wide) edgeRight else 0.dp)) {
      CompositionLocalProvider(LocalShared provides this) {
        val uncover = slideInHorizontally(tween(TURN)) { -it / 4 } + fadeIn(tween(TURN), 0.45f)
        val slideOff = slideOutHorizontally(tween(TURN)) { it }
        fun tab(e: NavBackStackEntry) = TABS.any { t -> e.destination.hasRoute(t.route::class) }
        NavHost(
          nav, HomeRoute, Modifier.fillMaxSize(),
          // A page lies on the one it came from. It slides in over it and off again, and both stay solid, so that they never show through each other.
          enterTransition = { if (tab(targetState)) fadeIn(tween(180, 60)) else slideInHorizontally(tween(TURN)) { it } },
          exitTransition = { if (tab(targetState)) fadeOut(tween(90)) else slideOutHorizontally(tween(TURN)) { -it / 4 } + fadeOut(tween(TURN), 0.45f) },
          popEnterTransition = { if (tab(initialState)) fadeIn(tween(180, 60)) else uncover },
          popExitTransition = { if (tab(initialState)) fadeOut(tween(90)) else slideOff },
          // The same under the finger; without these the page would shrink into a loose card.
          predictivePopEnterTransition = { _ -> if (tab(initialState)) fadeIn(tween(TURN)) else uncover },
          predictivePopExitTransition = { _ -> if (tab(initialState)) fadeOut(tween(TURN)) else slideOff },
        ) {
          screen<HomeRoute> { Home() }
          screen<LibraryRoute> { LibraryScreen(it.toRoute<LibraryRoute>().tab) }
          screen<PlaylistsRoute> { PlaylistsScreen() }
          screen<SearchRoute> { SearchScreen() }
          screen<AlbumRoute> { e -> e.toRoute<AlbumRoute>().let { AlbumScreen(it.id, it.tag) } }
          screen<ArtistRoute> { e -> e.toRoute<ArtistRoute>().let { ArtistScreen(it.id, it.tag) } }
          screen<PlaylistRoute> { e -> e.toRoute<PlaylistRoute>().let { PlaylistScreen(it.id, it.tag) } }
          screen<SmartRoute> { SmartScreen(it.toRoute<SmartRoute>().id) }
          screen<RulesRoute> { RulesScreen(it.toRoute<RulesRoute>().id) }
          screen<GenreRoute> { GenreScreen(it.toRoute<GenreRoute>().name) }
          screen<CollectionRoute> { e -> e.toRoute<CollectionRoute>().let { CollectionScreen(org.foxgirls.tenko.data.HomeRow.valueOf(it.row), it.mix) } }
          screen<RadioRoute> { RadioScreen() }
          screen<EqRoute> { EqScreen() }
          screen<SettingsRoute> { SettingsScreen(it.toRoute<SettingsRoute>().page) }
        }
      }
    }
    Player(foot, rail) { Box(if (Ui.player) Modifier.clearAndSetSemantics {} else Modifier) { TabBar(nav, foot, if (wide) edgeLeft else null, lit) } }
    if (invite != null && !Ui.player) Box(Modifier.fillMaxSize().padding(start = rail, bottom = foot + (if (wide) 0.dp else TAB_HEIGHT) + (if (p.song != null) MINI_HEIGHT + 16.dp else 8.dp)), Alignment.BottomCenter) { InviteCard(invite) }
    Sheets()
  }
}

private inline fun <reified R : Any> NavGraphBuilder.screen(noinline content: @Composable (NavBackStackEntry) -> Unit) = composable<R> { e ->
  val scope: AnimatedContentScope = this
  CompositionLocalProvider(LocalScreen provides scope) { Box(Modifier.fillMaxSize().background(c.background)) { content(e) } }
}

@Composable
private fun TabBar(nav: NavHostController, foot: Dp, side: Dp?, lit: MutableIntState) {
  val entry by nav.currentBackStackEntryAsState()
  var here by lit
  LaunchedEffect(entry) { TABS.indexOfFirst { t -> entry?.destination?.hasRoute(t.route::class) == true }.let { if (it >= 0) here = it } }
  @Composable fun Tabs(each: Modifier) = TABS.forEachIndexed { i, t ->
      val on = i == here
      val lit by animateFloatAsState(if (on) 1f else 0f, tween(180), label = "tab")
      val ink = androidx.compose.ui.graphics.lerp(c.soft, c.foreground, lit)
      Column(each.press(scale = 0.92f, role = Role.Tab) {
        // A second tap leads back to the top of the tab.
        here = i
        if (on && nav.popBackStack(t.route, false)) Unit
        else if (!on || entry?.destination?.hasRoute(t.route::class) != true) nav.navigate(t.route) { popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true }
      }.semantics { selected = on }, Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Ico(t.icon, size = 22.dp, color = ink)
        Text(t.label, style = T.tiny.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium), color = ink)
      }
  }
  if (side != null) Column(Modifier.fillMaxHeight().background(c.background).padding(start = side).width(RAIL_WIDTH), Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) { Tabs(Modifier.fillMaxWidth().height(66.dp)) }
  else Row(Modifier.fillMaxWidth().background(c.background).padding(bottom = foot).height(TAB_HEIGHT)) { Tabs(Modifier.weight(1f).fillMaxHeight()) }
}

/** Short notes above the player, one at a time. */
@Composable
private fun Notes(modifier: Modifier) {
  var text by remember { mutableStateOf("") }
  var shown by remember { mutableStateOf(false) }
  var n by remember { mutableIntStateOf(0) }
  LaunchedEffect(Unit) { Repo.messages.collect { text = it; n++ } }
  LaunchedEffect(n) { if (n > 0) { shown = true; delay(2600L + text.length * 25); shown = false } }
  AnimatedVisibility(shown, modifier.navigationBarsPadding().imePadding().padding(bottom = (if (isWide()) 0.dp else TAB_HEIGHT) + MINI_HEIGHT + 20.dp, start = 20.dp, end = 20.dp), slideInVertically(settle()) { it } + fadeIn(), slideOutVertically(tween(180)) { it / 2 } + fadeOut(tween(160))) {
    Box(Modifier.background(c.foreground, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 11.dp).semantics { liveRegion = LiveRegionMode.Polite }) { Text(text, color = c.background, style = T.strong) }
  }
}
