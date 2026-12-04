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

/**
 * Aplicación principal con Hilt y configuración optimizada de Coil para TV.
 *
 * Optimizaciones quirúrgicas para Android TV de 1GB-2GB RAM:
 * 1. Caché en memoria limitado a 8/16 MiB para prevenir OOM ante decodificación de galerías HD.
 * 2. RGB_565 forzado para reducir consumo de RAM por píxel en un 50% frente a ARGB_8888.
 * 3. Purga agresiva en onTrimMemory ante TRIM_MEMORY_UI_HIDDEN (ej. cuando se abre Zapping/Netflix),
 *    permitiendo que las apps de streaming externas dispongan de toda la memoria física del TV.
 * 4. Aislamiento seguro del proceso `:video` (sufijo WebView en Android 9+ y arranque liviano sin Firebase).
 */
@HiltAndroidApp
class TvLauncherApp : Application(), ImageLoaderFactory {

    private var imageLoaderInstance: ImageLoader? = null

    override fun onCreate() {
        super.onCreate()

        val processName = resolveCurrentProcessName()
        if (processName.endsWith(":video")) {
            // Requerido en Android 9+ (API 28+) para evitar crash fatal si WebView se usa como fallback en :video
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    WebView.setDataDirectorySuffix("video")
                } catch (_: Throwable) {}
            }
            // No inicializar Firebase ni tareas de launcher en el proceso efímero de video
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
        val loader = ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizeBytes(if (lowRam) 8 * 1024 * 1024 else 16 * 1024 * 1024)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(32L * 1024L * 1024L)
                    .build()
            }
            .components {
                // Máximo 1280x720 (HD) en memoria: suficiente para fondos/tarjetas en TV sin saturar RAM/VRAM
                add(MaxResolutionInterceptor(maxWidth = 1280, maxHeight = 720))
            }
            .crossfade(false)
            .allowHardware(false)
            .allowRgb565(true) // Reduce el consumo de RAM de imágenes a la mitad (2 bytes por pixel)
            .respectCacheHeaders(false) // Cacheo agresivo para evitar llamadas de red repetitivas
            .build()
        imageLoaderInstance = loader
        return loader
    }

    /**
     * Limita la decodificación de todas las imágenes de la app a un máximo de 1920x1080 (Full HD),
     * evitando decodificar fotos 4K/8K crudas que consumen demasiada RAM y traban la interfaz.
     */
    private class MaxResolutionInterceptor(
        private val maxWidth: Int,
        private val maxHeight: Int
    ) : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val size = chain.size
            val widthPx = (size.width as? Dimension.Pixels)?.px
            val heightPx = (size.height as? Dimension.Pixels)?.px

            val needsCap = widthPx == null || heightPx == null || widthPx > maxWidth || heightPx > maxHeight
            if (!needsCap) {
                return chain.proceed(chain.request)
            }

            val cappedWidth = Dimension.Pixels(minOf(widthPx ?: maxWidth, maxWidth))
            val cappedHeight = Dimension.Pixels(minOf(heightPx ?: maxHeight, maxHeight))
            val optimizedRequest = chain.request.newBuilder()
                .precision(Precision.INEXACT)
                .build()

            return chain.withSize(Size(cappedWidth, cappedHeight)).proceed(optimizedRequest)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when {
            level >= TRIM_MEMORY_MODERATE || level == TRIM_MEMORY_UI_HIDDEN -> {
                // Liberar toda la memoria de imágenes cuando el launcher pasa a segundo plano
                // (ej. el huésped está viendo TV en Zapping o una película en Netflix)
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
