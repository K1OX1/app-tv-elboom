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
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.concurrent.TimeUnit

data class ExtractedYoutubeStream(
    val videoUrl: String,
    val audioUrl: String? = null,
    val isHls: Boolean = false,
    val label: String = ""
)

/**
 * Extractor nativo de streams directos de YouTube (1080p/720p H.264 MP4+M4A, HLS o MP4 combinado)
 * mediante NewPipeExtractor.
 *
 * Optimizado para compatibilidad universal en Android TV Boxes (Android 8 a 15):
 * - Prioriza H.264 (`avc1`) y descarta AV1 (`av01`) en videoOnly para evitar crashes de codec
 *   en TV Boxes sin decodificador AV1 por hardware.
 * - Entrega una cadena ordenada de candidatos de respaldo (1080p -> 720p -> HLS -> MP4 combinado)
 *   para que ExoPlayer siempre reproduzca por hardware sin caer a WebView salvo último recurso.
 * - Captura `Throwable` (no solo `Exception`) para garantizar cero cierres inesperados.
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

    private fun VideoStream.isAvcH264(): Boolean {
        val c = codec.orEmpty().lowercase()
        return c.startsWith("avc1") || c.startsWith("h264") || c.contains("avc")
    }

    private fun VideoStream.isAv1(): Boolean {
        val c = codec.orEmpty().lowercase()
        return c.startsWith("av01") || c.contains("av1")
    }

    private fun pickBestVideoOnly(
        streams: List<VideoStream>,
        minHeight: Int,
        maxHeight: Int,
        preferLowPower: Boolean
    ): VideoStream? {
        val eligible = streams.filter {
            it.format == MediaFormat.MPEG_4 &&
                !it.content.isNullOrBlank() &&
                !it.isAv1() &&
                it.height in minHeight..maxHeight
        }
        if (eligible.isEmpty()) return null

        // Preferir H.264 (avc1) universalmente decodificado por hardware en TV Boxes
        val h264 = eligible.filter { it.isAvcH264() }.ifEmpty { eligible }

        return h264.sortedWith(
            compareByDescending<VideoStream> { it.height }
                // En TV Boxes de baja potencia (1-2 GB RAM), preferir <= 30fps para fluidez 100% estable
                .thenByDescending { if (preferLowPower) (if (it.fps in 1..30) 1 else 0) else 0 }
                .thenBy { if (preferLowPower) it.fps.coerceAtLeast(0) else -it.fps.coerceAtLeast(0) }
        ).firstOrNull()
    }

    /**
     * Extrae una lista ordenada de candidatos nativos para ExoPlayer:
     * 1. 1080p H.264 MP4 + M4A
     * 2. 720p H.264 MP4 + M4A (si la TV Box rechaza 1080p)
     * 3. HLS adaptativo
     * 4. MP4 progresivo combinado (720p/360p, cero overhead de merge)
     */
    fun extractStreamCandidates(
        youtubeUrl: String,
        maxHeight: Int = 1080,
        preferLowPower: Boolean = false
    ): List<ExtractedYoutubeStream> {
        return try {
            ensureInitialized()
            val info = StreamInfo.getInfo(ServiceList.YouTube, youtubeUrl)
            val candidates = ArrayList<ExtractedYoutubeStream>(4)
            val seenUrls = HashSet<String>()

            fun addCandidate(candidate: ExtractedYoutubeStream) {
                val key = "${candidate.videoUrl}|${candidate.audioUrl.orEmpty()}"
                if (seenUrls.add(key)) {
                    candidates.add(candidate)
                }
            }

            val bestAudio = info.audioStreams
                .filter { (it.format == MediaFormat.M4A || it.format == MediaFormat.MPEG_4) && !it.content.isNullOrBlank() }
                .sortedByDescending { it.averageBitrate }
                .firstOrNull()
                ?: info.audioStreams.firstOrNull { !it.content.isNullOrBlank() }

            if (bestAudio != null) {
                // 1. 1080p H.264 MP4 + M4A
                val fullHd = pickBestVideoOnly(
                    streams = info.videoOnlyStreams,
                    minHeight = 900,
                    maxHeight = maxHeight,
                    preferLowPower = preferLowPower
                )
                if (fullHd != null) {
                    Log.i(TAG, "Candidato Full HD: ${fullHd.height}p ${fullHd.fps}fps (${fullHd.codec}) + audio ${bestAudio.averageBitrate}kbps")
                    addCandidate(
                        ExtractedYoutubeStream(
                            videoUrl = fullHd.content!!,
                            audioUrl = bestAudio.content!!,
                            label = "${fullHd.height}p HD"
                        )
                    )
                }

                // 2. 720p H.264 MP4 + M4A como respaldo nativo de menor carga de decoder
                val hd720 = pickBestVideoOnly(
                    streams = info.videoOnlyStreams,
                    minHeight = 480,
                    maxHeight = minOf(720, maxHeight),
                    preferLowPower = true
                )
                if (hd720 != null) {
                    Log.i(TAG, "Candidato HD 720p: ${hd720.height}p ${hd720.fps}fps (${hd720.codec}) + audio ${bestAudio.averageBitrate}kbps")
                    addCandidate(
                        ExtractedYoutubeStream(
                            videoUrl = hd720.content!!,
                            audioUrl = bestAudio.content!!,
                            label = "${hd720.height}p HD"
                        )
                    )
                }
            }

            // 3. HLS adaptativo (si YouTube lo provee)
            val hls = info.hlsUrl
            if (!hls.isNullOrBlank()) {
                Log.i(TAG, "Candidato HLS adaptativo agregado")
                addCandidate(
                    ExtractedYoutubeStream(
                        videoUrl = hls,
                        isHls = true,
                        label = "HLS HD"
                    )
                )
            }

            // 4. MP4 progresivo combinado (un solo stream video+audio, máxima compatibilidad universal)
            val muxedMp4 = info.videoStreams
                .filter { !it.isVideoOnly && it.format == MediaFormat.MPEG_4 && !it.isAv1() && !it.content.isNullOrBlank() }
                .sortedByDescending { it.height }
                .firstOrNull { it.height in 1..maxHeight }
                ?: info.videoStreams.firstOrNull { !it.isVideoOnly && !it.isAv1() && !it.content.isNullOrBlank() }

            muxedMp4?.content?.let { url ->
                Log.i(TAG, "Candidato MP4 combinado agregado: ${muxedMp4.height}p")
                addCandidate(
                    ExtractedYoutubeStream(
                        videoUrl = url,
                        label = "${muxedMp4.height}p"
                    )
                )
            }

            candidates
        } catch (t: Throwable) {
            Log.w(TAG, "No se pudo extraer stream nativo de YouTube, se usará fallback WebView: ${t.javaClass.simpleName}: ${t.message}")
            emptyList()
        }
    }

    /**
     * Extrae el mejor stream disponible hasta 1080p Full HD.
     */
    fun extractBestStream(
        youtubeUrl: String,
        maxHeight: Int = 1080,
        preferLowPower: Boolean = false
    ): ExtractedYoutubeStream? {
        return extractStreamCandidates(youtubeUrl, maxHeight, preferLowPower).firstOrNull()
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
