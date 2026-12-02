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

/** A newer version published on GitHub. */
data class AppRelease(val version: String, val whatsNew: List<String>, val msiUrl: String, val size: Long)

/**
 * Updates from the GitHub releases page: [check] finds a newer release, [download] fetches its
 * installer, [installAndRestart] closes the app, runs the installer and opens the new version.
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
            AppRelease(
                version = version,
                whatsNew = whatsNew(json["body"]?.jsonPrimitive?.contentOrNull.orEmpty()),
                msiUrl = msi["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null,
                size = msi["size"]?.jsonPrimitive?.longOrNull ?: 0L,
            )
        }.onFailure { Log.w("AppUpdater", "Update check failed", it) }.getOrNull()
    }

    /** Downloads the release's installer, reporting progress from 0 to 1. */
    suspend fun download(release: AppRelease, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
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
        file
    }

    /**
     * Closes the app and hands over to a small hidden script: it waits for the app to be gone,
     * runs the installer with just its progress bar (it upgrades in place, keeping sign-ins and
     * settings), then opens the new version.
     */
    fun installAndRestart(file: File) {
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
