package org.foxgirls.tenko.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.PlatformScheduler
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.palette.graphics.Palette
import org.foxgirls.tenko.R
import org.foxgirls.tenko.data.Library
import org.foxgirls.tenko.data.Quality
import org.foxgirls.tenko.data.Repo
import org.foxgirls.tenko.data.Song
import org.foxgirls.tenko.data.json
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.launch

/** Where the bytes of a song come from: a download, the stream cache, or the server. */
@UnstableApi
object Media {
  private val context get() = Config.context
  private val database by lazy { StandaloneDatabaseProvider(context) }
  val downloadCache by lazy { SimpleCache(File(context.filesDir, "downloads"), NoOpCacheEvictor(), database) }
  val streamCache by lazy { SimpleCache(File(context.cacheDir, "stream"), LeastRecentlyUsedCacheEvictor(maxOf(64, Config.settings.cacheMb) * 1024L * 1024), database) }

  /** Quality chosen per song, kept while it plays: a network change must not splice two encodings together. */
  private val chosen = ConcurrentHashMap<String, Quality>()

  /** Keys ("server:song") of finished downloads. */
  val finished: MutableSet<String> = ConcurrentHashMap.newKeySet()

  fun songUri(id: String): Uri = Uri.Builder().scheme("tenko").authority("song").appendPath(id).build()
  fun keyOf(id: String) = "${Repo.serverId}:$id"
  fun forgetQualityExcept(ids: Set<String>) { chosen.keys.retainAll(ids) }

  fun quality(id: String) = chosen.getOrPut(id) { Config.streamQuality() }

  /** The user's extra headers belong to their own server only, never to a radio station. */
  private fun http(headers: Map<String, String>) = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(12000).setReadTimeoutMs(30000)
    .setUserAgent("Tenko").setDefaultRequestProperties(headers).createDataSource()

  /** Turns tenko://song/ID into the server's address at the moment it is needed. */
  private class Remote(private val download: Boolean) : DataSource {
    private val listeners = ArrayList<TransferListener>()
    private var source: DataSource? = null
    override fun addTransferListener(l: TransferListener) { listeners.add(l) }
    override fun open(spec: DataSpec): Long {
      val id = spec.uri.lastPathSegment!!
      val q = if (download) Config.settings.download else quality(id)
      val url = Repo.api.url("stream", "id" to id, "format" to q.format, "maxBitRate" to q.bitrate.takeIf { q.format != "raw" })
      val s = http(Repo.api.server.headers).also { source = it }
      listeners.forEach(s::addTransferListener)
      return s.open(spec.buildUpon().setUri(url).build())
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int) = source!!.read(buffer, offset, length)
    override fun getUri(): Uri? = source?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = source?.responseHeaders ?: emptyMap()
    override fun close() { source?.close(); source = null }
  }

  private class Routed : DataSource {
    private val listeners = ArrayList<TransferListener>()
    private var source: DataSource? = null
    override fun addTransferListener(l: TransferListener) { listeners.add(l) }
    override fun open(spec: DataSpec): Long {
      val s: DataSource
      var sp = spec
      if (spec.uri.scheme == "tenko") {
        val id = spec.uri.lastPathSegment!!
        val key = keyOf(id)
        if (key in finished) {
          s = CacheDataSource.Factory().setCache(downloadCache).setCacheWriteDataSinkFactory(null).setUpstreamDataSourceFactory { Remote(true) }.createDataSource()
          sp = spec.buildUpon().setKey(key).build()
        } else {
          s = cached().createDataSource()
          sp = spec.buildUpon().setKey(streamKey(id)).build()
        }
      } else s = DefaultDataSource(context, http(emptyMap()))
      source = s
      listeners.forEach(s::addTransferListener)
      return s.open(sp)
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int) = source!!.read(buffer, offset, length)
    override fun getUri(): Uri? = source?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = source?.responseHeaders ?: emptyMap()
    override fun close() { source?.close(); source = null }
  }

  fun streamKey(id: String) = quality(id).let { "${keyOf(id)}:${it.format}:${it.bitrate}" }
  private fun cached() = CacheDataSource.Factory().setCache(streamCache).setUpstreamDataSourceFactory { Remote(false) }.setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
  val factory = DataSource.Factory { Routed() }

  private val prefetcher = Executors.newSingleThreadExecutor()
  @Volatile private var writer: CacheWriter? = null

  /** Loads the next songs into the cache, one after another. A newer call replaces an older one. */
  fun prefetch(ids: List<String>) {
    writer?.cancel()
    prefetcher.execute {
      for (id in ids) {
        if (keyOf(id) in finished || isCached(id)) continue
        val w = CacheWriter(cached().createDataSource(), DataSpec.Builder().setUri(songUri(id)).setKey(streamKey(id)).build(), null, null)
        writer = w
        try { w.cache() } catch (e: Exception) { return@execute } finally { writer = null }
      }
    }
  }

  fun isCached(id: String): Boolean {
    val key = streamKey(id)
    val length = ContentMetadata.getContentLength(streamCache.getContentMetadata(key))
    return length != C.LENGTH_UNSET.toLong() && streamCache.isCached(key, 0, length)
  }

  fun clearStreamCache() = streamCache.keys.toList().forEach { streamCache.removeResource(it) }

  // Downloads

  private val waiting = LinkedHashMap<String, Library.Row>()
  private val main = android.os.Handler(android.os.Looper.getMainLooper())

  /** Many songs change at once: one write to the library for all of them. */
  private fun note(d: Download, gone: Boolean = false) {
    if (d.request.id.substringBefore(':') != Repo.serverId) return
    if (waiting.isEmpty()) main.postDelayed({
      val rows = waiting.values.toList()
      waiting.clear()
      Repo.scope.launch { runCatching { Repo.library.putDownloads(rows, false); Repo.changed() } }
    }, 400)
    row(d).let { waiting[it.id] = if (gone) it.copy(state = "removed") else it }
  }

  val downloads: DownloadManager by lazy {
    DownloadManager(
      context, androidx.media3.exoplayer.offline.DefaultDownloadIndex(database),
      androidx.media3.exoplayer.offline.DefaultDownloaderFactory(
        CacheDataSource.Factory().setCache(downloadCache).setUpstreamDataSourceFactory { Remote(true) }, Executors.newFixedThreadPool(3),
      ),
    ).apply {
      maxParallelDownloads = 3
      minRetryCount = 4
      requirements = wanted()
      addListener(object : DownloadManager.Listener {
        override fun onDownloadChanged(m: DownloadManager, d: Download, e: Exception?) {
          if (d.state == Download.STATE_COMPLETED) {
            finished.add(d.request.id)
            Config.io.execute { keepCover(d) }
          } else finished.remove(d.request.id)
          note(d)
        }
        override fun onDownloadRemoved(m: DownloadManager, d: Download) {
          finished.remove(d.request.id)
          note(d, true)
        }
      })
    }
  }

  private fun wanted() = Requirements(if (Config.settings.downloadWifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)
  fun applyRequirements() { if (downloads.requirements != wanted()) downloads.requirements = wanted() }

  fun loadFinished() {
    downloads.downloadIndex.getDownloads(Download.STATE_COMPLETED).use { while (it.moveToNext()) finished.add(it.download.request.id) }
  }

  private fun keepCover(d: Download) {
    val cover = runCatching { json.decodeFromString<Song>(String(d.request.data)).coverArt }.getOrNull() ?: return
    runCatching { Covers.file(d.request.id.substringBefore(':'), "s", cover); Covers.file(d.request.id.substringBefore(':'), "l", cover) }
  }

  private fun row(d: Download) = Library.Row(
    d.request.id.substringAfter(':'),
    when (d.state) {
      Download.STATE_COMPLETED -> "done"
      Download.STATE_FAILED -> "failed"
      Download.STATE_DOWNLOADING -> "running"
      Download.STATE_REMOVING -> "removed"
      else -> "queued"
    },
    d.bytesDownloaded, percent(d), d.startTimeMs,
  )
  private fun percent(d: Download) = maxOf(0f, d.percentDownloaded).toInt()

  /** Copies the state of all downloads into the library. Blocking. */
  fun syncDownloads() {
    val rows = ArrayList<Library.Row>()
    downloads.downloadIndex.getDownloads().use { while (it.moveToNext()) if (it.download.request.id.startsWith("${Repo.serverId}:")) rows += row(it.download) }
    Repo.library.putDownloads(rows, true)
    Repo.changed()
  }

  /** Percent of the downloads that run right now, by song. */
  fun progress(): Map<String, Int> = downloads.currentDownloads.filter { it.state == Download.STATE_DOWNLOADING }.associate { it.request.id.substringAfter(':') to percent(it) }

  /** The service is started once; the rest goes straight to the manager it shares. */
  fun download(songs: List<Song>) = songs.forEachIndexed { i, s ->
    val request = DownloadRequest.Builder(keyOf(s.id), songUri(s.id)).setCustomCacheKey(keyOf(s.id)).setData(json.encodeToString(Song.serializer(), s).toByteArray()).build()
    if (i == 0) DownloadService.sendAddDownload(context, Downloader::class.java, request, true) else downloads.addDownload(request)
  }

  fun remove(ids: List<String>) = ids.forEach { downloads.removeDownload(keyOf(it)) }
  fun removeAll() = downloads.removeAllDownloads()
}

@UnstableApi
class Downloader : DownloadService(71, 1000) {
  override fun onCreate() {
    Repo.init(this)
    getSystemService(NotificationManager::class.java)
      .createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.tenko_downloads), NotificationManager.IMPORTANCE_LOW))
    super.onCreate()
  }
  override fun getDownloadManager() = Media.downloads
  override fun getScheduler() = PlatformScheduler(this, 72)
  override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification =
    DownloadNotificationHelper(this, CHANNEL).buildProgressNotification(this, R.drawable.tenko_mark, PlayerService.openApp(this), null, downloads, notMetRequirements)
  companion object { const val CHANNEL = "downloads" }
}

/** Cover art on disk, in a small and a large size, and in its own when it is looked at closely. */
object Covers {
  private val locks = ConcurrentHashMap<String, Any>()
  private val safe = Regex("[A-Za-z0-9_.:-]{1,128}")

  fun uri(cover: String?, size: String = "l"): Uri? = cover?.let {
    Uri.Builder().scheme("content").authority("${Config.context.packageName}.covers").appendPath(Repo.serverId).appendPath(size).appendPath(it).build()
  }

  /** Blocking. Loads the picture when it is not there yet; without a connection the other size will do. */
  fun file(server: String, size: String, cover: String): File {
    if (!safe.matches(server) || !safe.matches(cover) || size !in setOf("s", "l", "o")) throw FileNotFoundException(cover)
    fun at(s: String) = File(File(Config.context.filesDir, "covers/$server/$s").apply { mkdirs() }, cover.replace(':', '_'))
    val f = at(size)
    if (f.length() > 0) return f
    val lock = locks.getOrPut(f.path) { Any() }
    synchronized(lock) {
      if (f.length() > 0) return f
      try {
        if (server != Repo.serverId) throw FileNotFoundException(cover)
        val c = Repo.api.open(Repo.api.url("getCoverArt", "id" to cover, "size" to when (size) { "s" -> 300; "l" -> 1000; else -> null }))
        try {
          if (c.responseCode != 200 || c.contentType?.startsWith("image") != true) throw FileNotFoundException(cover)
          val tmp = File(f.path + ".part")
          c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
          if (!tmp.renameTo(f)) throw FileNotFoundException(cover)
        } catch (e: Exception) { c.disconnect(); throw e } // Otherwise the connection stays open for the next cover.
      } catch (e: Exception) {
        listOf("l", "s").filter { it != size }.map(::at).firstOrNull { it.length() > 0 }?.let { return it }
        throw FileNotFoundException(cover)
      } finally { locks.remove(f.path) }
    }
    return f
  }

  fun bitmap(cover: String?, size: String = "s"): Bitmap? = cover?.let { runCatching { BitmapFactory.decodeFile(file(Repo.serverId, size, it).path) }.getOrNull() }

  private val colors = ConcurrentHashMap<String, Int>()
  /** The one colour that stands for a cover, or null for a grey one. Blocking. */
  fun color(cover: String): Int? {
    colors[cover]?.let { return it.takeIf { c -> c != 0 } }
    val p = Palette.from(bitmap(cover) ?: return null).generate()
    val s = p.vibrantSwatch ?: p.lightVibrantSwatch ?: p.darkVibrantSwatch ?: p.mutedSwatch
    colors[cover] = s?.rgb ?: 0
    return s?.rgb
  }

  fun size(): Long = File(Config.context.filesDir, "covers").walkBottomUp().sumOf { it.length() }
}

/** Hands covers to the app, the notification, the widget and Android Auto. Read only. */
class CoverProvider : ContentProvider() {
  override fun onCreate(): Boolean { Repo.init(context!!); return true }
  override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
    val p = uri.pathSegments
    if (mode != "r" || p.size != 3) throw FileNotFoundException()
    return ParcelFileDescriptor.open(Covers.file(p[0], p[1], p[2]), ParcelFileDescriptor.MODE_READ_ONLY)
  }
  override fun getType(uri: Uri) = "image/*"
  override fun query(u: Uri, a: Array<out String>?, b: String?, c: Array<out String>?, d: String?): Cursor? = null
  override fun insert(uri: Uri, values: ContentValues?): Uri? = null
  override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
  override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
