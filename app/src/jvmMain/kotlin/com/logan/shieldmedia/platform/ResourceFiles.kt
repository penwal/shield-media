package com.logan.shieldmedia.platform

import com.logan.shieldmedia.resources.Res
import org.jetbrains.compose.resources.ExperimentalResourceApi
import java.io.File

/**
 * A bundled file (composeResources/files) as a real file on disk, for players that open paths.
 * Copied to the cache folder once per app version.
 */
@OptIn(ExperimentalResourceApi::class)
suspend fun resourceFile(name: String): File? = runCatching {
    val target = File(AppDirs.cache, "bundled/$name")
    if (!target.exists()) {
        target.parentFile.mkdirs()
        val tmp = File(target.parentFile, "$name.tmp")
        tmp.writeBytes(Res.readBytes("files/$name"))
        tmp.renameTo(target)
    }
    target
}.getOrNull()

/** mpv's volume is a cubic curve; this turns a linear loudness (0-1) into its percent. */
fun mpvVolume(linear: Float): Int = (Math.cbrt(linear.toDouble().coerceIn(0.0, 1.0)) * 100).toInt()
