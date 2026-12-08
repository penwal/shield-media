package com.logan.shieldmedia.update

import com.logan.shieldmedia.platform.APP_VERSION
import com.logan.shieldmedia.platform.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Base64
import kotlin.coroutines.coroutineContext
import kotlin.system.exitProcess

private const val LATEST_RELEASE = "https://api.github.com/repos/penwal/shield-media/releases/latest"
private const val MSI_NAME = "PlexReforged-Windows.msi"
/** Every file of the release's app, with fingerprints, and where the changed ones download from. */
private const val FILES_NAME = "PlexReforged-Windows-files.json"
/** In the app's folder: the files quick updates added (the installer doesn't know about them). */
private const val ADDED_LIST = "app/.quick-update-files"

/**
 * A newer version published on GitHub. [size] is what the update downloads: just the changed
 * files when there's a [quick] update, otherwise the whole installer.
 */
data class AppRelease(
    val version: String,
    val whatsNew: List<String>,
    val msiUrl: String,
    val size: Long,
    val quick: QuickUpdate? = null,
)

/** The files that changed since this install, to copy over it (no installer). */
class QuickUpdate(val files: List<QuickFile>, val allPaths: Set<String>)

/** One file of the app; [path] is relative to the app's folder, with forward slashes. */
data class QuickFile(val path: String, val sha256: String, val size: Long, val url: String)

/** What [AppUpdater.download] fetched. */
sealed interface DownloadedUpdate {
    class Installer(val file: File) : DownloadedUpdate
    class Files(val dir: File, val update: QuickUpdate) : DownloadedUpdate
}

/**
 * Updates from the GitHub releases page: [check] finds a newer release, [download] fetches it,
 * [installAndRestart] closes the app, puts the new version in place and opens it.
 *
 * Quick updates: most releases only change the app's own code (a few MB), not the Java runtime
 * or the video engine. Each release lists every file with a fingerprint; the update downloads
 * only the files this install doesn't have and copies them in, no installer. Whenever that can't
 * work (a file the list can't supply, a folder that can't be written to), it's the installer.
 */
class AppUpdater(private val okHttp: OkHttpClient) {

    val installedVersion: String = APP_VERSION

    /** The installed app's own launcher. Null when running from the code, which never updates. */
    private val appExe: String? = System.getProperty("jpackage.app-path")?.takeIf { File(it).exists() }

    /** The latest release if it's newer than this install, else null (also offline, or from the code). */
    suspend fun check(): AppRelease? = withContext(Dispatchers.IO) {
        if (appExe == null) return@withContext null
        runCatching {
            val request = Request.Builder().url(LATEST_RELEASE).header("Accept", "application/vnd.github+json").build()
            val json = okHttp.newCall(request).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                Json.parseToJsonElement(r.body.string()) as JsonObject
            }
            val version = json["tag_name"]?.jsonPrimitive?.contentOrNull?.removePrefix("v") ?: return@runCatching null
            if (!isNewer(version, installedVersion)) return@runCatching null
            val msi = (json["assets"] as? JsonArray).orEmpty()
                .mapNotNull { it as? JsonObject }
                .firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull == MSI_NAME }
                ?: return@runCatching null
            val assets = (json["assets"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val filesUrl = assets.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull == FILES_NAME }
                ?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
            val quick = filesUrl?.let { url ->
                runCatching { planQuickUpdate(url) }.onFailure { Log.w("AppUpdater", "Quick update unavailable", it) }.getOrNull()
            }
            AppRelease(
                version = version,
                whatsNew = whatsNew(json["body"]?.jsonPrimitive?.contentOrNull.orEmpty()),
                msiUrl = msi["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null,
                size = quick?.files?.sumOf { it.size } ?: msi["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                quick = quick,
            )
        }.onFailure { Log.w("AppUpdater", "Update check failed", it) }.getOrNull()
    }

    /**
     * Compares the release's file list with this install. Null (use the installer) unless every
     * file that differs can be downloaded and is new to the folder; the only file replaced in
     * place is the launcher's settings (.cfg), which says which files make up the app.
     */
    internal fun planQuickUpdate(listUrl: String): QuickUpdate? {
        val root = File(appExe ?: return null).parentFile ?: return null
        if (!canWriteTo(File(root, "app"))) return null
        val json = okHttp.newCall(Request.Builder().url(listUrl).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            Json.parseToJsonElement(r.body.string()) as JsonObject
        }
        val entries = (json["files"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        if (entries.isEmpty()) return null
        val all = HashSet<String>()
        val needed = ArrayList<QuickFile>()
        for (e in entries) {
            val path = e["path"]?.jsonPrimitive?.contentOrNull ?: return null
            val sha = e["sha256"]?.jsonPrimitive?.contentOrNull ?: return null
            val size = e["size"]?.jsonPrimitive?.longOrNull ?: return null
            if (!safePath(root, path)) return null
            all += path
            val local = File(root, path)
            if (local.isFile && local.length() == size && sha256(local) == sha) continue
            val url = e["url"]?.jsonPrimitive?.contentOrNull ?: return null
            if (local.exists() && !path.endsWith(".cfg")) return null
            needed += QuickFile(path, sha, size, url)
        }
        // Every release changes the app's code, so its file list (in the .cfg) changes too.
        if (needed.none { it.path.endsWith(".cfg") }) return null
        return QuickUpdate(needed, all)
    }

    /** Downloads the update (the changed files, or the installer), reporting progress from 0 to 1. */
    suspend fun download(release: AppRelease, onProgress: (Float) -> Unit): DownloadedUpdate = withContext(Dispatchers.IO) {
        val quick = release.quick
        if (quick != null) {
            runCatching { DownloadedUpdate.Files(downloadFiles(release.version, quick, onProgress), quick) }
                .onSuccess { return@withContext it }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else Log.w("AppUpdater", "Quick update failed; using the installer", it) }
            onProgress(0f)
        }
        DownloadedUpdate.Installer(downloadInstaller(release, onProgress))
    }

    /** The changed files into a folder of their own, each checked against its fingerprint. */
    internal suspend fun downloadFiles(version: String, update: QuickUpdate, onProgress: (Float) -> Unit): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "PlexReforged-$version-files")
        dir.deleteRecursively()
        val total = update.files.sumOf { it.size }.coerceAtLeast(1)
        var done = 0L
        var reported = -1
        for (f in update.files) {
            val target = File(dir, f.path).apply { parentFile.mkdirs() }
            okHttp.newCall(Request.Builder().url(f.url).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code} for ${f.path}")
                r.body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            val percent = (done * 100 / total).toInt().coerceAtMost(100)
                            if (percent > reported) {
                                reported = percent
                                onProgress(percent / 100f)
                            }
                        }
                    }
                }
            }
            if (target.length() != f.size || sha256(target) != f.sha256) throw IOException("${f.path} didn't download correctly")
        }
        return dir
    }

    /** Downloads the release's installer, reporting progress from 0 to 1. */
    private suspend fun downloadInstaller(release: AppRelease, onProgress: (Float) -> Unit): File {
        val file = File(System.getProperty("java.io.tmpdir"), "PlexReforged-${release.version}.msi")
        okHttp.newCall(Request.Builder().url(release.msiUrl).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val total = r.body.contentLength().takeIf { it > 0 } ?: release.size
            r.body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var done = 0L
                    var reported = -1
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        // Whole percents only, so the prompt isn't redrawn for every chunk.
                        val percent = if (total > 0) (done * 100 / total).toInt().coerceAtMost(100) else -1
                        if (percent > reported) {
                            reported = percent
                            onProgress(percent / 100f)
                        }
                    }
                    if (total > 0 && done != total) throw IOException("Download was cut short")
                }
            }
        }
        return file
    }

    /** Closes the app, puts the new version in place and opens it. */
    fun installAndRestart(update: DownloadedUpdate) {
        when (update) {
            is DownloadedUpdate.Installer -> runInstallerAndRestart(update.file)
            is DownloadedUpdate.Files -> copyFilesAndRestart(update.dir, update.update)
        }
    }

    /**
     * Quick update: a small hidden script waits for the app to close, copies the new files in
     * (the launcher's .cfg last, so a copy that fails part way leaves the old version working),
     * removes files earlier quick updates added that this version doesn't use, and reopens it.
     */
    private fun copyFilesAndRestart(dir: File, update: QuickUpdate) {
        val script = writeQuickUpdateScript(dir, update) ?: return
        ProcessBuilder(
            "powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", script.absolutePath,
        ).start()
        exitProcess(0)
    }

    /** The script [copyFilesAndRestart] runs (once this process has exited). */
    internal fun writeQuickUpdateScript(dir: File, update: QuickUpdate): File? {
        val exe = appExe ?: return null
        val root = File(exe).parentFile
        val addedList = File(root, ADDED_LIST)
        val addedBefore = runCatching { addedList.readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())
        val added = update.files.map { it.path }.filterNot { it.endsWith(".cfg") }
        // Only ever files quick updates put there; the installer's own files are left alone.
        val remove = addedBefore.filter { it !in update.allPaths && safePath(root, it) }
        File(dir, ADDED_LIST).apply { parentFile.mkdirs() }.writeText(
            (addedBefore.filter { it in update.allPaths } + added).distinct().joinToString("\n"),
        )
        val ordered = update.files.map { it.path }.sortedBy { it.endsWith(".cfg") } + ADDED_LIST
        fun quoted(s: String) = "'" + s.replace("'", "''") + "'"
        val script = buildString {
            appendLine("Wait-Process -Id ${ProcessHandle.current().pid()} -Timeout 60 -ErrorAction SilentlyContinue")
            appendLine("Start-Sleep -Milliseconds 500")
            appendLine("\$root = ${quoted(root.absolutePath)}")
            appendLine("\$from = ${quoted(dir.absolutePath)}")
            appendLine("try {")
            for (path in ordered) {
                val rel = path.replace('/', '\\')
                appendLine("  \$dst = Join-Path \$root ${quoted(rel)}")
                appendLine("  New-Item -ItemType Directory -Force -Path (Split-Path \$dst) | Out-Null")
                appendLine("  Copy-Item -LiteralPath (Join-Path \$from ${quoted(rel)}) -Destination \$dst -Force -ErrorAction Stop")
            }
            for (path in remove) {
                appendLine("  Remove-Item -LiteralPath (Join-Path \$root ${quoted(path.replace('/', '\\'))}) -Force -ErrorAction SilentlyContinue")
            }
            appendLine("} catch {}")
            appendLine("Remove-Item -LiteralPath \$from -Recurse -Force -ErrorAction SilentlyContinue")
            appendLine("Start-Process -FilePath ${quoted(exe)}")
        }
        val scriptFile = File(System.getProperty("java.io.tmpdir"), "PlexReforged-update.ps1")
        // With a byte-order mark: Windows PowerShell reads a script without one in the old code page.
        scriptFile.writeText(Char(0xFEFF).toString() + script, Charsets.UTF_8)
        return scriptFile
    }

    /**
     * Closes the app and hands over to a small hidden script: it waits for the app to be gone,
     * runs the installer with just its progress bar (it upgrades in place, keeping sign-ins and
     * settings), then opens the new version.
     */
    private fun runInstallerAndRestart(file: File) {
        val exe = appExe ?: return
        fun quoted(s: String) = "'" + s.replace("'", "''") + "'"
        val script = buildString {
            append("Start-Sleep -Seconds 2; ")
            append("Start-Process -FilePath 'msiexec.exe' -ArgumentList ")
            append(quoted("/i \"${file.absolutePath}\" /passive /norestart"))
            append(" -Wait; ")
            append("Start-Process -FilePath ${quoted(exe)}")
        }
        val encoded = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        ProcessBuilder("powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-EncodedCommand", encoded).start()
        exitProcess(0)
    }
}

/**
 * The "What's new" list from a release's notes, as plain lines: the bullets under the first
 * "What's new" heading, without Markdown.
 */
internal fun whatsNew(notes: String): List<String> {
    val lines = notes.lines()
    val start = lines.indexOfFirst { it.trimStart().startsWith("#") && it.contains("What's new", ignoreCase = true) }
    if (start < 0) return emptyList()
    return lines.drop(start + 1)
        .takeWhile { !it.trimStart().startsWith("#") && !it.trimStart().startsWith("<sub>") && it.trim() != "---" }
        .filter { it.trimStart().startsWith("- ") }
        .map { line ->
            line.trim().removePrefix("- ")
                .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
                .replace("**", "")
                .replace("`", "")
        }
        .take(6)
}

/** Compares dotted versions number by number: "0.10.0" is newer than "0.9.2". */
internal fun isNewer(candidate: String, installed: String): Boolean {
    val a = candidate.split('.').map { it.toIntOrNull() ?: 0 }
    val b = installed.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}

/** True if a file can be created in [dir] (an install under Program Files can't be, without admin). */
private fun canWriteTo(dir: File): Boolean = runCatching {
    val probe = File(dir, ".write-test-${System.nanoTime()}")
    probe.createNewFile().also { probe.delete() }
}.getOrDefault(false)

/** A relative path that stays inside [root]. */
private fun safePath(root: File, path: String): Boolean {
    if (path.isBlank() || path.startsWith("/") || path.contains(':') || path.split('/', '\\').any { it == ".." }) return false
    return File(root, path).canonicalPath.startsWith(root.canonicalPath + File.separator)
}

internal fun sha256(file: File): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 20)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
