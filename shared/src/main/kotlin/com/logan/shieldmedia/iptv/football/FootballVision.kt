package com.logan.shieldmedia.iptv.football

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest

/**
 * The image model that knows what football looks like: OpenAI's CLIP (ViT-B/32, MIT license), made
 * smaller. It runs on this device; no picture leaves it. Too big to ship with the app (88 MB), so it's
 * downloaded once to [file], when hiding ads during football is turned on.
 */
class FootballVision(
    private val okHttp: OkHttpClient,
    private val file: File,
    private val threads: Int,
    private val log: (String) -> Unit,
) {
    sealed interface State {
        data object Missing : State
        data class Downloading(val percent: Int) : State
        data object Failed : State
        data object Ready : State
        /** This device can't look at a picture a second. */
        data object TooSlow : State
    }

    private val _state = MutableStateFlow(if (file.length() == BYTES) State.Ready else State.Missing)
    val state: StateFlow<State> = _state.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var session: OrtSession? = null

    /** Downloads the model if it isn't here yet. */
    @Synchronized
    fun prepare() {
        if (_state.value == State.Ready || _state.value == State.TooSlow || _state.value is State.Downloading) return
        _state.value = State.Downloading(0)
        scope.launch {
            val part = File(file.path + ".part")
            _state.value = runCatching { download(part) }
                .onFailure { log("The image model could not be downloaded: ${it.javaClass.simpleName}") }
                .fold({ State.Ready }, { part.delete(); State.Failed })
        }
    }

    private fun download(part: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        okHttp.newCall(Request.Builder().url(URL).build()).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            part.outputStream().use { out ->
                val input = response.body.byteStream()
                val buffer = ByteArray(1 shl 16)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    total += n
                    check(total <= BYTES) { "too big" }
                    _state.value = State.Downloading((total * 100 / BYTES).toInt())
                }
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == SHA256) { "not the expected file" }
        file.delete()
        check(part.renameTo(file)) { "could not be saved" }
    }

    /** What an RGB picture ([SMALL_W] x [SMALL_H]) looks like; null when the model can't run. */
    @Synchronized
    fun look(rgb: ByteArray): PictureLook? {
        if (_state.value != State.Ready) return null
        return runCatching {
            val env = OrtEnvironment.getEnvironment().also { it.setTelemetry(false) }
            val s = session ?: env.createSession(file.path, OrtSession.SessionOptions().apply { setIntraOpNumThreads(threads) }).also { session = it }
            val size = PictureLook.INPUT.toLong()
            OnnxTensor.createTensor(env, FloatBuffer.wrap(PictureLook.input(rgb)), longArrayOf(1, 3, size, size)).use { picture ->
                s.run(mapOf("pixel_values" to picture)).use { result ->
                    PictureLook.of((result.get("image_embeds").get() as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) })
                }
            }
        }.onFailure {
            log("The image model stopped working: $it")
            session = null
            _state.value = State.Failed
        }.getOrNull()
    }

    /** Gives up: the pictures come faster than this device can look at them. */
    fun tooSlow() {
        _state.value = State.TooSlow
    }

    private companion object {
        const val URL = "https://huggingface.co/Xenova/clip-vit-base-patch32/resolve/6b7c523703ae26e39be4b03774966f8571c7f523/onnx/vision_model_int8.onnx"
        const val SHA256 = "0ab0c1b3ace708e539633af1744d5a95247fe4e14d3e08ff197ef82a6cb9bd93"
        const val BYTES = 88648877L
    }
}
