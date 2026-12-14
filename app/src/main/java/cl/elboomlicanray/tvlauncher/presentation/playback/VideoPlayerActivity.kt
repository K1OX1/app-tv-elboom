package cl.elboomlicanray.tvlauncher.presentation.playback

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView

/**
 * Reproductor de video dedicado en proceso aislado (`:video`).
 *
 * Ventajas en TV Boxes de baja potencia (1-2 GB RAM, Android 8-15):
 * 1. Aísla completamente la memoria de ExoPlayer/WebView fuera del proceso principal del launcher.
 * 2. Al presionar Atrás, destruye el proceso `:video` y devuelve el 100% de la RAM al sistema.
 * 3. Cero sobrecarga de Compose/Dialogs: vistas nativas puras sobre fondo negro con HUD animado por GPU.
 * 4. Cadena resiliente de candidatos nativos (1080p H.264 -> 720p H.264 -> HLS -> MP4 combinado -> WebView)
 *    con captura total de `Throwable` para evitar cierres inesperados en cualquier TV Box.
 */
@OptIn(UnstableApi::class)
class VideoPlayerActivity : Activity() {

    companion object {
        private const val TAG = "VideoPlayerActivity"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_VIDEO_URL = "extra_video_url"
        private const val EXTRA_PREEXTRACTED_STREAMS = "extra_preextracted_streams"

        fun launch(context: Context, title: String, videoUrl: String) {
            try {
                val ytId = extractYoutubeVideoId(videoUrl)
                val cachedStreams = if (ytId != null) {
                    NewPipeYoutubeExtractor.getCachedSerializedCandidates(
                        youtubeUrl = "https://www.youtube.com/watch?v=$ytId",
                        preferLowPower = isLowMemoryTv(context)
                    )
                } else null

                val intent = Intent(context, VideoPlayerActivity::class.java).apply {
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_VIDEO_URL, videoUrl)
                    if (!cachedStreams.isNullOrBlank()) {
                        putExtra(EXTRA_PREEXTRACTED_STREAMS, cachedStreams)
                    }
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(intent)
            } catch (t: Throwable) {
                Log.e(TAG, "Error lanzando VideoPlayerActivity", t)
            }
        }

        private fun extractYoutubeVideoId(url: String): String? {
            if (url.isBlank()) return null
            val pattern = ".*(?:youtu.be/|v/|u/\\w/|embed/|watch\\?v=|&v=)([^#&?]*).*".toRegex()
            val match = pattern.find(url)
            val id = match?.groupValues?.getOrNull(1)
            return if (!id.isNullOrBlank() && id.length == 11) id else null
        }
    }

    private var rootLayout: FrameLayout? = null
    private var webView: WebView? = null
    private var exoPlayer: ExoPlayer? = null
    private var playerView: PlayerView? = null
    private var loadingContainer: View? = null
    private var hudPill: TextView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideHudRunnable = Runnable {
        hudPill?.animate()
            ?.alpha(0f)
            ?.setDuration(260L)
            ?.withEndAction { hudPill?.visibility = View.GONE }
            ?.start()
    }

    private var activeCandidates: List<ExtractedYoutubeStream> = emptyList()
    private var currentCandidateIndex: Int = 0
    private var activeFallbackYoutubeId: String? = null
    private var activeTitle: String = "Video Tour"

    // Watchdog anti-congelamiento inicial (si los primeros segundos de un stream DASH se traban)
    private var lastWatchdogPosMs: Long = -1L
    private var startupStallStrikes: Int = 0
    private var startupNudged: Boolean = false
    private val startupWatchdogRunnable = object : Runnable {
        override fun run() {
            if (isDestroyedFlag || isFinishing) return
            val player = exoPlayer ?: return
            if (!player.playWhenReady) {
                mainHandler.postDelayed(this, 1200L)
                return
            }
            val pos = player.currentPosition
            // Si ya avanzó más de 2.5s con fluidez, desactivar watchdog (0% overhead)
            if (pos >= 2500L) {
                return
            }
            val state = player.playbackState
            if (state == Player.STATE_READY || state == Player.STATE_BUFFERING) {
                if (lastWatchdogPosMs >= 0L && pos <= lastWatchdogPosMs + 60L) {
                    startupStallStrikes++
                    if (startupStallStrikes >= 2) {
                        if (!startupNudged) {
                            // Nudge automático limpio (alinea decoder y PTS sin intervención del usuario)
                            startupNudged = true
                            startupStallStrikes = 0
                            Log.w(TAG, "Watchdog: video congelado al inicio (${pos}ms), aplicando seek de recuperación")
                            player.seekTo(maxOf(pos + 500L, 650L))
                            player.play()
                        } else {
                            // Si sigue congelado tras el nudge, pasar automáticamente al siguiente candidato
                            Log.w(TAG, "Watchdog: video sigue detenido tras nudge, cambiando al siguiente candidato")
                            startCandidateAt(currentCandidateIndex + 1)
                            return
                        }
                    }
                } else {
                    startupStallStrikes = 0
                }
                lastWatchdogPosMs = pos
            }
            mainHandler.postDelayed(this, 1100L)
        }
    }

    @Volatile
    private var isDestroyedFlag = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Video Tour" }
        val videoUrl = intent.getStringExtra(EXTRA_VIDEO_URL).orEmpty()
        activeTitle = title

        if (videoUrl.isBlank()) {
            finish()
            return
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isFocusable = true
            isFocusableInTouchMode = true
        }
        rootLayout = root

        // Indicador minimalista de carga
        val loaderBox = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val spinner = ProgressBar(this).apply {
            isIndeterminate = true
            layoutParams = FrameLayout.LayoutParams(92, 92, Gravity.CENTER).apply {
                bottomMargin = 48
            }
        }
        val label = TextView(this).apply {
            text = "$title · Cargando…"
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                topMargin = 56
            }
        }
        loaderBox.addView(spinner)
        loaderBox.addView(label)
        root.addView(loaderBox)
        loadingContainer = loaderBox

        // HUD flotante ultra-liviano para feedback de control remoto (pausa/adelantar/calidad)
        val density = resources.displayMetrics.density
        val pillBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f * density
            setColor(Color.argb(190, 8, 16, 30))
            setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(95, 0, 229, 255))
        }
        val pill = TextView(this).apply {
            background = pillBg
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(
                (18f * density).toInt(),
                (9f * density).toInt(),
                (18f * density).toInt(),
                (9f * density).toInt()
            )
            alpha = 0f
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = (34f * density).toInt()
            }
        }
        root.addView(pill)
        hudPill = pill

        setContentView(root)
        root.requestFocus()

        val youtubeId = extractYoutubeVideoId(videoUrl)
        activeFallbackYoutubeId = youtubeId
        val preExtracted = NewPipeYoutubeExtractor.deserializeCandidates(
            intent.getStringExtra(EXTRA_PREEXTRACTED_STREAMS)
        )

        if (preExtracted.isNotEmpty()) {
            activeCandidates = preExtracted
            currentCandidateIndex = 0
            startCandidateAt(0)
        } else if (youtubeId != null) {
            val lowRam = isLowMemoryTv(this)
            Thread({
                val candidates = try {
                    NewPipeYoutubeExtractor.extractStreamCandidates(
                        youtubeUrl = "https://www.youtube.com/watch?v=$youtubeId",
                        maxHeight = 1080,
                        preferLowPower = lowRam
                    )
                } catch (t: Throwable) {
                    Log.e(TAG, "Fallo inesperado extrayendo candidatos YouTube", t)
                    emptyList()
                }

                runOnUiThread {
                    if (isDestroyedFlag || isFinishing) return@runOnUiThread
                    if (candidates.isNotEmpty()) {
                        activeCandidates = candidates
                        currentCandidateIndex = 0
                        startCandidateAt(0)
                    } else {
                        setupYoutubeWebView(root, youtubeId)
                    }
                }
            }, "elboom-yt-extract").start()
        } else {
            activeCandidates = listOf(ExtractedYoutubeStream(videoUrl = videoUrl, label = "HD"))
            currentCandidateIndex = 0
            startCandidateAt(0)
        }
    }

    private fun hideLoaderSmoothly() {
        val loader = loadingContainer ?: return
        if (loader.visibility != View.VISIBLE) return
        loader.animate()
            .alpha(0f)
            .setDuration(220L)
            .withEndAction {
                loader.visibility = View.GONE
                loader.alpha = 1f
            }
            .start()
    }

    private fun showHudMessage(message: String, durationMs: Long = 2200L) {
        val pill = hudPill ?: return
        if (isDestroyedFlag || isFinishing) return
        mainHandler.removeCallbacks(hideHudRunnable)
        pill.text = message
        pill.bringToFront()
        if (pill.visibility != View.VISIBLE) {
            pill.alpha = 0f
            pill.visibility = View.VISIBLE
        }
        pill.animate().cancel()
        pill.animate().alpha(1f).setDuration(140L).start()
        mainHandler.postDelayed(hideHudRunnable, durationMs)
    }

    private fun startCandidateAt(index: Int) {
        val root = rootLayout ?: return
        if (isDestroyedFlag || isFinishing) return

        releaseExoPlayerAndView()

        if (index >= activeCandidates.size) {
            val fallbackId = activeFallbackYoutubeId
            if (fallbackId != null) {
                setupYoutubeWebView(root, fallbackId)
            } else {
                finish()
            }
            return
        }

        currentCandidateIndex = index
        val candidate = activeCandidates[index]
        setupExoPlayer(root, candidate)
    }

    private fun releaseExoPlayerAndView() {
        mainHandler.removeCallbacks(startupWatchdogRunnable)
        lastWatchdogPosMs = -1L
        startupStallStrikes = 0
        startupNudged = false

        try {
            playerView?.player = null
            playerView?.let { pv -> (pv.parent as? ViewGroup)?.removeView(pv) }
        } catch (_: Throwable) {}
        playerView = null

        try {
            exoPlayer?.stop()
            exoPlayer?.clearMediaItems()
            exoPlayer?.release()
        } catch (_: Throwable) {}
        exoPlayer = null
    }

    private fun setupYoutubeWebView(root: FrameLayout, youtubeId: String) {
        try {
            val lowRam = isLowMemoryTv(this)
            val quality = if (lowRam) "medium" else "hd720"
            val embedUrl = "https://www.youtube.com/embed/$youtubeId" +
                "?autoplay=1&controls=0&rel=0&modestbranding=1&playsinline=1&iv_load_policy=3&fs=0&disablekb=1&cc_load_policy=0&hl=es&cc_lang_pref=es&persist_hl=1&enablejsapi=1&vq=$quality&origin=https://elboom.cl"

            // Usar loadDataWithBaseURL("https://elboom.cl/", ...) envía el Referer/Origin requerido por YouTube y evita Error 153
            val html = """
                <!DOCTYPE html>
                <html lang="es">
                <head>
                    <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
                    <style>
                        * { margin: 0; padding: 0; box-sizing: border-box; }
                        html, body, iframe { width: 100%; height: 100%; background: #000; border: 0; overflow: hidden; }
                        .ytp-caption-window-container, .captions-text { display: none !important; opacity: 0 !important; }
                    </style>
                </head>
                <body>
                    <iframe id="ytplayer" src="$embedUrl" allow="autoplay; encrypted-media; fullscreen" referrerpolicy="strict-origin-when-cross-origin"></iframe>
                </body>
                </html>
            """.trimIndent()

            val wv = WebView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(Color.BLACK)
                isFocusable = false
                isFocusableInTouchMode = false
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    allowFileAccess = false
                    allowContentAccess = false
                    setSupportZoom(false)
                    builtInZoomControls = false
                    displayZoomControls = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    cacheMode = WebSettings.LOAD_NO_CACHE
                }
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        loadingContainer?.postDelayed({
                            if (!isDestroyedFlag && !isFinishing) {
                                hideLoaderSmoothly()
                                showHudMessage("$activeTitle · Atrás para salir", 2600L)
                            }
                        }, 700)
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: android.webkit.RenderProcessGoneDetail?
                    ): Boolean {
                        finish()
                        return true
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val uri = request?.url ?: return false
                        val host = uri.host.orEmpty()
                        val allowed = listOf("youtube.com", "youtube-nocookie.com", "googlevideo.com", "ytimg.com")
                            .any { host == it || host.endsWith(".$it") }
                        return !allowed && uri.toString() != "about:blank"
                    }
                }
                loadDataWithBaseURL("https://elboom.cl/", html, "text/html", "UTF-8", null)
            }

            root.addView(wv, 0)
            webView = wv
            loadingContainer?.bringToFront()
            hudPill?.bringToFront()
        } catch (t: Throwable) {
            Log.e(TAG, "No se pudo inicializar WebView fallback en :video", t)
            finish()
        }
    }

    private fun setupExoPlayer(
        root: FrameLayout,
        candidate: ExtractedYoutubeStream
    ) {
        try {
            val httpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(NewPipeYoutubeExtractor.USER_AGENT)
                .setDefaultRequestProperties(mapOf("Accept-Language" to "es-419,es;q=0.9"))
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10_000)
                .setReadTimeoutMs(12_000)

            val player = createTvPlayer(this, preview = false).apply {
                when {
                    !candidate.audioUrl.isNullOrBlank() -> {
                        val videoSource = ProgressiveMediaSource.Factory(httpFactory)
                            .createMediaSource(MediaItem.fromUri(candidate.videoUrl))
                        val audioSource = ProgressiveMediaSource.Factory(httpFactory)
                            .createMediaSource(MediaItem.fromUri(candidate.audioUrl))
                        // adjustPeriodTimeOffsets = true y clipDurations = true alinean PTS inicial
                        // entre video y audio DASH de YouTube para evitar freeze en los primeros segundos
                        setMediaSource(MergingMediaSource(true, true, videoSource, audioSource))
                    }
                    candidate.isHls || candidate.videoUrl.contains(".m3u8", ignoreCase = true) -> {
                        val hlsSource = HlsMediaSource.Factory(httpFactory)
                            .createMediaSource(MediaItem.fromUri(candidate.videoUrl))
                        setMediaSource(hlsSource)
                    }
                    else -> {
                        val mediaSource = DefaultMediaSourceFactory(httpFactory)
                            .createMediaSource(MediaItem.fromUri(candidate.videoUrl))
                        setMediaSource(mediaSource)
                    }
                }

                addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        hideLoaderSmoothly()
                        val qualitySuffix = if (candidate.label.isNotBlank()) " · ${candidate.label}" else ""
                        showHudMessage("$activeTitle$qualitySuffix · Atrás para salir", 2600L)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        Log.w(
                            TAG,
                            "Error ExoPlayer en candidato #$currentCandidateIndex (${candidate.label}): ${error.errorCodeName}",
                            error
                        )
                        if (isDestroyedFlag || isFinishing) return
                        // Probar automáticamente el siguiente candidato nativo (720p -> HLS -> MP4) antes de WebView
                        startCandidateAt(currentCandidateIndex + 1)
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) {
                            finish()
                        }
                    }
                })
                prepare()
                playWhenReady = true
            }
            exoPlayer = player
            // Activar watchdog liviano solo para los primeros segundos de arranque
            mainHandler.removeCallbacks(startupWatchdogRunnable)
            lastWatchdogPosMs = -1L
            startupStallStrikes = 0
            startupNudged = false
            mainHandler.postDelayed(startupWatchdogRunnable, 1300L)

            val pv = PlayerView(this).apply {
                this.player = player
                useController = false
                keepScreenOn = true
                subtitleView?.visibility = View.GONE
                setShutterBackgroundColor(Color.BLACK)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            playerView = pv
            root.addView(pv, 0)
            loadingContainer?.bringToFront()
            hudPill?.bringToFront()
        } catch (t: Throwable) {
            Log.e(TAG, "Excepción inicializando ExoPlayer para candidato #$currentCandidateIndex", t)
            startCandidateAt(currentCandidateIndex + 1)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_ESCAPE -> {
                    finish()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    exoPlayer?.let { p ->
                        val dur = if (p.duration > 0L) p.duration else Long.MAX_VALUE
                        p.seekTo(minOf(maxOf(0L, dur - 1000L), p.currentPosition + 10_000L))
                        showHudMessage("⏩ +10s")
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    exoPlayer?.let { p ->
                        p.seekTo(maxOf(0L, p.currentPosition - 10_000L))
                        showHudMessage("⏪ -10s")
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    exoPlayer?.let { p ->
                        if (p.isPlaying) {
                            p.pause()
                            showHudMessage("⏸ Pausado", 3200L)
                        } else {
                            p.play()
                            showHudMessage("▶ Reproduciendo")
                        }
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        super.onPause()
        try {
            exoPlayer?.pause()
            webView?.onPause()
        } catch (_: Throwable) {}
    }

    override fun onResume() {
        super.onResume()
        try {
            webView?.onResume()
            exoPlayer?.play()
        } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        isDestroyedFlag = true
        mainHandler.removeCallbacksAndMessages(null)
        releaseExoPlayerAndView()

        try {
            webView?.apply {
                stopLoading()
                loadUrl("about:blank")
                clearHistory()
                clearCache(true)
                clearFormData()
                removeAllViews()
                (parent as? ViewGroup)?.removeView(this)
                destroy()
            }
        } catch (_: Throwable) {}
        webView = null

        super.onDestroy()
        // Terminar el proceso aislado :video para liberar el 100% de la RAM inmediatamente
        if (isFinishing) {
            Process.killProcess(Process.myPid())
        }
    }
}
