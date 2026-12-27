package com.logan.shieldmedia.update

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

private const val LATEST_RELEASE = "https://api.github.com/repos/penwal/shield-media/releases/latest"
private const val APK_NAME = "PlexReforged-FireTV-Android.apk"
/** What releases called the APK before the rename; still attached to releases for older installs. */
private const val OLD_APK_NAME = "ShieldMedia.apk"

/** A newer version published on GitHub. */
data class AppRelease(val version: String, val notes: String, val apkUrl: String, val size: Long)

/**
 * Updates from the GitHub releases page: [check] finds a newer release, [download] fetches its
 * APK, [install] hands it to Android's installer (which asks the viewer to confirm).
 */
class AppUpdater(private val context: Context, private val okHttp: OkHttpClient) {

    val installedVersion: String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

    private val updates = File(context.cacheDir, "updates")

    /** The latest release if it's newer than this install, else null (also when offline). */
    suspend fun check(): AppRelease? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(LATEST_RELEASE).header("Accept", "application/vnd.github+json").build()
            val json = okHttp.newCall(request).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                JSONObject(r.body.string())
            }
            val version = json.getString("tag_name").removePrefix("v")
            if (!isNewer(version, installedVersion)) return@runCatching null
            val assets = json.getJSONArray("assets")
            val files = (0 until assets.length()).map(assets::getJSONObject)
            val apk = files.firstOrNull { it.getString("name") == APK_NAME }
                ?: files.firstOrNull { it.getString("name") == OLD_APK_NAME }
                ?: return@runCatching null
            AppRelease(
                version = version,
                notes = whatsNew(json.optString("body")).joinToString("\n") { "•  $it" },
                apkUrl = apk.getString("browser_download_url"),
                size = apk.optLong("size"),
            )
        }.getOrNull()
    }

    /** Downloads the release's APK, reporting progress from 0 to 1. */
    suspend fun download(release: AppRelease, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val file = File(updates, "${release.version}.apk")
        // Downloaded already, before Android closed the app (askToInstall).
        if (file.isFile && file.length() == release.size) return@withContext file
        updates.deleteRecursively()
        updates.mkdirs()
        okHttp.newCall(Request.Builder().url(release.apkUrl).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val total = r.body.contentLength().takeIf { it > 0 } ?: release.size
            r.body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var reported = -1
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        // Whole percents only: a report per 64 KB chunk would recompose the prompt constantly.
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

    /** Whether Android lets this app install updates; the viewer turns that on once ([askToInstall]). */
    val mayInstall: Boolean get() = context.packageManager.canRequestPackageInstalls()

    /** Set while the viewer is off turning on [mayInstall]. */
    private val resume = File(updates, "resume")

    /** Whether the app was closed on the way to an install that can go ahead now. Says so once. */
    fun takeResume(): Boolean = mayInstall && resume.delete()

    /**
     * Opens the Android setting that lets this app install updates; false if this TV hasn't got
     * that page. Android 11 and later close the app when it's turned on: [takeResume] carries on
     * when it's next opened.
     */
    fun askToInstall(): Boolean = runCatching {
        resume.createNewFile()
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.isSuccess

    /**
     * Opens Android's installer for the downloaded APK: the system's own, by name. Other apps
     * (Downloader, file managers) can also offer to open APKs, and one of them would get it.
     */
    fun install(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        // Seeing which apps those are needs the <queries> entry in the manifest.
        context.packageManager.queryIntentActivities(intent, 0)
            .map { it.activityInfo }
            .firstOrNull { it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
            ?.let { intent.setClassName(it.packageName, it.name) }
        context.startActivity(intent)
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
