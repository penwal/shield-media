package com.logan.shieldmedia.platform

/** Logging to the console (visible when run from Gradle or a terminal). */
object Log {
    fun d(tag: String, message: String) = println("D/$tag: $message")
    fun i(tag: String, message: String) = println("I/$tag: $message")
    fun w(tag: String, message: String, error: Throwable? = null) {
        System.err.println("W/$tag: $message" + (error?.let { " ($it)" } ?: ""))
    }
}
