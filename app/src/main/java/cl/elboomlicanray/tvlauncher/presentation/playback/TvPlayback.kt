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

/** Budgets cover compressed samples, not codec surfaces or the entire process. */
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
    return ExoPlayer.Builder(app, DefaultRenderersFactory(app).setEnableDecoderFallback(true))
        .setTrackSelector(selector)
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(4_000, if (lowMemory) 12_000 else 16_000, 1_200, 2_500)
                .setTargetBufferBytes((if (preview) 3 else if (lowMemory) 6 else 12) * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .setBackBuffer(0, false)
                .build()
        )
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true
        )
        .build()
}
