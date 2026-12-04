package cl.elboomlicanray.tvlauncher.presentation.playback

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector

fun isLowMemoryTv(context: Context): Boolean {
    return try {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return true
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        manager.isLowRamDevice || memory.totalMem <= 2L * 1024 * 1024 * 1024
    } catch (_: Throwable) {
        true
    }
}

/**
 * Crea un ExoPlayer optimizado para Android TV / TV Boxes (1-2 GB RAM):
 * - En `preview = true` (Live TV miniatura en Home): límite estricto 480p 30fps / 3 MB.
 * - En `preview = false` (Video Tour Full HD): `prioritizeTimeOverSizeThresholds = true`
 *   y `bufferForPlaybackMs = 600ms` para arranque instantáneo sin inanición de audio/video
 *   en `MergingMediaSource` (causa común de congelamiento en los primeros segundos).
 */
@OptIn(UnstableApi::class)
fun createTvPlayer(context: Context, preview: Boolean = false): ExoPlayer {
    val app = context.applicationContext
    val lowMemory = isLowMemoryTv(app)
    val selector = DefaultTrackSelector(app).apply {
        parameters = buildUponParameters()
            .setMaxVideoSize(if (preview) 854 else 1920, if (preview) 480 else 1080)
            .setMaxVideoFrameRate(if (preview || lowMemory) 30 else 60)
            .setMaxVideoBitrate(if (preview) 1_000_000 else if (lowMemory) 5_000_000 else 8_000_000)
            .setPreferredAudioLanguage("spa")
            .build()
    }

    val loadControl = if (preview) {
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(4_000, 10_000, 1_200, 2_500)
            .setTargetBufferBytes(3 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .setBackBuffer(0, false)
            .build()
    } else {
        DefaultLoadControl.Builder()
            // Arranque ultra-rápido (600ms) y tope por tiempo (10s baja RAM / 16s normal)
            // para evitar que el video llene el byte-cap y congele el audio al inicio de MergingMediaSource
            .setBufferDurationsMs(
                /* minBufferMs = */ 2_500,
                /* maxBufferMs = */ if (lowMemory) 10_000 else 16_000,
                /* bufferForPlaybackMs = */ 600,
                /* bufferForPlaybackAfterRebufferMs = */ 1_200
            )
            .setTargetBufferBytes(C.LENGTH_UNSET)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(0, false)
            .build()
    }

    return ExoPlayer.Builder(app, DefaultRenderersFactory(app).setEnableDecoderFallback(true))
        .setTrackSelector(selector)
        .setLoadControl(loadControl)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true
        )
        .build()
}
