package com.logan.shieldmedia.phone

import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Typing on a phone instead of with the remote. The app shows a QR code for a page on the app's
 * website (docs/type/ in the repo, on GitHub Pages). The phone fills in the form there, encrypts
 * it, and posts it to a one-off topic on ntfy.sh, a free public message relay, which passes it on
 * here. Works whatever network the phone is on (Wi-Fi or mobile data).
 *
 * The key is in the link's #fragment, which browsers never send to a server: GitHub never sees it,
 * and ntfy.sh only ever carries scrambled text (AES-256-GCM). The topic name is random, so nobody
 * else can find it, and every QR code is a new topic and key.
 */
class PhoneTyping private constructor(private val topic: String, private val key: ByteArray) {

    /** What the QR code opens. */
    val link: String = "$PAGE#t=$topic&k=${Base64.getUrlEncoder().withoutPadding().encodeToString(key)}"

    /** The QR code for [link]. */
    val qr: QrMatrix by lazy { QrMatrix.of(link) }

    /**
     * What the phone sends, decrypted: the form's fields by name (a "kind" field says which
     * form). Listens until the collector stops, reconnecting if the connection drops.
     */
    fun messages(): Flow<Map<String, String>> = callbackFlow {
        var current: Call? = null
        var since = "all" // a new topic: anything already there was sent for this code
        launch(Dispatchers.IO) {
            while (isActive) {
                val call = http.newCall(Request.Builder().url("$RELAY/$topic/json?since=$since").build())
                current = call
                runCatching {
                    call.execute().use { response ->
                        val body = response.body.source()
                        while (isActive) {
                            val line = body.readUtf8Line() ?: break
                            val event = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                            if (event.string("event") != "message") continue
                            event.string("id")?.let { since = it }
                            event.string("message")?.let(::open)?.let { trySend(it) }
                        }
                    }
                }
                // ntfy.sh allows a request every 5 seconds once past its burst.
                if (isActive) delay(RECONNECT_MS)
            }
        }
        awaitClose { current?.cancel() }
    }

    /** Decrypts one message: base64 of a 12-byte IV and the AES-GCM ciphertext (tag on the end). */
    private fun open(message: String): Map<String, String>? = runCatching {
        val bytes = Base64.getDecoder().decode(message.trim())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, bytes, 0, 12))
        val plain = cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
        (Json.parseToJsonElement(plain) as JsonObject).mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.contentOrNull?.let { k to it }
        }.toMap()
    }.getOrNull()

    companion object {
        private const val PAGE = "https://penwal.github.io/shield-media/type/"
        private const val RELAY = "https://ntfy.sh"
        private const val RECONNECT_MS = 5_000L
        private val ALPHABET = ('a'..'z') + ('A'..'Z') + ('0'..'9')

        private val http by lazy {
            // The stream sends a keepalive every 45 s; longer than that with nothing means it's dead.
            OkHttpClient.Builder().readTimeout(90, TimeUnit.SECONDS).build()
        }

        /** A new code: a fresh random topic and key. */
        fun start(): PhoneTyping {
            val random = SecureRandom()
            val topic = "pr-" + (1..22).map { ALPHABET[random.nextInt(ALPHABET.size)] }.joinToString("")
            val key = ByteArray(32).also(random::nextBytes)
            return PhoneTyping(topic, key)
        }
    }
}

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

/** A QR code's modules, without the quiet zone around it (draw that as a margin). */
class QrMatrix private constructor(val size: Int, private val dark: BooleanArray) {
    operator fun get(x: Int, y: Int): Boolean = dark[y * size + x]

    companion object {
        fun of(text: String): QrMatrix {
            val m = Encoder.encode(text, ErrorCorrectionLevel.M, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")).matrix
            val size = m.width
            return QrMatrix(size, BooleanArray(size * size) { i -> m.get(i % size, i / size).toInt() == 1 })
        }
    }
}
