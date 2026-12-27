package com.logan.shieldmedia.designsystem

import coil3.Bitmap
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.transformations
import coil3.size.Dimension
import coil3.size.Size
import coil3.transform.Transformation
import com.logan.shieldmedia.iptv.LogoCleaner
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A live channel's logo, for AsyncImage's model: shown without the white box many come in
 * ([LogoCleaner]). [CleanLogos] does the work, and Coil keeps the result.
 */
data class ChannelLogo(val url: String)

fun channelLogo(url: String?): ChannelLogo? = url?.takeIf { it.isNotBlank() }?.let(::ChannelLogo)

/** Loads [ChannelLogo]s; part of the app's image loader. */
class CleanLogos : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val logo = chain.request.data as? ChannelLogo ?: return chain.proceed()
        // Read at one size whatever it's shown at: too small, and there's no telling its edges.
        val request = chain.request.newBuilder().data(logo.url).transformations(CleanLogo(chain.size)).build()
        return chain.withRequest(request).withSize(Size(LogoCleaner.SIZE, LogoCleaner.SIZE)).proceed()
    }
}

private class CleanLogo(private val shown: Size) : Transformation() {
    override val cacheKey = "clean-logo-$shown"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width
        val h = input.height
        val plain = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
        val bytes = input.readPixels(plain, w * 4) ?: return input
        val pixels = IntArray(w * h).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(it) }
        // An error, as if there were no logo.
        val logo = checkNotNull(LogoCleaner.prepare(pixels, w, h, shown.width.most, shown.height.most)) { "No picture" }
        val out = ByteBuffer.allocate(logo.pixels.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (c in logo.pixels) {
            val a = c ushr 24
            fun part(shift: Int) = ((c shr shift and 255) * a + 127) / 255 shl shift
            out.putInt((a shl 24) or part(16) or part(8) or part(0))
        }
        return Bitmap().apply {
            installPixels(ImageInfo(logo.width, logo.height, ColorType.BGRA_8888, ColorAlphaType.PREMUL), out.array(), logo.width * 4)
            setImmutable()
        }
    }

    private val Dimension.most get() = (this as? Dimension.Pixels)?.px ?: Int.MAX_VALUE
}
