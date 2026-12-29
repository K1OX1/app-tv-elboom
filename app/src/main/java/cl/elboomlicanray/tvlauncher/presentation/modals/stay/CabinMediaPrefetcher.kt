package cl.elboomlicanray.tvlauncher.presentation.modals.stay

import android.content.Context
import android.graphics.Bitmap
import cl.elboomlicanray.tvlauncher.presentation.playback.NewPipeYoutubeExtractor
import cl.elboomlicanray.tvlauncher.presentation.playback.isLowMemoryTv
import coil.Coil
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Gestor centralizado de precarga Full HD y filtrado de galería de alojamientos.
 * Garantiza que tanto las miniaturas como las fotos Full HD (1920x1080 máximo)
 * ya estén cacheadas antes de deslizar para evitar tiempos de carga o pantallas en negro.
 */
object CabinMediaPrefetcher {

    const val FULL_HD_WIDTH = 1920
    const val FULL_HD_HEIGHT = 1080
    const val THUMB_WIDTH = 280
    const val THUMB_HEIGHT = 158

    fun filterGalleryPhotos(allImages: List<String>): List<String> {
        val valid = allImages.filter { it.isNotBlank() }
        val clean = valid.filterNot { url ->
            url.contains("KvkXjb86") || url.contains("P5WRv5sQ") ||
                url.contains("T3MsPWSR") || url.contains("mkPnP3B5") ||
                url.contains("MHXGXLcS") || url.contains("GpcdHfNM") ||
                url.endsWith("/1.jpg") || url.endsWith("/2.jpg")
        }
        return if (clean.isNotEmpty()) clean else valid
    }

    fun buildThumbRequest(context: Context, photoUrl: String): ImageRequest {
        return ImageRequest.Builder(context)
            .data(photoUrl)
            .size(THUMB_WIDTH, THUMB_HEIGHT)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    fun buildFullHdRequest(
        context: Context,
        photoUrl: String,
        toMemory: Boolean = true,
        bypassCacheRetry: Int = 0
    ): ImageRequest {
        val builder = ImageRequest.Builder(context)
            .data(photoUrl)
            .size(FULL_HD_WIDTH, FULL_HD_HEIGHT)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(if (toMemory) CachePolicy.ENABLED else CachePolicy.DISABLED)
            .crossfade(false)
        if (bypassCacheRetry > 0) {
            builder.memoryCacheKey("${photoUrl}_fullhd_retry_$bypassCacheRetry")
        }
        return builder.build()
    }

    /**
     * Precarga en segundo plano todas las fotos del alojamiento en caché de disco (en lotes de 2
     * para no saturar la red ni RAM) junto con el stream de YouTube del tour.
     */
    suspend fun prefetchCabinToDisk(
        context: Context,
        allImages: List<String>,
        youtubeUrl: String?
    ) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (!cl.elboomlicanray.tvlauncher.data.helper.NetworkMonitor.readCurrentStatus(appContext).isConnected) {
            return@withContext
        }
        val photos = filterGalleryPhotos(allImages)
        if (photos.isEmpty() && youtubeUrl.isNullOrBlank()) return@withContext

        val loader = Coil.imageLoader(context)

        if (!youtubeUrl.isNullOrBlank()) {
            try {
                NewPipeYoutubeExtractor.extractStreamCandidates(
                    youtubeUrl = youtubeUrl,
                    maxHeight = FULL_HD_HEIGHT,
                    preferLowPower = isLowMemoryTv(appContext)
                )
            } catch (_: Throwable) {}
        }

        // Precargar en lotes pequeños de 2 fotos simultáneas para evitar timeouts de postimg.cc
        for (batch in photos.chunked(2)) {
            coroutineScope {
                batch.map { url ->
                    async {
                        try {
                            loader.execute(buildFullHdRequest(appContext, url, toMemory = false))
                            loader.execute(buildThumbRequest(appContext, url))
                        } catch (_: Throwable) {}
                    }
                }.awaitAll()
            }
        }
    }

    /**
     * Calienta en MemoryCache una ventana de fotos Full HD (índice actual y vecinas)
     * para que el cambio entre fotos con D-Pad sea instantáneo en 0ms.
     */
    suspend fun warmMemoryWindow(
        context: Context,
        photos: List<String>,
        centerIndex: Int,
        radius: Int = 2
    ) = withContext(Dispatchers.IO) {
        if (photos.isEmpty()) return@withContext
        val loader = Coil.imageLoader(context)
        val appContext = context.applicationContext
        val orderedIndices = buildList {
            add(centerIndex.coerceIn(0, photos.lastIndex))
            for (offset in 1..radius) {
                add((centerIndex + offset) % photos.size)
                add(if (centerIndex - offset >= 0) centerIndex - offset else (photos.size + (centerIndex - offset) % photos.size) % photos.size)
            }
        }.distinct()

        for (idx in orderedIndices) {
            try {
                loader.execute(buildFullHdRequest(appContext, photos[idx], toMemory = true))
            } catch (_: Throwable) {}
        }
    }
}
