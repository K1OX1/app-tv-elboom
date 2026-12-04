package cl.elboomlicanray.tvlauncher.presentation.playback

import android.util.Log
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.util.concurrent.TimeUnit

data class ExtractedYoutubeStream(
    val videoUrl: String,
    val audioUrl: String? = null
)

/**
 * Extractor nativo de streams directos de YouTube (1080p MP4+M4A / HLS) mediante NewPipeExtractor.
 * Permite reproducir videos de YouTube en calidad completa directamente en Media3 ExoPlayer por hardware,
 * sin levantar Chromium WebView.
 */
object NewPipeYoutubeExtractor {

    private const val TAG = "NewPipeYoutubeExtractor"
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    @Volatile
    private var initialized = false

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    @Synchronized
    private fun ensureInitialized() {
        if (!initialized) {
            NewPipe.init(OkHttpDownloader(httpClient))
            initialized = true
        }
    }

    /**
     * Extrae el mejor stream disponible hasta 1080p Full HD (videoOnly MP4 + audio M4A, HLS, o muxed MP4).
     */
    fun extractBestStream(youtubeUrl: String, maxHeight: Int = 1080): ExtractedYoutubeStream? {
        return try {
            ensureInitialized()
            val info = StreamInfo.getInfo(ServiceList.YouTube, youtubeUrl)

            // 1. Preferir par 1080p MP4 (H.264) + audio M4A (AAC) para máxima calidad nativa en ExoPlayer
            val bestVideoOnly = info.videoOnlyStreams
                .filter { it.format == MediaFormat.MPEG_4 && !it.content.isNullOrBlank() && it.height in 1..maxHeight }
                .sortedByDescending { it.height }
                .firstOrNull()

            val bestAudio = info.audioStreams
                .filter { (it.format == MediaFormat.M4A || it.format == MediaFormat.MPEG_4) && !it.content.isNullOrBlank() }
                .sortedByDescending { it.averageBitrate }
                .firstOrNull()
                ?: info.audioStreams.firstOrNull { !it.content.isNullOrBlank() }

            if (bestVideoOnly != null && bestAudio != null && bestVideoOnly.height >= 720) {
                Log.i(TAG, "Stream Full HD extraído: ${bestVideoOnly.height}p MP4 + audio ${bestAudio.averageBitrate}kbps")
                return ExtractedYoutubeStream(
                    videoUrl = bestVideoOnly.content!!,
                    audioUrl = bestAudio.content!!
                )
            }

            // 2. Fallback a HLS (adaptativo hasta 1080p)
            val hls = info.hlsUrl
            if (!hls.isNullOrBlank()) {
                Log.i(TAG, "Stream HLS adaptativo extraído para ExoPlayer")
                return ExtractedYoutubeStream(videoUrl = hls)
            }

            // 3. Fallback a stream MP4 combinado (720p/360p)
            val muxedMp4 = info.videoStreams
                .filter { !it.isVideoOnly && it.format == MediaFormat.MPEG_4 && !it.content.isNullOrBlank() }
                .sortedByDescending { it.height }
                .firstOrNull { it.height in 1..maxHeight }
                ?: info.videoStreams.firstOrNull { !it.isVideoOnly && !it.content.isNullOrBlank() }

            muxedMp4?.content?.let {
                Log.i(TAG, "Stream MP4 combinado extraído: ${muxedMp4.height}p")
                ExtractedYoutubeStream(videoUrl = it)
            }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo extraer stream nativo de YouTube, se usará fallback WebView: ${e.message}")
            null
        }
    }

    private class OkHttpDownloader(private val client: OkHttpClient) : Downloader() {
        override fun execute(request: Request): Response {
            val builder = okhttp3.Request.Builder()
                .url(request.url())
                .header("User-Agent", USER_AGENT)

            for ((key, values) in request.headers()) {
                for (value in values) {
                    builder.addHeader(key, value)
                }
            }

            val dataToSend = request.dataToSend()
            when (request.httpMethod().uppercase()) {
                "POST", "PUT", "PATCH" -> {
                    val body = (dataToSend ?: ByteArray(0)).toRequestBody(
                        request.headers()["Content-Type"]?.firstOrNull()?.toMediaTypeOrNull()
                    )
                    builder.method(request.httpMethod(), body)
                }
                else -> builder.get()
            }

            client.newCall(builder.build()).execute().use { res ->
                if (res.code == 429) {
                    throw ReCaptchaException("reCaptcha Challenge requested", request.url())
                }
                val bodyStr = res.body?.string().orEmpty()
                val headersMap = res.headers.toMultimap()
                return Response(
                    res.code,
                    res.message,
                    headersMap,
                    bodyStr,
                    res.request.url.toString()
                )
            }
        }
    }
}
