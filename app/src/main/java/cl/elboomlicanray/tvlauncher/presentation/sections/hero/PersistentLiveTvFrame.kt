package cl.elboomlicanray.tvlauncher.presentation.sections.hero

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import cl.elboomlicanray.tvlauncher.R
import coil.compose.AsyncImage
import cl.elboomlicanray.tvlauncher.presentation.home.MainActivityEvents
import cl.elboomlicanray.tvlauncher.presentation.theme.TvTokens
import kotlinx.coroutines.delay

/**
 * Cuadro Persistente de TV en Vivo (PersistentLiveTvFrame).
 *
 * Responsabilidad:
 * Reproducir stream de televisión chilena en vivo en relación de aspecto 16:9
 * utilizando ExoPlayer con bajo consumo de memoria y buffer adaptativo para Smart TVs.
 */
@OptIn(UnstableApi::class)
@Composable
fun PersistentLiveTvFrame(
    onOpenFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    isPlaybackActive: Boolean = true,
    isModalOverlayOpen: Boolean = false,
    isNetworkConnected: Boolean = true,
    selectedLanguage: String = "ES"
) {
    val context = LocalContext.current
    val strings = remember(selectedLanguage) {
        cl.elboomlicanray.tvlauncher.presentation.i18n.AppStringsCatalog.get(selectedLanguage)
    }
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.035f else 1.0f,
        animationSpec = spring(
            dampingRatio = 0.8f,
            stiffness = 380f
        ),
        label = "tv_scale"
    )

    val tvChannels = remember {
        listOf(
            Triple("13", "Canal 13 HD", "http://15.204.246.24:8080/Canal13HD/index.m3u8"),
            Triple("11", "Chilevisión HD", "http://15.204.246.24:8080/CHVHD/index.m3u8"),
            Triple("09", "Mega HD", "http://15.204.246.24:8080/MEGAHD/index.m3u8"),
            Triple("07", "TVN HD", "http://15.204.246.24:8080/TVNHD/index.m3u8"),
            Triple("14", "24 Horas Noticias", "http://cdn1tlinkgo.tlink.cl/24horashd/mono.m3u8")
        )
    }
    var currentChannelIdx by remember { mutableIntStateOf(0) }
    val (activeChNumber, activeChName, activeChStream) = tvChannels[currentChannelIdx % tvChannels.size]

    val fallbackUri = "https://origin.dpsgo.com/ssai/event/GI-9cp_bT8KcerLpZwkuhw/master.m3u8"
    var isVideoReady by remember { mutableStateOf(false) }

    var exoPlayer by remember { mutableStateOf<androidx.media3.exoplayer.ExoPlayer?>(null) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
    }
    var suspended by remember { mutableStateOf(false) }
    val allowEngineAlive = isPlaybackActive && isNetworkConnected && isResumed && !suspended
    val shouldActivelyPlay = allowEngineAlive && !isModalOverlayOpen

    // A released player owns no decoder or sample buffers while another screen is open.
    fun releasePreview() {
        val previous = exoPlayer
        exoPlayer = null
        isVideoReady = false
        previous?.release()
    }

    LaunchedEffect(isPlaybackActive, isNetworkConnected, isResumed, isModalOverlayOpen) {
        if (isPlaybackActive && isNetworkConnected && isResumed && !isModalOverlayOpen) {
            suspended = false
        }
        if (!isNetworkConnected) {
            releasePreview()
        }
    }

    // Pausar sin destruir decoders al entrar brevemente a una sección para reanudación instantánea (< 50ms);
    // si permanece más de 45s en modales, liberar hardware para conservar recursos.
    LaunchedEffect(shouldActivelyPlay, allowEngineAlive) {
        val player = exoPlayer ?: return@LaunchedEffect
        if (shouldActivelyPlay) {
            player.volume = 1f
            player.playWhenReady = true
            player.play()
        } else if (allowEngineAlive) {
            player.volume = 0f
            player.playWhenReady = false
            player.pause()
            delay(45_000L)
            if (exoPlayer === player && !shouldActivelyPlay) {
                suspended = true
                releasePreview()
            }
        }
    }

    LaunchedEffect(Unit) {
        MainActivityEvents.releaseDecodersEvents.collect {
            suspended = true
            releasePreview()
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            if (!isResumed) releasePreview()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(context, activeChStream, allowEngineAlive) {
        isVideoReady = false
        val player = if (allowEngineAlive) {
            cl.elboomlicanray.tvlauncher.presentation.playback.createTvPlayer(context, preview = true)
        } else null
        exoPlayer = player
        var fallbackAttempted = false
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (exoPlayer === player) isVideoReady = playbackState == Player.STATE_READY
            }
            override fun onPlayerError(error: PlaybackException) {
                if (player == null || exoPlayer !== player) return
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition()
                    player.prepare()
                    if (shouldActivelyPlay) player.play()
                    return
                }
                if (fallbackAttempted) return
                fallbackAttempted = true
                player.setMediaItem(MediaItem.fromUri(fallbackUri))
                player.prepare()
                if (shouldActivelyPlay) player.play()
            }
        }
        player?.apply {
            addListener(listener)
            volume = if (shouldActivelyPlay) 1f else 0f
            playWhenReady = shouldActivelyPlay
            setMediaItem(MediaItem.fromUri(activeChStream))
            prepare()
            if (shouldActivelyPlay) play()
        }
        onDispose {
            player?.removeListener(listener)
            if (player != null && exoPlayer === player) releasePreview()
        }
    }

    val frameShape = RoundedCornerShape(22.dp)

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                clip = false
            }
            .then(
                if (isFocused) {
                    Modifier.drawBehind {
                        drawRoundRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    TvTokens.CyanNeon.copy(alpha = 0.40f),
                                    TvTokens.CyanNeon.copy(alpha = 0.12f),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = size.maxDimension * 0.85f
                            ),
                            cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx())
                        )
                    }
                } else Modifier
            )
            .background(Color.Black, shape = frameShape)
            .border(
                width = if (isFocused) 2.5.dp else 1.2.dp,
                brush = if (isFocused) {
                    Brush.verticalGradient(
                        listOf(TvTokens.CyanNeon, TvTokens.CyanNeon.copy(alpha = 0.70f))
                    )
                } else {
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0.08f))
                    )
                },
                shape = frameShape
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    suspended = true
                    releasePreview()
                    onOpenFullscreen()
                }
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(frameShape)
        ) {
            if (exoPlayer != null) AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = false
                        keepScreenOn = true
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                update = { it.player = exoPlayer },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize()
            )

            val placeholderAlpha by animateFloatAsState(
                targetValue = if (isVideoReady) 0f else 1f,
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                label = "tv_placeholder_fade"
            )
            if (placeholderAlpha > 0.01f) {
                val placeholderReq = remember(context) {
                    coil.request.ImageRequest.Builder(context)
                        .data(R.drawable.bg_stay_cinematic)
                        .size(640, 360)
                        .precision(coil.size.Precision.INEXACT)
                        .bitmapConfig(android.graphics.Bitmap.Config.RGB_565)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = placeholderReq,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = placeholderAlpha },
                    contentScale = ContentScale.Crop
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color(0xD9000000)
                            ),
                            startY = 200f
                        )
                    )
            )

            // OVERLAY SUPERIOR: ● LIVE (izq) y HD (der)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (isNetworkConnected) Color(0xFFDC2626) else Color(0xFF92400E))
                        .padding(horizontal = 9.dp, vertical = 3.5.dp)
                ) {
                    val livePulse = rememberInfiniteTransition(label = "live_dot_pulse")
                    val liveDotAlpha by livePulse.animateFloat(
                        initialValue = 0.35f,
                        targetValue = 1.0f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 1350, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "live_dot_alpha"
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .graphicsLayer { alpha = if (isNetworkConnected) liveDotAlpha else 1f }
                                .clip(CircleShape)
                                .background(Color.White)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (isNetworkConnected) strings.liveBadge else "OFFLINE",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White,
                            letterSpacing = 0.5.sp
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0x99000000))
                        .border(0.8.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 2.5.dp)
                ) {
                    Text(
                        text = "HD",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            // OVERLAY INFERIOR: CANAL Y PROGRAMA
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFDC2626))
                        .border(1.2.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                        .clickable { currentChannelIdx = (currentChannelIdx + 1) % tvChannels.size },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = activeChNumber,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column {
                    Text(
                        text = activeChName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = if (isNetworkConnected) "Noticias centrales" else "Sin conexión · Esperando red",
                        fontSize = 11.sp,
                        color = if (isNetworkConnected) TvTokens.TextMuted else Color(0xFFFCD34D)
                    )
                }
            }
        }
    }
}
