package com.logan.shieldmedia.designsystem

import android.graphics.Bitmap
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.transformations
import coil3.size.Dimension
import coil3.size.Size
import coil3.transform.Transformation
import com.logan.shieldmedia.iptv.LogoCleaner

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
        val pixels = IntArray(w * h).also { input.getPixels(it, 0, w, 0, 0, w, h) }
        // An error, as if there were no logo.
        val logo = checkNotNull(LogoCleaner.prepare(pixels, w, h, shown.width.most, shown.height.most)) { "No picture" }
        return Bitmap.createBitmap(logo.pixels, logo.width, logo.height, Bitmap.Config.ARGB_8888)
    }

    private val Dimension.most get() = (this as? Dimension.Pixels)?.px ?: Int.MAX_VALUE
}
