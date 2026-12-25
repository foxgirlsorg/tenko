package org.foxgirls.tenko.data

import android.content.Context
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.foxgirls.tenko.engine.Media
import java.io.IOException
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The signed-in server with its library. */
class Session(val server: Server, val library: Library) { val api = Api(server) }

data class SyncState(val running: Boolean = false, val at: Progress = Progress(), val offline: Boolean = false, val error: String? = null)

/** What the whole app shares: accounts, the library and settings. Set up once, by whichever part starts first. */
object Repo {
  lateinit var context: Context
    private set
  lateinit var prefs: Prefs
    private set
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val _session = MutableStateFlow<Session?>(null)
  val session: StateFlow<Session?> = _session.asStateFlow()
  private val _servers = MutableStateFlow<List<Server>>(emptyList())
  val servers: StateFlow<List<Server>> = _servers.asStateFlow()
  private val _sync = MutableStateFlow(SyncState())
  val sync: StateFlow<SyncState> = _sync.asStateFlow()
  /** Counts up with every change to the library, so that screens read again. */
  private val _version = MutableStateFlow(0)
  val version: StateFlow<Int> = _version.asStateFlow()

  private val _features = MutableStateFlow(emptySet<String>())
  /** What the server of the current account can do beyond the usual. */
  val features: StateFlow<Set<String>> = _features.asStateFlow()
  private val _blocked = MutableStateFlow(Blocked())
  val blocked: StateFlow<Blocked> = _blocked.asStateFlow()

  val settings get() = prefs.settings.value
  val serverId get() = _session.value?.server?.id ?: "none"
  /** Throws where there is no account, which callers treat like a missing connection. */
  val api get() = _session.value?.api ?: throw IOException("No server")
  val library get() = _session.value?.library ?: throw IOException("No server")

  @Synchronized fun init(c: Context) {
    if (::context.isInitialized) return
    context = c.applicationContext
    prefs = Prefs(context)
    val a = prefs.accounts
    _servers.value = a.servers
    a.servers.find { it.id == a.active }?.let { _session.value = open(it) }
    remembered()
  }

  private fun open(s: Server): Session {
    val file = context.getDatabasePath("library-${s.id}.db").apply { parentFile?.mkdirs() }
    return Session(s, Library(BundledSQLiteDriver(), file.path))
  }

  fun changed() = _version.update { it + 1 }

  /** What was known about this server, so that the buttons are right before it answers, and without a connection. */
  private fun remembered() {
    val s = _session.value
    _features.value = s?.let { prefs.strings("features-${it.server.id}") }.orEmpty()
    _blocked.value = Blocked()
    if (s != null && Feature.BLOCKED in _features.value) scope.launch { runCatching { block(s, prefs.strings("blocked-${s.server.id}")) } }
  }

  /** Asks the server what it can do, and whom it is not to pick. Without an answer the last one holds. */
  fun askServer() {
    val s = _session.value ?: return
    scope.launch {
      runCatching {
        val found = s.api.extensions()
        if (_session.value !== s) return@launch
        prefs.setStrings("features-${s.server.id}", found)
        _features.value = found
        block(s, if (Feature.BLOCKED in found) s.api.blockedArtists() else emptySet())
      }
    }
  }

  /** Takes over the list of blocked artists. Reads the library, so not for the main thread. */
  @Synchronized fun block(s: Session, artists: Set<String>) {
    if (_session.value !== s) return
    prefs.setStrings("blocked-${s.server.id}", artists)
    _blocked.value = Blocked(artists, s.library.songsOf(artists))
    changed()
  }

  private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
  /** Short notes for the user, shown for a moment. */
  val messages: SharedFlow<String> = _messages.asSharedFlow()
  fun say(text: String) { _messages.tryEmit(text) }
  fun say(e: Throwable) = say(if (e is IOException) "The server cannot be reached." else e.message ?: "That did not work.")

  data class SignIn(val url: String, val home: String, val user: String, val password: String, val headers: Map<String, String>)
  /** Throws with a readable message when the server does not accept it. */
  suspend fun signIn(s: SignIn) = withContext(Dispatchers.IO) {
    val urls = listOf(cleanUrl(s.home), cleanUrl(s.url)).filter { it.isNotEmpty() }.distinct()
    if (urls.isEmpty()) throw IllegalArgumentException("Enter the address of your server.")
    if (s.user.isBlank()) throw IllegalArgumentException("Enter your username.")
    val salt = ByteArray(8).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    val name = runCatching { java.net.URI(urls.last()).host }.getOrNull() ?: throw IllegalArgumentException("This address is not complete.")
    // Signing in again to the same account keeps its library and downloads.
    val old = _servers.value.find { it.user == s.user.trim() && it.urls.last() == urls.last() }
    val server = Server(old?.id ?: UUID.randomUUID().toString().take(8), name, urls, s.user.trim(), md5(s.password + salt), salt, s.headers)
    try { Api(server).ping() } catch (e: IOException) { throw IOException("${urls.last()} cannot be reached. Check the address and your connection.") }
    use(server)
  }

  suspend fun use(server: Server?) = withContext(Dispatchers.IO) {
    if (server != null) _servers.update { list -> list.filter { it.id != server.id } + server }
    prefs.accounts = Prefs.Accounts(_servers.value, server?.id)
    _sync.value = SyncState()
    _session.value = server?.let(::open)
    remembered()
    changed()
    askServer()
    if (server != null) refresh(false)
  }

  suspend fun forget(id: String) {
    val active = serverId == id
    _servers.update { list -> list.filter { it.id != id } }
    if (active) {
      withContext(Dispatchers.Main) { Media.removeAll() }
      use(null)
    } else prefs.accounts = Prefs.Accounts(_servers.value, serverId)
    context.deleteDatabase("library-$id.db")
    java.io.File(context.filesDir, "covers/$id").deleteRecursively()
  }

  private var asked = 0L
  /** The app came to the front; [fresh] when it was not there before. */
  fun opened(fresh: Boolean) {
    askServer()
    val now = android.os.SystemClock.elapsedRealtime()
    val due = when (settings.check) { Check.OPEN -> fresh || now - asked > 60_000; Check.START -> fresh; Check.NEVER -> false }
    if (due) { asked = now; refresh(false) }
  }

  /** Shows only these libraries of the server, everywhere in the app. */
  fun show(ids: Collection<String>) { scope.launch { runCatching { library.show(ids) }.onFailure(::say); changed() } }

  /** Brings the library up to date. Without a connection it simply stays as it is. */
  fun refresh(full: Boolean) {
    val s = _session.value ?: return
    if (_sync.value.running) return
    _sync.value = SyncState(running = true)
    scope.launch {
      val end = try {
        s.library.sync(s.api, full) { p -> _sync.update { it.copy(at = p) } }
        org.foxgirls.tenko.engine.Scrobbler.flush()
        // New songs may be by someone who is blocked.
        if (_blocked.value.artists.isNotEmpty()) block(s, _blocked.value.artists)
        SyncState()
      } catch (e: IOException) { SyncState(offline = true) } catch (e: Exception) { SyncState(error = e.message ?: "The library could not be read.") }
      if (_session.value === s) _sync.value = end
      changed()
    }
  }
}
