package cl.elboomlicanray.tvlauncher

import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Process
import android.webkit.WebView
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.intercept.Interceptor
import coil.memory.MemoryCache
import coil.request.ImageResult
import coil.size.Dimension
import coil.size.Precision
import coil.size.Size
import dagger.hilt.android.HiltAndroidApp
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Aplicación principal con Hilt y configuración optimizada de Coil para TV.
 *
 * Optimizaciones para Android TV (Android 8 a 15):
 * 1. Límite estricto a Full HD (1920x1080 máximo) para evitar decodificar fotos 4K/8K crudas.
 * 2. Disco cache persistente de 96 MiB y memoria RAM suficiente para galerías pre-cargadas fluidas.
 * 3. Cliente OkHttp con concurrencia controlada, User-Agent y reintento automático para evitar
 *    pantallas negras por bloqueos o cortes en host externos (i.postimg.cc).
 * 4. RGB_565 (50% menos RAM por píxel) y allowHardware(false) para cero texturas GPU corruptas/negras.
 * 5. Purga inmediata de RAM al pasar a segundo plano (onTrimMemory / TRIM_MEMORY_UI_HIDDEN).
 */
@HiltAndroidApp
class TvLauncherApp : Application(), ImageLoaderFactory {

    private var imageLoaderInstance: ImageLoader? = null

    override fun onCreate() {
        super.onCreate()

        val processName = resolveCurrentProcessName()
        if (processName.endsWith(":video")) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    WebView.setDataDirectorySuffix("video")
                } catch (_: Throwable) {}
            }
            return
        }

        try {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().subscribeToTopic("all_cabanas")
        } catch (_: Throwable) {}
    }

    private fun resolveCurrentProcessName(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return getProcessName().orEmpty()
        }
        return try {
            val myPid = Process.myPid()
            val am = getSystemService(ACTIVITY_SERVICE) as? ActivityManager
            am?.runningAppProcesses?.firstOrNull { it.pid == myPid }?.processName.orEmpty()
        } catch (_: Throwable) {
            ""
        }
    }

    override fun newImageLoader(): ImageLoader {
        val lowRam = cl.elboomlicanray.tvlauncher.presentation.playback.isLowMemoryTv(this)
        val coilDispatcher = Dispatcher().apply {
            maxRequests = 10
            maxRequestsPerHost = 4
        }
        val coilHttpClient = OkHttpClient.Builder()
            .dispatcher(coilDispatcher)
            .connectionPool(ConnectionPool(6, 60, TimeUnit.SECONDS))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 11; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
                    )
                    .build()
                // Fail fast offline so UI falls back to disk cache or drawables immediately.
                if (!cl.elboomlicanray.tvlauncher.data.helper.NetworkMonitor.currentStatusSnapshot.isConnected) {
                    throw java.io.IOException("Sin conexión de red")
                }
                var lastErr: java.io.IOException? = null
                var attempt = 0
                while (attempt < 2) {
                    try {
                        val response = chain.proceed(req)
                        if (response.isSuccessful || response.code in 400..404 || attempt == 1) {
                            return@addInterceptor response
                        }
                        response.close()
                    } catch (e: java.io.IOException) {
                        lastErr = e
                    }
                    attempt++
                    if (attempt < 2 &&
                        cl.elboomlicanray.tvlauncher.data.helper.NetworkMonitor.currentStatusSnapshot.isConnected
                    ) {
                        try { Thread.sleep(200L) } catch (_: InterruptedException) {}
                    } else {
                        break
                    }
                }
                throw (lastErr ?: java.io.IOException("Error de red cargando imagen"))
            }
            .build()

        val loader = ImageLoader.Builder(this)
            .okHttpClient(coilHttpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizeBytes(if (lowRam) 24 * 1024 * 1024 else 56 * 1024 * 1024)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(96L * 1024L * 1024L)
                    .build()
            }
            .components {
                // Full HD (1920x1080) como máximo absoluto en toda la app
                add(MaxResolutionInterceptor(maxWidth = 1920, maxHeight = 1080))
            }
            .crossfade(false)
            .allowHardware(false)
            .allowRgb565(true)
            .respectCacheHeaders(false)
            .build()
        imageLoaderInstance = loader
        return loader
    }

    /**
     * Garantiza que ninguna imagen decodificada supere Full HD (1920x1080),
     * previniendo fallos de textura GPU (fotos en negro) y exceso de RAM.
     */
    private class MaxResolutionInterceptor(
        private val maxWidth: Int,
        private val maxHeight: Int
    ) : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val isOffline = !cl.elboomlicanray.tvlauncher.data.helper.NetworkMonitor.currentStatusSnapshot.isConnected
            val size = chain.size
            val widthPx = (size.width as? Dimension.Pixels)?.px
            val heightPx = (size.height as? Dimension.Pixels)?.px

            val needsCap = widthPx == null || heightPx == null || widthPx > maxWidth || heightPx > maxHeight
            if (!needsCap && !isOffline) {
                return chain.proceed(chain.request)
            }

            val reqBuilder = chain.request.newBuilder()
            if (needsCap) {
                reqBuilder.precision(Precision.INEXACT)
            }
            if (isOffline && chain.request.data is String) {
                reqBuilder.networkCachePolicy(coil.request.CachePolicy.DISABLED)
            }
            val optimizedRequest = reqBuilder.build()

            if (!needsCap) {
                return chain.proceed(optimizedRequest)
            }

            val cappedWidth = Dimension.Pixels(minOf(widthPx ?: maxWidth, maxWidth))
            val cappedHeight = Dimension.Pixels(minOf(heightPx ?: maxHeight, maxHeight))
            return chain.withSize(Size(cappedWidth, cappedHeight)).proceed(optimizedRequest)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when {
            level >= TRIM_MEMORY_MODERATE || level == TRIM_MEMORY_UI_HIDDEN -> {
                imageLoaderInstance?.memoryCache?.clear()
            }
            level >= TRIM_MEMORY_RUNNING_LOW -> {
                imageLoaderInstance?.memoryCache?.clear()
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        imageLoaderInstance?.memoryCache?.clear()
    }
}
