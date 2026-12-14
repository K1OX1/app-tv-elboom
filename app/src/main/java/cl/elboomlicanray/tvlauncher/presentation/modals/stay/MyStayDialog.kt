package cl.elboomlicanray.tvlauncher.presentation.modals.stay

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import cl.elboomlicanray.tvlauncher.R
import cl.elboomlicanray.tvlauncher.domain.model.AccommodationUnit
import cl.elboomlicanray.tvlauncher.domain.model.DynamicCabinDetails
import cl.elboomlicanray.tvlauncher.domain.model.DynamicPropertyInfo
import cl.elboomlicanray.tvlauncher.domain.model.GuestStayInfo
import cl.elboomlicanray.tvlauncher.presentation.components.TvIcon
import cl.elboomlicanray.tvlauncher.presentation.components.qr.QrCodeView
import cl.elboomlicanray.tvlauncher.presentation.home.ActivityDialog as Dialog
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import coil.size.Precision
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale

private val ObsidianCard = Color(0xD4060910)
private val HairlineBorder = Color(0x26FFFFFF)
private val CyanFocus = Color(0xFF00E5FF)
private val AmberWarm = Color(0xFFF59E0B)
private val EmeraldOk = Color(0xFF10B981)

/**
 * Sección "Mi Reserva" unificada en una sola vista cinematográfica limpia (sin pestañas extra):
 * - Cabecera despejada: MI RESERVA · Cabaña + Recepción + Cerrar.
 * - Izquierda: presentación de la cabaña + Wi-Fi Starlink QR compacto.
 * - Derecha: ficha ejecutiva tipo boarding-pass ajustada a su contenido (cero espacios muertos),
 *   con línea temporal Check-in → Noches → Check-out, nombre completo, N° reserva, plataforma,
 *   ocupantes y saldo pendiente únicamente si existe (si está pagada, no muestra nada de pago).
 * - Franja inferior unificada: Video Tour Full HD + todas las fotos reales con visor HD al pulsar OK.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MyStayDialog(
    unit: AccommodationUnit,
    stay: GuestStayInfo,
    dynamicCabin: DynamicCabinDetails? = null,
    propertyInfo: DynamicPropertyInfo = DynamicPropertyInfo(),
    selectedLanguage: String = "es",
    onPayBalance: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val cabinName = remember(dynamicCabin?.name, unit.name) {
        dynamicCabin?.name?.ifBlank { unit.name } ?: unit.name
    }
    val cabinType = remember(dynamicCabin?.type, unit.type) {
        dynamicCabin?.type?.ifBlank { unit.type } ?: unit.type
    }

    val allImages = remember(dynamicCabin?.images) {
        dynamicCabin?.images?.filter { it.isNotBlank() } ?: emptyList()
    }
    val galleryPhotos = remember(allImages) {
        CabinMediaPrefetcher.filterGalleryPhotos(allImages)
    }

    var isPlayingVideo by remember { mutableStateOf(false) }
    var fullscreenPhotoIndex by remember { mutableStateOf<Int?>(null) }

    val videoTileFocus = remember { FocusRequester() }
    val entrance = remember { Animatable(0f) }

    LaunchedEffect(galleryPhotos, dynamicCabin) {
        val ytUrl = dynamicCabin?.videoUrl?.takeIf { it.isNotBlank() }
            ?: dynamicCabin?.youtubeVideoId?.takeIf { it.isNotBlank() }?.let { "https://www.youtube.com/watch?v=$it" }
        CabinMediaPrefetcher.prefetchCabinToDisk(
            context = context,
            allImages = allImages,
            youtubeUrl = ytUrl
        )
        // Calentar primeras 4 fotos Full HD en MemoryCache para apertura instantánea del visor
        CabinMediaPrefetcher.warmMemoryWindow(context, galleryPhotos, centerIndex = 0, radius = 3)
    }

    LaunchedEffect(Unit) {
        entrance.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
        delay(60)
        try {
            videoTileFocus.requestFocus()
        } catch (_: Exception) {}
    }

    LaunchedEffect(isPlayingVideo, fullscreenPhotoIndex) {
        if (!isPlayingVideo && fullscreenPhotoIndex == null) {
            delay(80)
            try {
                videoTileFocus.requestFocus()
            } catch (_: Exception) {}
        }
    }

    val handleBack: () -> Unit = {
        when {
            isPlayingVideo -> isPlayingVideo = false
            fullscreenPhotoIndex != null -> fullscreenPhotoIndex = null
            else -> onDismiss()
        }
    }

    Dialog(
        onDismissRequest = handleBack,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true
        )
    ) {
        BackHandler(onBack = handleBack)

        val bgRequest = remember(context) {
            ImageRequest.Builder(context)
                .data(R.drawable.bg_stay_cinematic)
                .size(1280, 720)
                .precision(Precision.INEXACT)
                .bitmapConfig(Bitmap.Config.RGB_565)
                .crossfade(false)
                .build()
        }
        val leftScrim = remember {
            Brush.horizontalGradient(
                0.00f to Color(0xF005070C),
                0.45f to Color(0xC405070C),
                0.78f to Color(0x8005070C),
                1.00f to Color(0xAD05070C)
            )
        }
        val bottomScrim = remember {
            Brush.verticalGradient(
                0.0f to Color.Transparent,
                0.45f to Color(0x8C05070C),
                1.0f to Color(0xF505070C)
            )
        }
        val topScrim = remember {
            Brush.verticalGradient(
                0.0f to Color(0xCC05070C),
                1.0f to Color.Transparent
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF05070C))
                .graphicsLayer {
                    val p = entrance.value
                    alpha = p
                    val s = 0.98f + (0.02f * p)
                    scaleX = s
                    scaleY = s
                }
        ) {
            when {
                isPlayingVideo -> {
                    val youtubeId = dynamicCabin?.youtubeVideoId?.ifBlank { "BoOdYfc7Hx8" } ?: "BoOdYfc7Hx8"
                    val videoUrl = dynamicCabin?.videoUrl?.takeIf { it.isNotBlank() }
                        ?: "https://www.youtube.com/watch?v=$youtubeId"
                    FullScreenVideoOverlay(
                        title = cabinName,
                        videoUrl = videoUrl,
                        onClose = { isPlayingVideo = false }
                    )
                }

                fullscreenPhotoIndex != null && galleryPhotos.isNotEmpty() -> {
                    FullscreenPhotoLightbox(
                        photos = galleryPhotos,
                        initialIndex = fullscreenPhotoIndex!!.coerceIn(0, galleryPhotos.lastIndex),
                        cabinName = cabinName,
                        onClose = { fullscreenPhotoIndex = null }
                    )
                }

                else -> {
                    // 1. FONDO CINEMATOGRÁFICO CÁLIDO + SCRIMS OBSIDIANA
                    AsyncImage(
                        model = bgRequest,
                        fallback = painterResource(R.drawable.bg_stay_cinematic),
                        error = painterResource(R.drawable.bg_stay_cinematic),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(modifier = Modifier.fillMaxSize().background(leftScrim))
                    Box(modifier = Modifier.fillMaxWidth().height(95.dp).align(Alignment.TopCenter).background(topScrim))
                    Box(modifier = Modifier.fillMaxWidth().height(190.dp).align(Alignment.BottomCenter).background(bottomScrim))

                    // 2. INTERFAZ PRINCIPAL ÚNICA (SIN PESTAÑAS INNECESARIAS)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 46.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // CABECERA LIMPIA
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(26.dp)
                                        .background(CyanFocus, RoundedCornerShape(50))
                                )
                                Column {
                                    Text(
                                        text = "MI RESERVA",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Black,
                                        letterSpacing = 1.6.sp,
                                        color = Color.White,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = "$cabinName · $cabinType",
                                        fontSize = 10.5.sp,
                                        color = Color(0xFFCBD5E1),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ReservaPillButton(
                                    text = "Recepción",
                                    iconName = "chat",
                                    accent = EmeraldOk,
                                    onClick = {
                                        Toast.makeText(
                                            context,
                                            "WhatsApp Recepción El Boom: ${stay.hostWhatsappFormatted}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                )
                                ReservaPillButton(
                                    text = "Cerrar",
                                    iconName = "chevron_left",
                                    accent = CyanFocus,
                                    onClick = onDismiss
                                )
                            }
                        }

                        // CONTENIDO PRINCIPAL
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(top = 10.dp)
                        ) {
                            ReservaUnifiedScreen(
                                unit = unit,
                                stay = stay,
                                dynamicCabin = dynamicCabin,
                                propertyInfo = propertyInfo,
                                galleryPhotos = galleryPhotos,
                                videoTileFocus = videoTileFocus,
                                onPlayVideo = { isPlayingVideo = true },
                                onOpenPhoto = { idx -> fullscreenPhotoIndex = idx },
                                onPayBalance = {
                                    onDismiss()
                                    onPayBalance()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReservaUnifiedScreen(
    unit: AccommodationUnit,
    stay: GuestStayInfo,
    dynamicCabin: DynamicCabinDetails?,
    propertyInfo: DynamicPropertyInfo,
    galleryPhotos: List<String>,
    videoTileFocus: FocusRequester,
    onPlayVideo: () -> Unit,
    onOpenPhoto: (Int) -> Unit,
    onPayBalance: () -> Unit
) {
    val capacity = dynamicCabin?.capacity?.takeIf { it > 0 } ?: unit.capacity
    val area = dynamicCabin?.area?.takeIf { it > 0 } ?: unit.area
    val bathrooms = dynamicCabin?.bathrooms?.takeIf { it > 0 } ?: unit.bathrooms
    val hasTinaja = unit.hasTinaja || !dynamicCabin?.tinajaDetails.isNullOrBlank()
    val cabinName = dynamicCabin?.name?.ifBlank { unit.name } ?: unit.name
    val cabinDescription = remember(dynamicCabin?.description, capacity) {
        dynamicCabin?.description?.takeIf { it.isNotBlank() }
            ?: "Cabaña totalmente equipada en Licán Ray para $capacity personas con cocina completa, Wi-Fi Starlink y estacionamiento privado."
    }
    val quietHoursClean = remember(propertyInfo.quietHours) {
        val raw = propertyInfo.quietHours.trim()
        val match = Regex("(\\d{1,2}:\\d{2})\\s*(?:a|–|-|hasta)\\s*(\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE).find(raw)
        if (match != null) "${match.groupValues[1]} a ${match.groupValues[2]} hrs" else "23:00 a 11:00 hrs"
    }

    val hasBookingDetails = stay.isOccupied || stay.orderId.isNotBlank() || stay.guestFullName.isNotBlank()
    val fullGuestName = remember(stay.guestFullName, stay.guestFirstName) {
        when {
            stay.guestFullName.isNotBlank() -> stay.guestFullName.trim()
            stay.guestFirstName.isNotBlank() -> stay.guestFirstName.trim()
            else -> "Alojamiento disponible"
        }
    }
    // Regla estricta: mostrar saldo pendiente SOLO si existe saldo > 0. Si ya está pagado, NO mostrar nada.
    val showPendingBalance = hasBookingDetails && !stay.isPaid && stay.balance > 0L
    val clpFormatter = remember { NumberFormat.getIntegerInstance(Locale("es", "CL")) }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // =====================================================================
        // FILA CENTRAL: IZQUIERDA (CABAÑA + WI-FI QR) · DERECHA (FOLIO RESERVA)
        // =====================================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // IZQUIERDA (49%): Presentación limpia de la cabaña + Wi-Fi Starlink QR
            Column(
                modifier = Modifier
                    .weight(0.49f)
                    .wrapContentHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0x2E00E5FF))
                                .border(1.dp, CyanFocus.copy(alpha = 0.65f), RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = (dynamicCabin?.type?.ifBlank { unit.type } ?: unit.type).uppercase(),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.sp,
                                color = CyanFocus
                            )
                        }
                        if (hasTinaja) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color(0x33F59E0B))
                                    .border(1.dp, AmberWarm.copy(alpha = 0.65f), RoundedCornerShape(50))
                                    .padding(horizontal = 10.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "TINAJA PRIVADA",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.8.sp,
                                    color = Color(0xFFFCD34D)
                                )
                            }
                        }
                    }

                    Text(
                        text = cabinName,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = cabinDescription,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = Color(0xFFE2E8F0),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = "$capacity pers  ·  $area m²  ·  $bathrooms baño${if (bathrooms > 1) "s" else ""}  ·  Estacionamiento techado",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFCBD5E1),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Tarjeta compacta Wi-Fi Starlink QR + Silencio limpio
                val qrPayload = remember(stay.wifiNetwork, stay.wifiPassword) {
                    "WIFI:T:WPA;S:${stay.wifiNetwork};P:${stay.wifiPassword};;"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ObsidianCard)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White)
                            .padding(3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        QrCodeView(content = qrPayload, modifier = Modifier.size(50.dp))
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "WI-FI STARLINK SATELITAL",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp,
                            color = CyanFocus
                        )
                        Text(
                            text = "Red: ${stay.wifiNetwork}  ·  Clave: ${stay.wifiPassword}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Silencio nocturno: $quietHoursClean",
                            fontSize = 10.5.sp,
                            color = Color(0xFF94A3B8),
                            maxLines = 1
                        )
                    }
                }
            }

            // DERECHA (51%): FOLIO EJECUTIVO TIPO BOARDING-PASS (COMPACTO, CERO HUECOS MUERTOS)
            val cardShape = remember { RoundedCornerShape(18.dp) }
            val checkinDayDate = remember(stay.checkinDate) { formatExactDayDate(stay.checkinDate).ifBlank { "Hoy" } }
            val checkoutDayDate = remember(stay.checkoutDate) { formatExactDayDate(stay.checkoutDate).ifBlank { "Salida" } }
            val checkinTime = stay.checkinOfficialTime.ifBlank { "15:00 hrs" }
            val checkoutTime = stay.checkoutOfficialTime.ifBlank { "11:00 hrs" }
            val nightsCount = stay.nights.coerceAtLeast(1)
            val occupantsLabel = remember(stay.totalGuests, stay.adultsCount, stay.childrenCount) {
                val t = stay.totalGuests.coerceAtLeast(1)
                val a = stay.adultsCount.coerceAtLeast(1)
                val c = stay.childrenCount.coerceAtLeast(0)
                when {
                    c > 0 && a + c == t -> "$t pers ($a Ad · $c Niñ)"
                    c > 0 -> "$t pers ($c Niñ)"
                    else -> "$t persona${if (t > 1) "s" else ""}"
                }
            }

            Column(
                modifier = Modifier
                    .weight(0.51f)
                    .wrapContentHeight()
                    .clip(cardShape)
                    .background(ObsidianCard)
                    .border(1.dp, HairlineBorder, cardShape)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Encabezado del folio: Titular + insignia de estado
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = if (hasBookingDetails) "RESERVA CONFIRMADA" else "ALOJAMIENTO DISPONIBLE",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.4.sp,
                            color = CyanFocus
                        )
                        Text(
                            text = fullGuestName,
                            fontSize = if (fullGuestName.length > 26) 17.5.sp else 20.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White,
                            maxLines = 2,
                            lineHeight = 22.sp,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (hasBookingDetails) {
                        Spacer(modifier = Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (stay.isCheckoutDay) Color(0x2BF59E0B) else Color(0x2610B981))
                                .border(
                                    1.dp,
                                    if (stay.isCheckoutDay) AmberWarm.copy(alpha = 0.65f) else EmeraldOk.copy(alpha = 0.55f),
                                    RoundedCornerShape(50)
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (stay.isCheckoutDay) "Salida hoy" else "✓ Activa",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (stay.isCheckoutDay) Color(0xFFFCD34D) else Color(0xFF6EE7B7)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.10f)))

                // 2. Línea temporal visual: CHECK-IN ─── N noches ───▶ CHECK-OUT
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "CHECK-IN",
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp,
                            color = CyanFocus
                        )
                        Text(
                            text = checkinDayDate,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White
                        )
                        Text(
                            text = checkinTime,
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }

                    // Conector central de noches
                    Row(
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f).height(1.dp).background(Color.White.copy(alpha = 0.20f)))
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.08f))
                                .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(50))
                                .padding(horizontal = 9.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "$nightsCount noche${if (nightsCount > 1) "s" else ""}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFE2E8F0)
                            )
                        }
                        Box(modifier = Modifier.weight(1f).height(1.dp).background(Color.White.copy(alpha = 0.20f)))
                    }

                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Text(
                            text = "CHECK-OUT",
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp,
                            color = AmberWarm
                        )
                        Text(
                            text = checkoutDayDate,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White
                        )
                        Text(
                            text = checkoutTime,
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }

                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.10f)))

                // 3. Fila limpia de 3 columnas: N° Reserva · Plataforma · Ocupantes
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FolioMetaColumn(
                        label = "N° RESERVA",
                        value = stay.orderId.trim().takeIf { it.isNotBlank() }?.let { "#$it" } ?: "—",
                        modifier = Modifier.weight(1.05f)
                    )
                    Box(modifier = Modifier.width(1.dp).height(24.dp).background(Color.White.copy(alpha = 0.12f)))
                    Spacer(modifier = Modifier.width(12.dp))
                    FolioMetaColumn(
                        label = "PLATAFORMA",
                        value = stay.bookingSource.ifBlank { "Directo" },
                        modifier = Modifier.weight(1.1f)
                    )
                    Box(modifier = Modifier.width(1.dp).height(24.dp).background(Color.White.copy(alpha = 0.12f)))
                    Spacer(modifier = Modifier.width(12.dp))
                    FolioMetaColumn(
                        label = "OCUPANTES",
                        value = occupantsLabel,
                        modifier = Modifier.weight(0.95f)
                    )
                }

                // 4. Saldo pendiente SOLO si existe saldo > 0 (si está pagada, no se muestra nada)
                if (showPendingBalance) {
                    val payInteraction = remember { MutableInteractionSource() }
                    val payFocused by payInteraction.collectIsFocusedAsState()
                    val payScale by animateFloatAsState(
                        targetValue = if (payFocused) 1.03f else 1.0f,
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 440f),
                        label = "reserva_pay_scale"
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = payScale
                                scaleY = payScale
                            }
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (payFocused) Color(0x4DF59E0B) else Color(0x2BF59E0B))
                            .border(
                                width = if (payFocused) 1.8.dp else 1.dp,
                                color = if (payFocused) CyanFocus else AmberWarm.copy(alpha = 0.75f),
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable(interactionSource = payInteraction, indication = null, onClick = onPayBalance)
                            .focusable(interactionSource = payInteraction)
                            .padding(horizontal = 13.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Saldo pendiente: $${clpFormatter.format(stay.balance)} CLP",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFFFCD34D),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Pagar →",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Black,
                            color = if (payFocused) CyanFocus else Color.White
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // =====================================================================
        // FRANJA INFERIOR UNIFICADA: VIDEO TOUR + FOTOS REALES (60 FPS)
        // =====================================================================
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "VIDEO TOUR Y FOTOS (${galleryPhotos.size})",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.4.sp,
                    color = CyanFocus
                )
                Text(
                    text = "Presiona OK para reproducir el video o ampliar cualquier foto",
                    fontSize = 10.sp,
                    color = Color(0xFF94A3B8)
                )
            }

            val mediaListState = rememberLazyListState()
            LazyRow(
                state = mediaListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(114.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item(key = "video_tour_card", contentType = "media_video") {
                    UnifiedVideoTourTile(
                        cabinName = cabinName,
                        focusRequester = videoTileFocus,
                        onClick = onPlayVideo
                    )
                }

                itemsIndexed(
                    items = galleryPhotos,
                    key = { idx, url -> "photo-$idx-$url" },
                    contentType = { _, _ -> "media_photo" }
                ) { idx, photoUrl ->
                    UnifiedPhotoTile(
                        photoUrl = photoUrl,
                        index = idx,
                        total = galleryPhotos.size,
                        onClick = { onOpenPhoto(idx) }
                    )
                }
            }
        }
    }
}

@Composable
private fun FolioMetaColumn(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = Color(0xFF94A3B8),
            maxLines = 1
        )
        Text(
            text = value,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun UnifiedVideoTourTile(
    cabinName: String,
    focusRequester: FocusRequester,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.07f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 460f),
        label = "video_tile_scale"
    )
    val liftPx = with(LocalDensity.current) { (-3.5).dp.toPx() }
    val lift by animateFloatAsState(
        targetValue = if (isFocused) liftPx else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 460f),
        label = "video_tile_lift"
    )
    val shape = remember { RoundedCornerShape(12.dp) }
    val req = remember(context) {
        ImageRequest.Builder(context)
            .data(R.drawable.bg_stay_cinematic)
            .size(320, 180)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .crossfade(false)
            .build()
    }

    Box(
        modifier = Modifier
            .width(184.dp)
            .height(102.dp)
            .focusRequester(focusRequester)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = lift
            }
            .clip(shape)
            .background(ObsidianCard)
            .border(
                width = if (isFocused) 2.2.dp else 1.2.dp,
                color = if (isFocused) CyanFocus else CyanFocus.copy(alpha = 0.50f),
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
    ) {
        AsyncImage(
            model = req,
            fallback = painterResource(R.drawable.bg_stay_cinematic),
            error = painterResource(R.drawable.bg_stay_cinematic),
            contentDescription = "Video Tour $cabinName",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (isFocused) Color(0x55050A14) else Color(0x78050A14))
        )

        Box(
            modifier = Modifier
                .size(38.dp)
                .align(Alignment.Center)
                .offset(y = (-6).dp)
                .clip(CircleShape)
                .background(if (isFocused) CyanFocus else Color(0xE0DC2626)),
            contentAlignment = Alignment.Center
        ) {
            TvIcon(
                name = "play",
                size = 16.dp,
                color = if (isFocused) Color(0xFF030712) else Color.White
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "VIDEO TOUR",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.8.sp,
                color = if (isFocused) CyanFocus else Color.White
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0x99000000))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) {
                Text(
                    text = "FULL HD",
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
    }
}

@Composable
private fun UnifiedPhotoTile(
    photoUrl: String,
    index: Int,
    total: Int,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.07f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 460f),
        label = "photo_tile_scale"
    )
    val liftPx = with(LocalDensity.current) { (-3.5).dp.toPx() }
    val lift by animateFloatAsState(
        targetValue = if (isFocused) liftPx else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 460f),
        label = "photo_tile_lift"
    )
    val shape = remember { RoundedCornerShape(12.dp) }
    var retryCount by remember(photoUrl) { mutableIntStateOf(0) }
    val req = remember(photoUrl, retryCount) {
        if (retryCount == 0) {
            CabinMediaPrefetcher.buildThumbRequest(context, photoUrl)
        } else {
            CabinMediaPrefetcher.buildThumbRequest(context, photoUrl).newBuilder()
                .memoryCacheKey("${photoUrl}_thumb_retry_$retryCount")
                .build()
        }
    }

    Box(
        modifier = Modifier
            .width(172.dp)
            .height(102.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = lift
                alpha = if (isFocused) 1f else 0.84f
            }
            .clip(shape)
            .background(ObsidianCard)
            .border(
                width = if (isFocused) 2.2.dp else 1.dp,
                color = if (isFocused) CyanFocus else HairlineBorder,
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
    ) {
        SubcomposeAsyncImage(
            model = req,
            contentDescription = "Foto ${index + 1}",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        ) {
            val imgState = painter.state
            when (imgState) {
                is AsyncImagePainter.State.Error -> {
                    LaunchedEffect(retryCount) {
                        if (retryCount < 2) {
                            delay(450L)
                            retryCount++
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF0E1729)),
                        contentAlignment = Alignment.Center
                    ) {
                        TvIcon(name = "gallery", size = 22.dp, color = Color(0xFF64748B))
                    }
                }
                is AsyncImagePainter.State.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF0B1322))
                    )
                }
                else -> SubcomposeAsyncImageContent()
            }
        }
        if (isFocused) {
            Box(modifier = Modifier.fillMaxSize().background(Color(0x1400E5FF)))
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(6.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (isFocused) CyanFocus else Color(0xB805070C))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(
                text = "${index + 1}/$total",
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = if (isFocused) Color(0xFF030712) else Color.White
            )
        }
    }
}

@Composable
private fun FullscreenPhotoLightbox(
    photos: List<String>,
    initialIndex: Int,
    cabinName: String,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var currentIndex by remember { mutableIntStateOf(initialIndex) }
    val viewerFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        try {
            viewerFocus.requestFocus()
        } catch (_: Exception) {}
    }

    // Calentar foto actual + vecinas en MemoryCache Full HD (1920x1080 máximo) para cero esperas al deslizar
    LaunchedEffect(currentIndex, photos) {
        CabinMediaPrefetcher.warmMemoryWindow(
            context = context,
            photos = photos,
            centerIndex = currentIndex,
            radius = 3
        )
    }

    val currentUrl = photos[currentIndex.coerceIn(0, photos.lastIndex)]
    var retryCount by remember(currentUrl) { mutableIntStateOf(0) }
    val fullReq = remember(currentUrl, retryCount) {
        CabinMediaPrefetcher.buildFullHdRequest(
            context = context,
            photoUrl = currentUrl,
            toMemory = true,
            bypassCacheRetry = retryCount
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(viewerFocus)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyDown) {
                    when (keyEvent.key) {
                        Key.DirectionRight -> {
                            currentIndex = (currentIndex + 1) % photos.size
                            true
                        }
                        Key.DirectionLeft -> {
                            currentIndex = if (currentIndex > 0) currentIndex - 1 else photos.lastIndex
                            true
                        }
                        Key.DirectionCenter, Key.Enter -> {
                            retryCount++
                            true
                        }
                        Key.Back, Key.Escape -> {
                            onClose()
                            true
                        }
                        else -> false
                    }
                } else false
            }
    ) {
        SubcomposeAsyncImage(
            model = fullReq,
            contentDescription = "Foto ${currentIndex + 1} de $cabinName",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        ) {
            when (painter.state) {
                is AsyncImagePainter.State.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Cargando foto Full HD...",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }
                is AsyncImagePainter.State.Error -> {
                    LaunchedEffect(retryCount) {
                        if (retryCount < 2) {
                            delay(500L)
                            retryCount++
                        }
                    }
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Error de red al cargar foto · Pulsa OK para reintentar",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFCD34D)
                        )
                    }
                }
                else -> SubcomposeAsyncImageContent()
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 44.dp, vertical = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(ObsidianCard)
                    .border(1.dp, CyanFocus.copy(alpha = 0.45f), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "$cabinName · Foto ${currentIndex + 1} de ${photos.size}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(ObsidianCard)
                    .border(1.dp, HairlineBorder, RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "◀ ▶ Cambiar foto  ·  Atrás para volver",
                    fontSize = 11.5.sp,
                    color = Color(0xFFE2E8F0)
                )
            }
        }
    }
}

@Composable
private fun ReservaPillButton(
    text: String,
    iconName: String,
    accent: Color,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 440f),
        label = "reserva_btn_scale"
    )
    val shape = remember { RoundedCornerShape(50) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(if (isFocused) accent else ObsidianCard)
            .border(
                width = 1.2.dp,
                color = if (isFocused) accent else accent.copy(alpha = 0.45f),
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        TvIcon(
            name = iconName,
            size = 12.dp,
            color = if (isFocused) Color(0xFF030712) else accent
        )
        Text(
            text = text,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (isFocused) Color(0xFF030712) else Color.White,
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun formatExactDayDate(raw: String): String {
    val clean = raw.trim()
    if (clean.isBlank()) return ""
    if (clean.equals("hoy", ignoreCase = true)) return "Hoy"
    return try {
        val dateOnly = clean.take(10)
        val parts = if (dateOnly.contains("-")) dateOnly.split("-") else dateOnly.split("/")
        if (parts.size == 3) {
            val (y, m, d) = if (parts[0].length == 4) {
                Triple(parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
            } else {
                Triple(parts[2].toInt(), parts[1].toInt(), parts[0].toInt())
            }
            val cal = Calendar.getInstance().apply { set(y, m - 1, d) }
            val days = listOf("", "Dom", "Lun", "Mar", "Mié", "Jue", "Vie", "Sáb")
            val months = listOf("", "Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic")
            val dow = days.getOrElse(cal.get(Calendar.DAY_OF_WEEK)) { "" }
            val mon = months.getOrElse(m) { "" }
            "$dow $d $mon".trim()
        } else clean
    } catch (_: Exception) {
        clean
    }
}

/**
 * Overlay de reproducción de video a pantalla completa (usado por Mi Reserva y Guía Turística).
 */
@OptIn(UnstableApi::class)
@Composable
internal fun FullScreenVideoOverlay(title: String, videoUrl: String, onClose: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(videoUrl) {
        val events = cl.elboomlicanray.tvlauncher.presentation.home.MainActivityEvents
        events.triggerReleaseDecoders()
        try {
            coil.Coil.imageLoader(context).memoryCache?.clear()
        } catch (_: Exception) {}
        cl.elboomlicanray.tvlauncher.presentation.playback.VideoPlayerActivity.launch(
            context = context,
            title = title,
            videoUrl = videoUrl
        )
        onClose()
    }
    Box(Modifier.fillMaxSize().background(Color.Black))
}
