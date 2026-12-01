package com.logan.shieldmedia.platform

import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Properties

/**
 * Small key-value settings saved to a file, with the same shape as Android's SharedPreferences
 * (the IPTV code was written against it). Writes go to disk right away.
 */
class SimplePrefs(name: String) {
    private val file = File(AppDirs.data, "$name.properties")
    private val props = Properties().apply { if (file.exists()) file.inputStream().use(::load) }
    private val setSerializer = SetSerializer(String.serializer())

    val all: Map<String, String> @Synchronized get() = props.stringPropertyNames().associateWith { props.getProperty(it) }

    @Synchronized fun getString(key: String, default: String?): String? = props.getProperty(key) ?: default
    @Synchronized fun getLong(key: String, default: Long): Long = props.getProperty(key)?.toLongOrNull() ?: default
    @Synchronized fun getInt(key: String, default: Int): Int = props.getProperty(key)?.toIntOrNull() ?: default
    @Synchronized fun getBoolean(key: String, default: Boolean): Boolean = props.getProperty(key)?.toBooleanStrictOrNull() ?: default
    @Synchronized fun getStringSet(key: String, default: Set<String>?): Set<String>? =
        props.getProperty(key)?.let { runCatching { Json.decodeFromString(setSerializer, it) }.getOrNull() } ?: default

    fun edit() = Editor()

    inner class Editor {
        private val changes = LinkedHashMap<String, String?>()
        fun putString(key: String, value: String?) = apply { changes[key] = value }
        fun putLong(key: String, value: Long) = apply { changes[key] = value.toString() }
        fun putInt(key: String, value: Int) = apply { changes[key] = value.toString() }
        fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value.toString() }
        fun putStringSet(key: String, value: Set<String>?) = apply {
            changes[key] = value?.let { Json.encodeToString(setSerializer, it) }
        }
        fun remove(key: String) = apply { changes[key] = null }

        fun apply() = commit()

        fun commit() {
            synchronized(this@SimplePrefs) {
                changes.forEach { (k, v) -> if (v == null) props.remove(k) else props.setProperty(k, v) }
                file.parentFile.mkdirs()
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.outputStream().use { props.store(it, null) }
                tmp.renameTo(file).let { if (!it) { file.delete(); tmp.renameTo(file) } }
            }
        }
    }
}
