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
 * - En `preview = true`: límite 480p 30fps / 3 MB.
 * - En `preview = false`: audio bloqueado en Español / Original (`es`, `es-419`, `spa`) y
 *   subtítulos (`C.TRACK_TYPE_TEXT`) completamente desactivados para evitar traducciones automáticas.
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
            .setPreferredAudioLanguages("es", "es-419", "es-ES", "es-CL", "spa", "und")
            .setPreferredAudioRoleFlags(C.ROLE_FLAG_MAIN)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .setSelectUndeterminedTextLanguage(false)
            .setIgnoredTextSelectionFlags(
                C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_AUTOSELECT or C.SELECTION_FLAG_FORCED
            )
            .build()
    }

    val loadControl = if (preview) {
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 2_000,
                /* maxBufferMs = */ 6_000,
                /* bufferForPlaybackMs = */ 400,
                /* bufferForPlaybackAfterRebufferMs = */ 900
            )
            .setTargetBufferBytes(3 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(0, false)
            .build()
    } else {
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 3_000,
                /* maxBufferMs = */ if (lowMemory) 12_000 else 20_000,
                /* bufferForPlaybackMs = */ 500,
                /* bufferForPlaybackAfterRebufferMs = */ 1_000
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
