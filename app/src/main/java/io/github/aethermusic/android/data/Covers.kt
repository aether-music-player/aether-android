package io.github.aethermusic.android.data

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.scale
import coil3.ImageLoader
import coil3.memory.MemoryCache
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.transformations
import coil3.size.Size
import coil3.transform.Transformation
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.toBitmap
import io.github.aethermusic.opensubsonic.SubsonicClient
import okhttp3.Cache
import okhttp3.Call
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

/** Only two sizes, so a cover seen in a list is on the phone for every list. */
enum class CoverSize(val px: Int) { Small(256), Large(1024) }

/**
 * Cover images, kept on disk. A kept cover shows at once and is checked with the server once a day,
 * so a cover changed elsewhere arrives; without a server its age does not matter.
 *
 * @param rest the client for the server's music API
 * @param plain a client without credentials, for the pictures other services offer
 */
class Covers(private val context: Context, rest: OkHttpClient, plain: OkHttpClient, private val client: SubsonicClient, private val versions: () -> Map<String, Int>) {
    private val cache = Cache(File(context.filesDir, "covers"), DISK_BYTES)
    private val http = rest.newBuilder().cache(cache).apply {
        interceptors().add(0) { chain ->
            try {
                chain.proceed(chain.request())
            } catch (e: IOException) {
                if (chain.call().isCanceled()) throw e
                val kept = chain.proceed(chain.request().newBuilder().cacheControl(CacheControl.FORCE_CACHE).build())
                if (kept.isSuccessful) kept else kept.close().let { throw e }
            }
        }
        // The server asks for a check on every use, which would also forbid any use without it.
        addNetworkInterceptor { chain ->
            chain.proceed(chain.request()).let { if (it.isSuccessful || it.code == 304) it.newBuilder().header("Cache-Control", "max-age=$FRESH_SECONDS").build() else it }
        }
    }.build()

    val loader: ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { Call.Factory { r -> (if ("/rest/" in r.url.encodedPath) http else plain).newCall(r) } })) }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.2).build() }
        .diskCache(null)
        .crossfade(150)
        .build()

    fun request(id: String, size: CoverSize): ImageRequest {
        val version = versions()[id]
        return ImageRequest.Builder(context)
            .data(client.coverUrl(id, size.px))
            .memoryCacheKey("$id-${size.px}-${version ?: 0}")
            // Changed on this phone a moment ago: the kept one is known to be old.
            .apply { if (version != null) httpHeaders(NetworkHeaders.Builder().set("Cache-Control", "no-cache").build()) }
            .build()
    }

    /** The cover as a soft wash of its colors, for the band behind a detail page's head. */
    fun blurred(id: String): ImageRequest =
        request(id, CoverSize.Small).newBuilder()
            .memoryCacheKey("$id-blur-${versions()[id] ?: 0}")
            .transformations(Blur)
            .allowHardware(false)
            .build()

    suspend fun bitmap(id: String, size: CoverSize): Bitmap? {
        val result = loader.execute(request(id, size).newBuilder().allowHardware(false).build())
        return (result as? SuccessResult)?.image?.toBitmap()
    }

    /** Stores a cover for later without decoding it into memory. */
    suspend fun keep(id: String) = CoverSize.entries.forEach { size ->
        loader.execute(request(id, size).newBuilder().memoryCachePolicy(CachePolicy.DISABLED).build())
    }

    fun clear() {
        loader.memoryCache?.clear()
        cache.evictAll()
    }

    private companion object {
        const val DISK_BYTES = 256L * 1024 * 1024
        const val FRESH_SECONDS = 24 * 3600
    }
}

/** Shrinks to a few pixels and smooths between them on the way back up. */
private object Blur : Transformation() {
    override val cacheKey = "blur"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap =
        listOf(12, 40, 160).fold(input) { image, side -> image.scale(side, side) }
}
