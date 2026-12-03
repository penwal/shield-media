package com.logan.shieldmedia.platform

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Logging to the console (visible when run from Gradle or a terminal) and to
 * %APPDATA%\Shield Media\app.log, so a problem on someone else's PC can be looked into: they send
 * that file. The previous run's log is kept as app.previous.log.
 */
object Log {
    private val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    private val file: File? by lazy {
        runCatching {
            val log = File(AppDirs.data, "app.log")
            if (log.exists()) {
                val previous = File(AppDirs.data, "app.previous.log")
                previous.delete()
                log.renameTo(previous)
            }
            log
        }.getOrNull()
    }

    fun d(tag: String, message: String) = write("D/$tag: $message", err = false)
    fun i(tag: String, message: String) = write("I/$tag: $message", err = false)
    fun w(tag: String, message: String, error: Throwable? = null) {
        write("W/$tag: $message" + (error?.let { " ($it)" } ?: ""), err = true)
    }

    /** Something the app couldn't handle, with its full stack trace. */
    fun crash(thread: String, error: Throwable) {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }
        write("E/Crash on $thread: $trace", err = true)
    }

    @Synchronized
    private fun write(line: String, err: Boolean) {
        if (err) System.err.println(line) else println(line)
        val f = file ?: return
        // Kept small: a runaway loop mustn't fill the disk.
        if (f.length() > MAX_BYTES) return
        runCatching { f.appendText("${LocalDateTime.now().format(time)} $line\n") }
    }

    private const val MAX_BYTES = 4L * 1024 * 1024
}
