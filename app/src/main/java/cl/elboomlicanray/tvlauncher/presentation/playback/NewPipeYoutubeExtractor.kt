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
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ExtractedYoutubeStream(
    val videoUrl: String,
    val audioUrl: String? = null,
    val isHls: Boolean = false,
    val label: String = ""
)

/**
 * Extractor nativo de streams directos de YouTube (1080p/720p/480p H.264 MP4+M4A, MP4 combinado, HLS)
 * mediante NewPipeExtractor, optimizado para Android TV:
 *
 * - Configurado en español / Chile (`Localization("es", "CL")`, `ContentCountry("CL")`).
 * - Selección estricta de pista de audio: prioriza audio Original o Español y evita doblajes automáticos
 *   al inglés u otros idiomas cuando el audio original/español está disponible.
 * - Descarta AV1 (`av01`) y prioriza H.264 (`avc1`) decodificado por hardware en cualquier TV Box.
 * - Caché en memoria (15 min) + serialización rápida para arranque instantáneo al reproducir.
 */
object NewPipeYoutubeExtractor {

    private const val TAG = "NewPipeYoutubeExtractor"
    private const val CACHE_TTL_MS = 15 * 60 * 1000L

    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    private data class CachedCandidates(
        val candidates: List<ExtractedYoutubeStream>,
        val timestampMs: Long
    )

    private val extractionCache = ConcurrentHashMap<String, CachedCandidates>()

    @Volatile
    private var initialized = false

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .followRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    @Synchronized
    private fun ensureInitialized() {
        if (!initialized) {
            NewPipe.init(
                OkHttpDownloader(httpClient),
                Localization("es", "CL"),
                ContentCountry("CL")
            )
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

        val h264 = eligible.filter { it.isAvcH264() }.ifEmpty { eligible }

        return h264.sortedWith(
            compareByDescending<VideoStream> { it.height }
                .thenByDescending { if (preferLowPower) (if (it.fps in 1..30) 1 else 0) else 0 }
                .thenBy { if (preferLowPower) it.fps.coerceAtLeast(0) else -it.fps.coerceAtLeast(0) }
        ).firstOrNull()
    }

    internal fun computeAudioPreferenceScore(
        localeLanguage: String?,
        trackName: String?,
        trackType: AudioTrackType?,
        isM4aContainer: Boolean,
        averageBitrate: Int
    ): Int {
        val lang = localeLanguage.orEmpty().lowercase()
        val name = trackName.orEmpty().lowercase()

        val isSpanish = lang == "es" || name.contains("español") || name.contains("spanish")
        val isOriginal = trackType == AudioTrackType.ORIGINAL || name.contains("original")
        val isForeignDub = !isSpanish && (
            trackType == AudioTrackType.DUBBED ||
                trackType == AudioTrackType.DESCRIPTIVE ||
                trackType == AudioTrackType.SECONDARY ||
                (lang.isNotBlank() && lang != "es")
            )

        val languageTier = when {
            isOriginal && isSpanish -> 4000
            isOriginal -> 3500 // Versión original del video antes que cualquier doblaje
            isSpanish -> 3000  // Pista en español cuando original es otro idioma
            !isForeignDub -> 2000 // Videos estándar de una sola pista sin idioma etiquetado
            else -> 0 // Doblaje extranjero / inglés autogenerado
        }
        val containerBonus = if (isM4aContainer) 200 else 0
        val bitrateBonus = averageBitrate.coerceIn(0, 512) / 8
        return languageTier + containerBonus + bitrateBonus
    }

    /**
     * Asigna prioridad estricta a pistas en Español o Audio Original para evitar que YouTube
     * seleccione doblajes automáticos al inglés u otros idiomas por mayor bitrate.
     */
    internal fun scoreAudioStream(stream: AudioStream): Int {
        return computeAudioPreferenceScore(
            localeLanguage = stream.audioLocale?.language,
            trackName = stream.audioTrackName,
            trackType = stream.audioTrackType,
            isM4aContainer = stream.format == MediaFormat.M4A || stream.format == MediaFormat.MPEG_4,
            averageBitrate = stream.averageBitrate
        )
    }

    private fun pickPreferredAudio(streams: List<AudioStream>): AudioStream? {
        return streams
            .filter { !it.content.isNullOrBlank() }
            .maxByOrNull { scoreAudioStream(it) }
    }

    fun getCachedSerializedCandidates(youtubeUrl: String, preferLowPower: Boolean): String? {
        val cacheKey = "$youtubeUrl|$preferLowPower"
        val cached = extractionCache[cacheKey] ?: return null
        if (System.currentTimeMillis() - cached.timestampMs > CACHE_TTL_MS || cached.candidates.isEmpty()) {
            return null
        }
        return serializeCandidates(cached.candidates)
    }

    fun serializeCandidates(candidates: List<ExtractedYoutubeStream>): String {
        val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8") }
        return candidates.joinToString("\n") { c ->
            listOf(
                enc(c.videoUrl),
                enc(c.audioUrl.orEmpty()),
                if (c.isHls) "1" else "0",
                enc(c.label)
            ).joinToString("|")
        }
    }

    fun deserializeCandidates(raw: String?): List<ExtractedYoutubeStream> {
        if (raw.isNullOrBlank()) return emptyList()
        val dec = { s: String -> java.net.URLDecoder.decode(s, "UTF-8") }
        return try {
            raw.lineSequence().mapNotNull { line ->
                if (line.isBlank()) return@mapNotNull null
                val parts = line.split("|")
                if (parts.size < 4) return@mapNotNull null
                val videoUrl = dec(parts[0])
                if (videoUrl.isBlank()) return@mapNotNull null
                val audioUrl = dec(parts[1]).takeIf { it.isNotBlank() }
                val isHls = parts[2] == "1"
                val label = dec(parts[3])
                ExtractedYoutubeStream(
                    videoUrl = videoUrl,
                    audioUrl = audioUrl,
                    isHls = isHls,
                    label = label
                )
            }.toList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Extrae una lista ordenada de candidatos nativos para ExoPlayer:
     * 1. 1080p H.264 MP4 + M4A (Original o Español, sin subtítulos)
     * 2. 720p H.264 MP4 + M4A
     * 3. 480p H.264 MP4 + M4A (respaldo rápido si Wi-Fi de cabaña es lento)
     * 4. MP4 progresivo combinado
     * 5. HLS adaptativo (último candidato nativo antes de WebView; ExoPlayer fuerza texto OFF)
     */
    fun extractStreamCandidates(
        youtubeUrl: String,
        maxHeight: Int = 1080,
        preferLowPower: Boolean = false
    ): List<ExtractedYoutubeStream> {
        val cacheKey = "$youtubeUrl|$preferLowPower"
        val existing = extractionCache[cacheKey]
        if (existing != null && System.currentTimeMillis() - existing.timestampMs <= CACHE_TTL_MS && existing.candidates.isNotEmpty()) {
            return existing.candidates
        }

        return try {
            ensureInitialized()
            val info = StreamInfo.getInfo(ServiceList.YouTube, youtubeUrl)
            val candidates = ArrayList<ExtractedYoutubeStream>(5)
            val seenUrls = HashSet<String>()

            fun addCandidate(candidate: ExtractedYoutubeStream) {
                val key = "${candidate.videoUrl}|${candidate.audioUrl.orEmpty()}"
                if (seenUrls.add(key)) {
                    candidates.add(candidate)
                }
            }

            val bestAudio = pickPreferredAudio(info.audioStreams)
            if (bestAudio != null) {
                Log.i(
                    TAG,
                    "Audio seleccionado: locale=${bestAudio.audioLocale}, type=${bestAudio.audioTrackType}, name=${bestAudio.audioTrackName}, ${bestAudio.averageBitrate}kbps"
                )

                // 1. Full HD 1080p H.264 + Audio Original/Español
                if (!preferLowPower) {
                    pickBestVideoOnly(info.videoOnlyStreams, 900, maxHeight, preferLowPower = false)?.let { fullHd ->
                        addCandidate(
                            ExtractedYoutubeStream(
                                videoUrl = fullHd.content!!,
                                audioUrl = bestAudio.content!!,
                                label = "${fullHd.height}p HD"
                            )
                        )
                    }
                }

                // 2. HD 720p H.264 + Audio Original/Español (óptimo en TV Box de baja RAM)
                pickBestVideoOnly(info.videoOnlyStreams, 480, minOf(720, maxHeight), preferLowPower = true)?.let { hd720 ->
                    addCandidate(
                        ExtractedYoutubeStream(
                            videoUrl = hd720.content!!,
                            audioUrl = bestAudio.content!!,
                            label = "${hd720.height}p HD"
                        )
                    )
                }

                // En TV normal incluir 1080p arriba y 480p de respaldo; en baja RAM probar 1080p después de 720p si aplica
                if (preferLowPower) {
                    pickBestVideoOnly(info.videoOnlyStreams, 900, maxHeight, preferLowPower = true)?.let { fullHd ->
                        addCandidate(
                            ExtractedYoutubeStream(
                                videoUrl = fullHd.content!!,
                                audioUrl = bestAudio.content!!,
                                label = "${fullHd.height}p HD"
                            )
                        )
                    }
                }

                // 3. 480p H.264 fluido
                pickBestVideoOnly(info.videoOnlyStreams, 360, 480, preferLowPower = true)?.let { sd480 ->
                    addCandidate(
                        ExtractedYoutubeStream(
                            videoUrl = sd480.content!!,
                            audioUrl = bestAudio.content!!,
                            label = "${sd480.height}p"
                        )
                    )
                }
            }

            // 4. MP4 progresivo combinado
            val muxedMp4 = info.videoStreams
                .filter { !it.isVideoOnly && it.format == MediaFormat.MPEG_4 && !it.isAv1() && !it.content.isNullOrBlank() }
                .sortedByDescending { it.height }
                .firstOrNull { it.height in 1..maxHeight }
                ?: info.videoStreams.firstOrNull { !it.isVideoOnly && !it.isAv1() && !it.content.isNullOrBlank() }

            muxedMp4?.content?.let { url ->
                addCandidate(
                    ExtractedYoutubeStream(
                        videoUrl = url,
                        label = "${muxedMp4.height}p"
                    )
                )
            }

            // 5. HLS adaptativo (con pista de subtítulos apagada en ExoPlayer)
            val hls = info.hlsUrl
            if (!hls.isNullOrBlank()) {
                addCandidate(
                    ExtractedYoutubeStream(
                        videoUrl = hls,
                        isHls = true,
                        label = "HLS HD"
                    )
                )
            }

            if (candidates.isNotEmpty()) {
                extractionCache[cacheKey] = CachedCandidates(candidates, System.currentTimeMillis())
            }
            candidates
        } catch (t: Throwable) {
            Log.w(TAG, "No se pudo extraer stream nativo de YouTube, se usará fallback WebView: ${t.javaClass.simpleName}: ${t.message}")
            emptyList()
        }
    }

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
                .header("Accept-Language", "es-419,es;q=0.9")

            for ((key, values) in request.headers()) {
                for (value in values) {
                    if (key.equals("Accept-Language", ignoreCase = true)) {
                        builder.header(key, value)
                    } else {
                        builder.addHeader(key, value)
                    }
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
