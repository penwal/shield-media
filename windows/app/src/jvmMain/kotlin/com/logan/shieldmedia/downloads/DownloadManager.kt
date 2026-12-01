package com.logan.shieldmedia.downloads

import com.logan.shieldmedia.platform.AppDirs
import com.logan.shieldmedia.platform.Log
import com.logan.shieldmedia.plex.ActiveServer
import com.logan.shieldmedia.plex.PlexItem
import com.logan.shieldmedia.plex.PlexLibrary
import com.logan.shieldmedia.plex.PlexMarker
import com.logan.shieldmedia.plex.PlexSession
import com.logan.shieldmedia.plex.PlexState
import com.logan.shieldmedia.plex.ui.PlexEnv
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

@Serializable
enum class DownloadState { Queued, Downloading, Paused, Done, Failed }

/** A movie or episode saved for offline viewing: what's needed to list it and play it with no server. */
@Serializable
data class Download(
    val id: String,
    val serverId: String,
    val ratingKey: String,
    val type: String,
    val title: String,
    val showTitle: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val year: Int? = null,
    val durationMs: Long = 0,
    val markers: List<PlexMarker> = emptyList(),
    val partKey: String,
    val fileName: String,
    val totalBytes: Long = 0,
    val downloadedBytes: Long = 0,
    val state: DownloadState = DownloadState.Queued,
    val error: String? = null,
    /** Where playback got to, saved locally so resume works offline. */
    val positionMs: Long = 0,
    val addedAt: Long = System.currentTimeMillis(),
) {
    val progress: Float get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f

    /** "Movie" or "Show · S1 · E2 · Episode". */
    val label: String
        get() = if (type == "episode") {
            listOfNotNull(showTitle, season?.let { "S$it" }, episode?.let { "E$it" }, title).joinToString("  ·  ")
        } else {
            title
        }
}

/**
 * Saves original files from Plex for offline viewing, one at a time, into Videos\Plex Reforged.
 * An interrupted download picks up where it stopped (HTTP range). The list lives in a small JSON
 * file next to the app's other data, so the Downloads screen works with no server at all.
 */
class DownloadManager(okHttp: OkHttpClient, private val session: PlexSession, private val library: PlexLibrary) {
    val folder: File = File(System.getProperty("user.home"), "Videos/Plex Reforged").apply { mkdirs() }
    private val posters = File(AppDirs.data, "downloads").apply { mkdirs() }
    private val indexFile = File(AppDirs.data, "downloads.json")
    // Big files over slow links: give reads plenty of time.
    private val client = okHttp.newBuilder().readTimeout(2, TimeUnit.MINUTES).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _downloads = MutableStateFlow(loadIndex())
    val downloads: StateFlow<List<Download>> = _downloads.asStateFlow()

    private var worker: Job? = null
    @Volatile private var activeCall: Call? = null
    @Volatile private var activeId: String? = null
    private var lastSaved = 0L

    init {
        // Downloads that were running when the app closed carry on next time.
        _downloads.value = _downloads.value.map { if (it.state == DownloadState.Downloading) it.copy(state = DownloadState.Queued) else it }
        scope.launch { session.state.collect { if (it is PlexState.Ready) kick() } }
    }

    fun file(d: Download) = File(folder, d.fileName)

    fun poster(d: Download) = File(posters, "${d.id.replace(Regex("[^A-Za-z0-9]"), "_")}.jpg")

    fun find(id: String): Download? = _downloads.value.firstOrNull { it.id == id }

    fun find(serverId: String, ratingKey: String): Download? = find("$serverId:$ratingKey")

    /** Queues [item] (a movie or an episode). Fails when it has no file or there isn't room for it. */
    suspend fun add(env: PlexEnv, item: PlexItem): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (find(env.server.id, item.ratingKey) != null) return@runCatching
            // The full item, for its file and intro/credits markers.
            val full = env.library.item(env.server, item.ratingKey) ?: error("This item is no longer on the server.")
            val part = full.media.firstOrNull()?.parts?.firstOrNull() ?: error("Plex has no file for this item.")
            val size = part.size ?: 0L
            if (size > 0 && folder.usableSpace < size + 1_000_000_000L) {
                error("Not enough free space in ${folder.path} for this download.")
            }
            val d = Download(
                id = "${env.server.id}:${full.ratingKey}",
                serverId = env.server.id,
                ratingKey = full.ratingKey,
                type = full.type,
                title = full.title,
                showTitle = full.grandparentTitle,
                season = full.parentIndex,
                episode = full.index,
                year = full.year,
                durationMs = full.duration ?: part.duration ?: 0,
                markers = full.markers,
                partKey = part.key,
                fileName = uniqueFileName(full, part.file ?: part.key, part.container),
                totalBytes = size,
                positionMs = full.viewOffset ?: 0,
            )
            env.posterLarge(full)?.let { url -> runCatching { savePoster(url, poster(d)) } }
            insert(d)
            kick()
        }
    }

    fun pause(id: String) {
        update(id) { if (it.state == DownloadState.Queued || it.state == DownloadState.Downloading) it.copy(state = DownloadState.Paused) else it }
        if (activeId == id) stopActive()
    }

    fun resume(id: String) {
        update(id) { if (it.state == DownloadState.Paused || it.state == DownloadState.Failed) it.copy(state = DownloadState.Queued, error = null) else it }
        kick()
    }

    /** Stops it if it's running and deletes the file. */
    fun remove(id: String) {
        val d = find(id) ?: return
        if (activeId == id) stopActive()
        _downloads.value = _downloads.value.filterNot { it.id == id }
        saveIndex()
        scope.launch {
            // The transfer lets go of the file once it notices it was stopped.
            var waited = 0
            while (activeId == id && waited++ < 20) delay(100)
            file(d).delete()
            File(file(d).path + ".part").delete()
            poster(d).delete()
        }
    }

    /** Remembers where playback got to (written to disk now and then, not on every call). */
    fun savePosition(id: String, positionMs: Long) = update(id, persist = false) { it.copy(positionMs = positionMs) }

    private fun stopActive() {
        activeCall?.cancel()
        worker?.cancel()
        worker = null
        scope.launch { kick() }
    }

    /** Runs queued downloads one at a time, for the server that's connected now. */
    @Synchronized
    private fun kick() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            while (true) {
                val server = (session.state.value as? PlexState.Ready)?.server ?: break
                val next = _downloads.value.firstOrNull { it.state == DownloadState.Queued && it.serverId == server.id } ?: break
                transfer(next, server)
            }
        }
    }

    private suspend fun transfer(d: Download, server: ActiveServer) {
        val target = file(d)
        val partial = File(target.path + ".part")
        var done = if (partial.exists()) partial.length() else 0L
        activeId = d.id
        update(d.id) { it.copy(state = DownloadState.Downloading, error = null, downloadedBytes = done) }
        try {
            val request = Request.Builder()
                .url(library.downloadUrl(server, d.partKey))
                .apply { if (done > 0) header("Range", "bytes=$done-") }
                .build()
            val call = client.newCall(request).also { activeCall = it }
            call.execute().use { response ->
                when {
                    response.code == 401 || response.code == 403 -> throw IOException("This server doesn't allow downloads for your account.")
                    !response.isSuccessful -> throw IOException("The server answered HTTP ${response.code}.")
                }
                // The server ignored the range: start the file over.
                if (done > 0 && response.code != 206) done = 0
                val length = response.body.contentLength()
                val total = if (length > 0) done + length else d.totalBytes
                update(d.id) { it.copy(totalBytes = total) }
                FileOutputStream(partial, done > 0).use { out ->
                    response.body.byteStream().use { input ->
                        val buffer = ByteArray(256 * 1024)
                        var lastUpdate = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - lastUpdate > 500) {
                                lastUpdate = now
                                val soFar = done
                                update(d.id, persist = false) { it.copy(downloadedBytes = soFar) }
                            }
                        }
                    }
                }
                if (total > 0 && done < total) throw IOException("The download was cut off.")
                target.delete()
                if (!partial.renameTo(target)) throw IOException("Couldn't finish saving ${target.name}.")
                val finished = done
                update(d.id) { it.copy(state = DownloadState.Done, downloadedBytes = finished, totalBytes = maxOf(total, finished)) }
            }
        } catch (e: Throwable) {
            val soFar = done
            // Paused or deleted on purpose: that's not a failure.
            val stopped = find(d.id)?.state != DownloadState.Downloading
            if (stopped) {
                update(d.id) { it.copy(downloadedBytes = soFar) }
            } else {
                Log.w("Downloads", "Download failed: ${d.label}", e)
                update(d.id) { it.copy(state = DownloadState.Failed, error = e.message ?: "Download failed", downloadedBytes = soFar) }
            }
            if (e is CancellationException) throw e
        } finally {
            activeCall = null
            activeId = null
        }
    }

    private fun savePoster(url: String, file: File) {
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (r.isSuccessful) file.writeBytes(r.body.bytes())
        }
    }

    /** "Title (2018).mkv" or "Show - S01E02 - Title.mkv", made unique within the folder. */
    private fun uniqueFileName(item: PlexItem, sourcePath: String, container: String?): String {
        val ext = sourcePath.substringAfterLast('.', "").takeIf { it.length in 2..5 } ?: container ?: "mkv"
        val base = if (item.type == "episode") {
            "${item.grandparentTitle ?: "Episode"} - S%02dE%02d - ${item.title}".format(item.parentIndex ?: 0, item.index ?: 0)
        } else {
            listOfNotNull(item.title, item.year?.let { "($it)" }).joinToString(" ")
        }.replace(Regex("""[\\/:*?"<>|]"""), "").trim().take(150)
        val taken = _downloads.value.map { it.fileName.lowercase() }.toSet()
        var name = "$base.$ext"
        var n = 2
        while (name.lowercase() in taken || File(folder, name).exists()) name = "$base ($n).$ext".also { n++ }
        return name
    }

    @Synchronized
    private fun insert(d: Download) {
        _downloads.value = _downloads.value.filterNot { it.id == d.id } + d
        saveIndex()
    }

    /** Changes a download in the list (a deleted one stays deleted). */
    @Synchronized
    private fun update(id: String, persist: Boolean = true, change: (Download) -> Download) {
        if (_downloads.value.none { it.id == id }) return
        _downloads.value = _downloads.value.map { if (it.id == id) change(it) else it }
        if (persist || System.currentTimeMillis() - lastSaved > 5_000) saveIndex()
    }

    @Synchronized
    private fun saveIndex() {
        lastSaved = System.currentTimeMillis()
        runCatching {
            val tmp = File(indexFile.path + ".tmp")
            tmp.writeText(json.encodeToString(ListSerializer(Download.serializer()), _downloads.value))
            if (!tmp.renameTo(indexFile)) {
                indexFile.delete()
                tmp.renameTo(indexFile)
            }
        }.onFailure { Log.w("Downloads", "Couldn't save the downloads list", it) }
    }

    private fun loadIndex(): List<Download> = runCatching {
        if (indexFile.exists()) json.decodeFromString(ListSerializer(Download.serializer()), indexFile.readText()) else emptyList()
    }.getOrElse {
        Log.w("Downloads", "Couldn't read the downloads list", it)
        emptyList()
    }
}
