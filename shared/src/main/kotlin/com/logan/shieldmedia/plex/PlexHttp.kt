package com.logan.shieldmedia.plex

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class PlexException(val code: Int, message: String) : Exception(message) {
    val isUnauthorized: Boolean get() = code == 401
}

/** Identity Plex wants on every request; it is how the device shows up under "Authorized Devices". */
data class PlexClientInfo(
    val clientId: String,
    val device: PlexDevice,
    val product: String = "Plex Reforged",
)

/**
 * What tells the two apps apart in Plex's eyes, given by each app when it makes its
 * [PlexSession]: how it shows up under "Authorized Devices" and "Now Playing".
 */
data class PlexDevice(
    /** "Android" or "Windows". */
    val platform: String,
    val platformVersion: String,
    /** The kind of device ("SHIELD Android TV", "Windows PC"). */
    val device: String,
    /** This particular device's name (the TV's model, the PC's name). */
    val deviceName: String,
    val model: String,
    /** The version Plex is told: kept as each app has always sent it. */
    val clientVersion: String,
    /** For messages: "the Shield's", "this PC's" (internet connection). */
    val possessive: String,
)

internal val plexJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

internal class PlexHttp(private val client: OkHttpClient) {

    private fun headers(info: PlexClientInfo, token: String?): Map<String, String> = buildMap {
        put("Accept", "application/json")
        put("X-Plex-Client-Identifier", info.clientId)
        put("X-Plex-Product", info.product)
        put("X-Plex-Version", info.device.clientVersion)
        put("X-Plex-Platform", info.device.platform)
        put("X-Plex-Platform-Version", info.device.platformVersion)
        put("X-Plex-Device", info.device.device)
        put("X-Plex-Device-Name", info.device.deviceName)
        put("X-Plex-Model", info.device.model)
        if (token != null) put("X-Plex-Token", token)
    }

    suspend fun <T> get(
        url: HttpUrl,
        info: PlexClientInfo,
        token: String?,
        deserializer: DeserializationStrategy<T>,
        client: OkHttpClient = this.client,
    ): T = execute(url, "GET", info, token, client).let { plexJson.decodeFromString(deserializer, it) }

    suspend fun <T> post(
        url: HttpUrl,
        info: PlexClientInfo,
        token: String?,
        deserializer: DeserializationStrategy<T>,
    ): T = execute(url, "POST", info, token, client).let { plexJson.decodeFromString(deserializer, it) }

    /** POSTs [json] (plex.tv's GraphQL services) and decodes the answer. */
    suspend fun <T> postJson(
        url: HttpUrl,
        info: PlexClientInfo,
        token: String?,
        json: String,
        deserializer: DeserializationStrategy<T>,
    ): T = execute(url, "POST", info, token, client, json).let { plexJson.decodeFromString(deserializer, it) }

    /** Fire-and-check request whose body we don't need (timeline, scrobble). */
    suspend fun send(url: HttpUrl, info: PlexClientInfo, token: String?, method: String = "GET") {
        execute(url, method, info, token, client)
    }

    /** Plex identity headers as query parameters, for URLs handed to the player. */
    fun identityQuery(info: PlexClientInfo): Map<String, String> =
        headers(info, null).filterKeys { it.startsWith("X-Plex-") }

    /**
     * Reads [url] for up to [maxMs] or [maxBytes], whichever comes first, and returns the bytes
     * read and the time taken. The first megabyte is left out, so connection setup doesn't count.
     */
    suspend fun measureDownload(url: HttpUrl, info: PlexClientInfo, token: String?, maxBytes: Long, maxMs: Long): Pair<Long, Long> =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).apply { headers(info, token).forEach { (k, v) -> header(k, v) } }.build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw PlexException(response.code, "HTTP ${response.code} for ${url.encodedPath}")
                val input = response.body.byteStream()
                val buffer = ByteArray(256 * 1024)
                var warmup = 0L
                var start = 0L
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (start == 0L) {
                        warmup += n
                        if (warmup >= 1_000_000) start = System.nanoTime()
                        continue
                    }
                    total += n
                    if (total >= maxBytes || (System.nanoTime() - start) / 1_000_000 >= maxMs) break
                }
                if (start == 0L) throw PlexException(0, "The test file was too small to measure.")
                total to ((System.nanoTime() - start) / 1_000_000).coerceAtLeast(1)
            }
        }

    /** A plain GET to another service (TMDB), with only [headers], none of Plex's. Null on an HTTP error. */
    suspend fun getOther(url: HttpUrl, headers: Map<String, String> = emptyMap()): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        client.newCall(request).execute().use { r -> if (r.isSuccessful) r.body.string() else null }
    }

    /** Returns true if the server answers at all; used to pick a working connection. */
    suspend fun ping(url: HttpUrl, info: PlexClientInfo, token: String?, client: OkHttpClient): Boolean =
        runCatching { execute(url, "GET", info, token, client) }.isSuccess

    private suspend fun execute(
        url: HttpUrl,
        method: String,
        info: PlexClientInfo,
        token: String?,
        client: OkHttpClient,
        json: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val body = when {
            json != null -> json.toByteArray().toRequestBody("application/json".toMediaType())
            method == "POST" || method == "PUT" -> ByteArray(0).toRequestBody()
            else -> null
        }
        val request = Request.Builder()
            .url(url)
            .apply { headers(info, token).forEach { (k, v) -> header(k, v) } }
            .method(method, body)
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) throw PlexException(response.code, "HTTP ${response.code} for ${url.encodedPath}")
            body
        }
    }
}
