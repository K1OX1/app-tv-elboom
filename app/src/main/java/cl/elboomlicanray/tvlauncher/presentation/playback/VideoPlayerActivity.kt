package cl.elboomlicanray.tvlauncher.presentation.playback

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Process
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
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView

/**
 * Reproductor de video dedicado en proceso aislado (`:video`).
 *
 * Ventajas en TV Boxes de baja potencia (1-2 GB RAM):
 * 1. Aísla completamente la memoria de Chromium/ExoPlayer fuera del proceso principal del launcher.
 * 2. Al presionar Atrás, destruye el proceso `:video` y devuelve el 100% de la RAM al sistema.
 * 3. Cero sobrecarga de Compose/Dialogs: usa vistas nativas puras sobre fondo negro.
 * 4. Mantiene al usuario 100% dentro de El Boom (sin abrir la app externa de YouTube).
 */
@OptIn(UnstableApi::class)
class VideoPlayerActivity : Activity() {

    companion object {
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_VIDEO_URL = "extra_video_url"

        fun launch(context: Context, title: String, videoUrl: String) {
            val intent = Intent(context, VideoPlayerActivity::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_VIDEO_URL, videoUrl)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
        }

        private fun extractYoutubeVideoId(url: String): String? {
            if (url.isBlank()) return null
            val pattern = ".*(?:youtu.be/|v/|u/\\w/|embed/|watch\\?v=|&v=)([^#&?]*).*".toRegex()
            val match = pattern.find(url)
            val id = match?.groupValues?.getOrNull(1)
            return if (!id.isNullOrBlank() && id.length == 11) id else null
        }
    }

    private var webView: WebView? = null
    private var exoPlayer: ExoPlayer? = null
    private var loadingContainer: View? = null
    @Volatile
    private var isDestroyedFlag = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Video Tour" }
        val videoUrl = intent.getStringExtra(EXTRA_VIDEO_URL).orEmpty()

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
            layoutParams = FrameLayout.LayoutParams(96, 96, Gravity.CENTER).apply {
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

        setContentView(root)
        root.requestFocus()

        val youtubeId = extractYoutubeVideoId(videoUrl)
        if (youtubeId != null) {
            // Intentar extracción nativa de stream hasta 1080p Full HD para reproducir directo en ExoPlayer (sin WebView)
            Thread {
                val extracted = NewPipeYoutubeExtractor.extractBestStream(
                    "https://www.youtube.com/watch?v=$youtubeId",
                    maxHeight = 1080
                )
                runOnUiThread {
                    if (isDestroyedFlag || isFinishing) return@runOnUiThread
                    if (extracted != null) {
                        setupExoPlayer(root, extracted.videoUrl, audioUrl = extracted.audioUrl, fallbackYoutubeId = youtubeId)
                        loadingContainer?.bringToFront()
                    } else {
                        setupYoutubeWebView(root, youtubeId)
                        loadingContainer?.bringToFront()
                    }
                }
            }.start()
        } else {
            setupExoPlayer(root, videoUrl, audioUrl = null, fallbackYoutubeId = null)
            loadingContainer?.bringToFront()
        }
    }

    private fun setupYoutubeWebView(root: FrameLayout, youtubeId: String) {
        val lowRam = isLowMemoryTv(this)
        val quality = if (lowRam) "small" else "medium" // 360p en baja RAM, 480p en normal para fluidez total
        val embedUrl = "https://www.youtube.com/embed/$youtubeId" +
            "?autoplay=1&controls=0&rel=0&modestbranding=1&playsinline=1&iv_load_policy=3&fs=0&disablekb=1&vq=$quality&origin=https://elboom.cl"

        // Usar loadDataWithBaseURL("https://elboom.cl/", ...) envía el Referer/Origin requerido por YouTube y evita Error 153
        val html = """
            <!DOCTYPE html>
            <html>
            <head>
                <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
                <style>
                    * { margin: 0; padding: 0; box-sizing: border-box; }
                    html, body, iframe { width: 100%; height: 100%; background: #000; border: 0; overflow: hidden; }
                </style>
            </head>
            <body>
                <iframe src="$embedUrl" allow="autoplay; encrypted-media; fullscreen" referrerpolicy="strict-origin-when-cross-origin"></iframe>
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
                        loadingContainer?.visibility = View.GONE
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

        root.addView(wv)
        webView = wv
    }

    private fun setupExoPlayer(
        root: FrameLayout,
        videoUrl: String,
        audioUrl: String? = null,
        fallbackYoutubeId: String? = null
    ) {
        val player = createTvPlayer(this, preview = false).apply {
            if (!audioUrl.isNullOrBlank()) {
                val httpFactory = DefaultHttpDataSource.Factory()
                    .setUserAgent(NewPipeYoutubeExtractor.USER_AGENT)
                    .setAllowCrossProtocolRedirects(true)
                val videoSource = ProgressiveMediaSource.Factory(httpFactory)
                    .createMediaSource(MediaItem.fromUri(videoUrl))
                val audioSource = ProgressiveMediaSource.Factory(httpFactory)
                    .createMediaSource(MediaItem.fromUri(audioUrl))
                setMediaSource(MergingMediaSource(videoSource, audioSource))
            } else {
                setMediaItem(MediaItem.fromUri(videoUrl))
            }
            addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    loadingContainer?.visibility = View.GONE
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (fallbackYoutubeId != null) {
                        // Si el stream directo falla, liberar ExoPlayer y usar fallback WebView
                        try {
                            stop()
                            clearMediaItems()
                            release()
                        } catch (_: Exception) {}
                        exoPlayer = null
                        setupYoutubeWebView(root, fallbackYoutubeId)
                        loadingContainer?.bringToFront()
                    } else {
                        finish()
                    }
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

        val playerView = PlayerView(this).apply {
            this.player = player
            useController = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(playerView)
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
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    exoPlayer?.let { p ->
                        p.seekTo(maxOf(0L, p.currentPosition - 10_000L))
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    exoPlayer?.let { p -> if (p.isPlaying) p.pause() else p.play() }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        super.onPause()
        exoPlayer?.pause()
        webView?.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        exoPlayer?.play()
    }

    override fun onDestroy() {
        isDestroyedFlag = true
        try {
            exoPlayer?.stop()
            exoPlayer?.clearMediaItems()
            exoPlayer?.release()
        } catch (_: Exception) {}
        exoPlayer = null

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
        } catch (_: Exception) {}
        webView = null

        super.onDestroy()
        // Terminar el proceso aislado :video para liberar el 100% de la RAM de Chromium inmediatamente
        if (isFinishing) {
            Process.killProcess(Process.myPid())
        }
    }
}
