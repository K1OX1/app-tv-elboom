package cl.elboomlicanray.tvlauncher.presentation.modals.stay

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.lazy.LazyColumn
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
import cl.elboomlicanray.tvlauncher.presentation.theme.TvTokens
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Locale

private enum class BookingTab(val label: String) {
    BOOKING("Resumen"),
    GALLERY("Fotos"),
    ROOMS("Camas"),
    WIFI("Wi-Fi y Contacto")
}

private val BgCanvas = Color(0xFF050A14)
private val SurfaceCard = Color(0xFF0D192E)
private val SurfaceSubtle = Color(0xFF12223D)
private val BorderHairline = Color(0x1EFFFFFF)
private val AccentCyan = Color(0xFF00E5FF)
private val AccentEmerald = Color(0xFF10B981)
private val AccentAmber = Color(0xFFF59E0B)

/**
 * Sección "Mi Reserva" hecha a la medida para Android TV (960×540dp con margen anti-overscan).
 *
 * - Sin barra lateral redundante: cabecera superior limpia con pestañas horizontales y cerrar.
 * - Muestra TODOS los datos reales de la reserva: nombre completo del titular, N° de reserva,
 *   plataforma de origen, fechas completas de entrada/salida, noches, ocupantes, total, abonado
 *   y saldo pendiente (con botón directo para pagar saldo si existe).
 * - Todo calculado al milímetro para que NADA desborde ni requiera scroll en Resumen.
 * - Foco celeste GPU-only sin bordes blancos duros e imágenes RGB_565 acotadas a su tamaño exacto.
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
    val isMarketingCollage = remember {
        { url: String ->
            url.contains("KvkXjb86") || url.contains("P5WRv5sQ") ||
                url.contains("T3MsPWSR") || url.contains("mkPnP3B5") ||
                url.contains("MHXGXLcS") || url.contains("GpcdHfNM") ||
                url.endsWith("/1.jpg") || url.endsWith("/2.jpg")
        }
    }
    val heroPhotoUrl = remember(allImages) {
        allImages.firstOrNull { !isMarketingCollage(it) } ?: allImages.firstOrNull()
    }

    var activeTab by remember { mutableStateOf(BookingTab.BOOKING) }
    var selectedImageIndex by remember { mutableIntStateOf(0) }
    var isPlayingVideo by remember { mutableStateOf(false) }

    val primaryFocus = remember { FocusRequester() }
    val firstTabFocus = remember { FocusRequester() }
    val entrance = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        entrance.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
        delay(60)
        try {
            primaryFocus.requestFocus()
        } catch (_: Exception) {
            try {
                firstTabFocus.requestFocus()
            } catch (_: Exception) {}
        }
    }

    LaunchedEffect(isPlayingVideo) {
        if (!isPlayingVideo) {
            delay(80)
            try {
                primaryFocus.requestFocus()
            } catch (_: Exception) {
                try {
                    firstTabFocus.requestFocus()
                } catch (_: Exception) {}
            }
        }
    }

    val handleBack: () -> Unit = {
        when {
            isPlayingVideo -> isPlayingVideo = false
            activeTab != BookingTab.BOOKING -> activeTab = BookingTab.BOOKING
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

        val backdrop = remember {
            Brush.radialGradient(
                colors = listOf(Color(0xFF0A1830), Color(0xFF060E1E), BgCanvas),
                radius = 1400f
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backdrop)
                .graphicsLayer {
                    val p = entrance.value
                    alpha = p
                    val s = 0.975f + (0.025f * p)
                    scaleX = s
                    scaleY = s
                }
        ) {
            if (isPlayingVideo) {
                val youtubeId = dynamicCabin?.youtubeVideoId?.ifBlank { "BoOdYfc7Hx8" } ?: "BoOdYfc7Hx8"
                val videoUrl = dynamicCabin?.videoUrl?.takeIf { it.isNotBlank() }
                    ?: "https://www.youtube.com/watch?v=$youtubeId"
                FullScreenVideoOverlay(
                    title = cabinName,
                    videoUrl = videoUrl,
                    onClose = { isPlayingVideo = false }
                )
            } else {
                // Padding seguro contra overscan HDMI en televisores (42dp horizontal, 20dp vertical)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 42.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // =================================================================
                    // CABECERA SUPERIOR ÚNICA (SIN SIDEBAR REDUNDANTE)
                    // =================================================================
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Izquierda: Título + etiqueta de cabaña
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(26.dp)
                                    .background(AccentCyan, RoundedCornerShape(50))
                            )
                            Column {
                                Text(
                                    text = "MI RESERVA",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 1.4.sp,
                                    color = Color.White,
                                    maxLines = 1
                                )
                                Text(
                                    text = "$cabinName · $cabinType",
                                    fontSize = 10.5.sp,
                                    color = TvTokens.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Centro: 4 pestañas limpias en cápsula
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(SurfaceCard)
                                .border(1.dp, BorderHairline, RoundedCornerShape(50))
                                .padding(horizontal = 4.dp, vertical = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BookingTab.entries.forEachIndexed { idx, tab ->
                                val tabTitle = if (tab == BookingTab.GALLERY && allImages.isNotEmpty()) {
                                    "${tab.label} (${allImages.size})"
                                } else {
                                    tab.label
                                }
                                BookingTabPill(
                                    label = tabTitle,
                                    selected = activeTab == tab,
                                    focusRequester = if (idx == 0) firstTabFocus else null,
                                    onClick = { activeTab = tab }
                                )
                            }
                        }

                        // Derecha: Cerrar
                        BookingActionPill(
                            text = "Cerrar",
                            iconName = "chevron_left",
                            filled = false,
                            onClick = onDismiss
                        )
                    }

                    // =================================================================
                    // LIENZO PRINCIPAL A ANCHO COMPLETO (100% A LA MEDIDA)
                    // =================================================================
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        when (activeTab) {
                            BookingTab.BOOKING -> BookingSummaryView(
                                unit = unit,
                                stay = stay,
                                dynamicCabin = dynamicCabin,
                                propertyInfo = propertyInfo,
                                heroPhotoUrl = heroPhotoUrl,
                                photoCount = allImages.size,
                                primaryFocus = primaryFocus,
                                onPlayVideo = { isPlayingVideo = true },
                                onOpenGallery = { activeTab = BookingTab.GALLERY },
                                onPayBalance = {
                                    onDismiss()
                                    onPayBalance()
                                }
                            )

                            BookingTab.GALLERY -> BookingGalleryView(
                                images = allImages,
                                selectedIndex = selectedImageIndex.coerceIn(0, (allImages.size - 1).coerceAtLeast(0)),
                                cabinName = cabinName,
                                onSelectIndex = { selectedImageIndex = it }
                            )

                            BookingTab.ROOMS -> BookingRoomsView(
                                unit = unit,
                                dynamicCabin = dynamicCabin
                            )

                            BookingTab.WIFI -> BookingWifiContactView(
                                unit = unit,
                                stay = stay,
                                propertyInfo = propertyInfo,
                                onShowPhoneToast = {
                                    Toast.makeText(
                                        context,
                                        "Recepción El Boom WhatsApp: ${stay.hostWhatsappFormatted}",
                                        Toast.LENGTH_LONG
                                    ).show()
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
private fun BookingSummaryView(
    unit: AccommodationUnit,
    stay: GuestStayInfo,
    dynamicCabin: DynamicCabinDetails?,
    propertyInfo: DynamicPropertyInfo,
    heroPhotoUrl: String?,
    photoCount: Int,
    primaryFocus: FocusRequester,
    onPlayVideo: () -> Unit,
    onOpenGallery: () -> Unit,
    onPayBalance: () -> Unit
) {
    val context = LocalContext.current
    val cardShape = remember { RoundedCornerShape(18.dp) }
    val clpFormatter = remember { NumberFormat.getIntegerInstance(Locale("es", "CL")) }

    val fullGuestName = remember(stay.guestFullName, stay.guestFirstName) {
        when {
            stay.guestFullName.isNotBlank() -> stay.guestFullName.trim()
            stay.guestFirstName.isNotBlank() -> stay.guestFirstName.trim()
            else -> "Alojamiento disponible"
        }
    }

    val capacity = dynamicCabin?.capacity?.takeIf { it > 0 } ?: unit.capacity
    val area = dynamicCabin?.area?.takeIf { it > 0 } ?: unit.area
    val bathrooms = dynamicCabin?.bathrooms?.takeIf { it > 0 } ?: unit.bathrooms
    val hasTinaja = unit.hasTinaja || !dynamicCabin?.tinajaDetails.isNullOrBlank()
    val hasPendingBalance = stay.isOccupied && !stay.isPaid

    val heroImageRequest = remember(heroPhotoUrl) {
        ImageRequest.Builder(context)
            .data(heroPhotoUrl ?: R.drawable.bg_stay_cinematic)
            .size(640, 360)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .crossfade(false)
            .build()
    }

    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // =====================================================================
        // COLUMNA IZQUIERDA (57%): FICHA COMPLETA DE LA RESERVA + FINANZAS
        // =====================================================================
        Column(
            modifier = Modifier
                .weight(0.57f)
                .fillMaxHeight()
                .clip(cardShape)
                .background(SurfaceCard)
                .border(1.dp, BorderHairline, cardShape)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. Titular (NOMBRE COMPLETO) + N° Reserva + Plataforma
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (stay.isOccupied) "TITULAR DE LA RESERVA" else "ESTADO DEL ALOJAMIENTO",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.3.sp,
                        color = AccentCyan
                    )

                    val badgeBg = when {
                        !stay.isOccupied -> Color(0x2400E5FF)
                        stay.isCheckoutDay -> Color(0x2BF59E0B)
                        else -> Color(0x2610B981)
                    }
                    val badgeBorder = when {
                        !stay.isOccupied -> AccentCyan.copy(alpha = 0.5f)
                        stay.isCheckoutDay -> AccentAmber.copy(alpha = 0.6f)
                        else -> AccentEmerald.copy(alpha = 0.55f)
                    }
                    val badgeText = when {
                        !stay.isOccupied -> "Disponible"
                        stay.isCheckoutDay -> "Día de salida"
                        else -> "Reserva confirmada"
                    }
                    val badgeTextColor = when {
                        !stay.isOccupied -> AccentCyan
                        stay.isCheckoutDay -> Color(0xFFFCD34D)
                        else -> Color(0xFF6EE7B7)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(badgeBg)
                            .border(1.dp, badgeBorder, RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = badgeText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = badgeTextColor,
                            maxLines = 1
                        )
                    }
                }

                // Nombre completo sin truncar a primer nombre (tipografía autoajustable anti-desborde)
                Text(
                    text = fullGuestName,
                    fontSize = when {
                        fullGuestName.length > 32 -> 18.sp
                        fullGuestName.length > 22 -> 21.sp
                        else -> 24.sp
                    },
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                    lineHeight = 26.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                // Chips de Número de Reserva y Plataforma de Origen
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val codeLabel = stay.orderId.trim().takeIf { it.isNotBlank() }?.let { "#$it" } ?: "Sin código"
                    MetaBadge(label = "N° RESERVA", value = codeLabel, accent = AccentCyan, modifier = Modifier.weight(0.95f))
                    MetaBadge(
                        label = "PLATAFORMA",
                        value = stay.bookingSource.ifBlank { "Directo Web El Boom" },
                        accent = Color(0xFF93C5FD),
                        modifier = Modifier.weight(1.25f)
                    )
                }
            }

            // 2. Grid 2x2 de Fechas, Estadía y Ocupantes
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val checkinStr = remember(stay.checkinDate, stay.checkinOfficialTime) {
                    val d = formatFullDate(stay.checkinDate)
                    val t = stay.checkinOfficialTime.ifBlank { "15:00 hrs" }
                    if (d.isNotBlank()) "$d · $t" else "Desde $t"
                }
                val checkoutStr = remember(stay.checkoutDate, stay.checkoutOfficialTime) {
                    val d = formatFullDate(stay.checkoutDate)
                    val t = stay.checkoutOfficialTime.ifBlank { "11:00 hrs" }
                    if (d.isNotBlank()) "$d · $t" else "Hasta $t"
                }
                val totalG = stay.totalGuests.coerceAtLeast(1)
                val adG = stay.adultsCount.coerceAtLeast(1)
                val chG = stay.childrenCount
                val guestsStr = "$totalG pers ($adG Ad${if (chG > 0) " · $chG Niñ" else ""})"
                val nightsStr = if (stay.isOccupied) {
                    val n = stay.nights.coerceAtLeast(1)
                    val prog = stay.stayProgress.ifBlank { "$n noche${if (n > 1) "s" else ""}" }
                    if (prog.contains("Noche", ignoreCase = true)) prog else "$prog ($n noche${if (n > 1) "s" else ""})"
                } else {
                    "Listo para check-in"
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DetailCell("ENTRADA (CHECK-IN)", checkinStr, Modifier.weight(1f))
                    DetailCell("SALIDA (CHECK-OUT)", checkoutStr, Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DetailCell("ESTADÍA", nightsStr, Modifier.weight(1f))
                    DetailCell("OCUPANTES", guestsStr, Modifier.weight(1f))
                }
            }

            // 3. Bloque Financiero Completo (Total · Abonado · Saldo Pendiente)
            val finShape = remember { RoundedCornerShape(14.dp) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(finShape)
                    .background(if (hasPendingBalance) Color(0x1FF59E0B) else Color(0x1A10B981))
                    .border(
                        1.dp,
                        if (hasPendingBalance) AccentAmber.copy(alpha = 0.50f) else AccentEmerald.copy(alpha = 0.42f),
                        finShape
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "RESUMEN DE PAGO",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.2.sp,
                        color = if (hasPendingBalance) Color(0xFFFCD34D) else Color(0xFF6EE7B7)
                    )
                    Text(
                        text = if (hasPendingBalance) stay.balanceMessage.ifBlank { "Saldo pendiente" } else "Cuenta al día ✓",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (hasPendingBalance) Color(0xFFFCD34D) else Color(0xFF6EE7B7),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (stay.isOccupied && (stay.totalAmount > 0L || stay.prepaidAmount > 0L || stay.balance > 0L)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MoneyMetric("TOTAL", "$${clpFormatter.format(stay.totalAmount)}", Color.White, Modifier.weight(1f))
                        MoneyMetric("ABONADO", "$${clpFormatter.format(stay.prepaidAmount)}", Color(0xFF6EE7B7), Modifier.weight(1f))
                        MoneyMetric(
                            label = "PENDIENTE",
                            value = if (stay.balance > 0L) "$${clpFormatter.format(stay.balance)}" else "$0",
                            valueColor = if (stay.balance > 0L) Color(0xFFFCD34D) else Color(0xFF6EE7B7),
                            modifier = Modifier.weight(1f)
                        )
                        if (hasPendingBalance) {
                            BookingActionPill(
                                text = "Pagar",
                                iconName = "card",
                                filled = true,
                                onClick = onPayBalance
                            )
                        }
                    }
                } else {
                    Text(
                        text = if (stay.isOccupied) {
                            "Reserva registrada vía ${stay.bookingSource.ifBlank { "El Boom" }} · Sin montos pendientes."
                        } else {
                            "Horarios oficiales: Check-in 15:00 hrs · Check-out 11:00 hrs · Silencio ${propertyInfo.quietHours.ifBlank { "23:00 a 11:00 hrs" }}."
                        },
                        fontSize = 11.5.sp,
                        color = Color(0xFFE2E8F0),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // =====================================================================
        // COLUMNA DERECHA (43%): FOTO DE CABAÑA + ACCIONES + WI-FI QR
        // =====================================================================
        Column(
            modifier = Modifier
                .weight(0.43f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Tarjeta fotográfica de tu cabaña
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(cardShape)
                    .background(SurfaceCard)
                    .border(1.dp, BorderHairline, cardShape)
            ) {
                AsyncImage(
                    model = heroImageRequest,
                    fallback = painterResource(R.drawable.bg_stay_cinematic),
                    error = painterResource(R.drawable.bg_stay_cinematic),
                    contentDescription = unit.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                val scrim = remember {
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.45f to Color(0x40050A14),
                        1.0f to Color(0xEB050A14)
                    )
                }
                Box(modifier = Modifier.fillMaxSize().background(scrim))

                if (hasTinaja) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xCC1E1505))
                            .border(1.dp, AccentAmber.copy(alpha = 0.70f), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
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

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = dynamicCabin?.name?.ifBlank { unit.name } ?: unit.name,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$capacity pers · $area m² · $bathrooms baño${if (bathrooms > 1) "s" else ""} · Estacionamiento",
                        fontSize = 11.sp,
                        color = Color(0xFFE2E8F0),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 2. Fila de 2 botones principales (Video Tour + Galería)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BookingActionPill(
                    text = "Video Tour",
                    iconName = "play",
                    filled = true,
                    focusRequester = primaryFocus,
                    modifier = Modifier.weight(1f),
                    onClick = onPlayVideo
                )
                BookingActionPill(
                    text = if (photoCount > 0) "Fotos ($photoCount)" else "Ver Fotos",
                    iconName = "star",
                    filled = false,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenGallery
                )
            }

            // 3. Tarjeta compacta Wi-Fi Starlink QR + Recepción (108dp exactos, cero desborde)
            val qrPayload = remember(stay.wifiNetwork, stay.wifiPassword) {
                "WIFI:T:WPA;S:${stay.wifiNetwork};P:${stay.wifiPassword};;"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(108.dp)
                    .clip(cardShape)
                    .background(SurfaceCard)
                    .border(1.dp, AccentCyan.copy(alpha = 0.25f), cardShape)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .padding(5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    QrCodeView(
                        content = qrPayload,
                        modifier = Modifier.size(74.dp)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "WI-FI STARLINK",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.2.sp,
                        color = AccentCyan
                    )
                    Text(
                        text = "Red: ${stay.wifiNetwork}",
                        fontSize = 11.5.sp,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Clave: ${stay.wifiPassword}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Recepción: ${stay.hostWhatsappFormatted}",
                        fontSize = 10.sp,
                        color = TvTokens.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun MetaBadge(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    val shape = remember { RoundedCornerShape(10.dp) }
    Row(
        modifier = modifier
            .clip(shape)
            .background(SurfaceSubtle)
            .border(1.dp, accent.copy(alpha = 0.28f), shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.7.sp,
            color = TvTokens.TextMuted,
            maxLines = 1
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = value,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DetailCell(label: String, value: String, modifier: Modifier = Modifier) {
    val shape = remember { RoundedCornerShape(12.dp) }
    Column(
        modifier = modifier
            .clip(shape)
            .background(SurfaceSubtle)
            .border(1.dp, Color.White.copy(alpha = 0.06f), shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.9.sp,
            color = TvTokens.TextMuted,
            maxLines = 1
        )
        Text(
            text = value,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MoneyMetric(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            text = label,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = TvTokens.TextMuted,
            maxLines = 1
        )
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.Black,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun BookingGalleryView(
    images: List<String>,
    selectedIndex: Int,
    cabinName: String,
    onSelectIndex: (Int) -> Unit
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val viewportShape = remember { RoundedCornerShape(18.dp) }

    var displayedIndex by remember { mutableIntStateOf(selectedIndex) }
    LaunchedEffect(selectedIndex) {
        delay(110)
        displayedIndex = selectedIndex
    }

    val currentPhotoUrl = images.getOrNull(displayedIndex)
    val mainImageRequest = remember(currentPhotoUrl) {
        ImageRequest.Builder(context)
            .data(currentPhotoUrl ?: R.drawable.bg_stay_cinematic)
            .size(1280, 720)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .crossfade(160)
            .build()
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(viewportShape)
                .background(Color(0xFF040812))
                .border(1.dp, BorderHairline, viewportShape),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = mainImageRequest,
                contentDescription = "Foto ${displayedIndex + 1} de $cabinName",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(14.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xCC060D1C))
                    .border(1.dp, AccentCyan.copy(alpha = 0.45f), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    text = if (images.isNotEmpty()) "Foto ${selectedIndex + 1} de ${images.size} · $cabinName" else cabinName,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }

        if (images.isNotEmpty()) {
            LazyRow(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                itemsIndexed(
                    items = images,
                    key = { idx, url -> "$idx-$url" },
                    contentType = { _, _ -> "booking_thumb" }
                ) { index, imgUrl ->
                    BookingGalleryThumb(
                        imgUrl = imgUrl,
                        isSelected = index == selectedIndex,
                        onSelect = { onSelectIndex(index) }
                    )
                }
            }
        }
    }
}

@Composable
private fun BookingGalleryThumb(
    imgUrl: String,
    isSelected: Boolean,
    onSelect: () -> Unit
) {
    val context = LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()

    LaunchedEffect(isFocused) {
        if (isFocused) onSelect()
    }

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.07f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 460f),
        label = "booking_thumb_scale"
    )
    val liftPx = with(LocalDensity.current) { (-3).dp.toPx() }
    val lift by animateFloatAsState(
        targetValue = if (isFocused) liftPx else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 460f),
        label = "booking_thumb_lift"
    )
    val shape = remember { RoundedCornerShape(10.dp) }
    val req = remember(imgUrl) {
        ImageRequest.Builder(context)
            .data(imgUrl)
            .size(240, 135)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .crossfade(false)
            .build()
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationY = lift
            alpha = if (isFocused || isSelected) 1f else 0.72f
        }
    ) {
        Box(
            modifier = Modifier
                .size(width = 114.dp, height = 64.dp)
                .clip(shape)
                .background(SurfaceCard)
                .border(
                    width = if (isFocused) 2.dp else 1.dp,
                    color = when {
                        isFocused -> AccentCyan
                        isSelected -> AccentCyan.copy(alpha = 0.65f)
                        else -> BorderHairline
                    },
                    shape = shape
                )
                .clickable(interactionSource = interaction, indication = null, onClick = onSelect)
                .focusable(interactionSource = interaction)
        ) {
            AsyncImage(
                model = req,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (isFocused) {
                Box(modifier = Modifier.fillMaxSize().background(Color(0x1C00E5FF)))
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .width(34.dp)
                .height(2.dp)
                .background(if (isFocused || isSelected) AccentCyan else Color.Transparent, RoundedCornerShape(50))
        )
    }
}

@Composable
private fun BookingRoomsView(
    unit: AccommodationUnit,
    dynamicCabin: DynamicCabinDetails?
) {
    val cardShape = remember { RoundedCornerShape(18.dp) }
    val bedrooms = dynamicCabin?.bedrooms ?: emptyList()
    val amenities = dynamicCabin?.amenities?.takeIf { it.isNotEmpty() } ?: unit.amenities
    val capacity = dynamicCabin?.capacity?.takeIf { it > 0 } ?: unit.capacity
    val area = dynamicCabin?.area?.takeIf { it > 0 } ?: unit.area
    val bathrooms = dynamicCabin?.bathrooms?.takeIf { it > 0 } ?: unit.bathrooms
    val viewText = dynamicCabin?.view?.ifBlank { unit.view } ?: unit.view

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DetailCell("CAPACIDAD", "$capacity personas", Modifier.weight(1f))
            DetailCell("SUPERFICIE", "$area m²", Modifier.weight(1f))
            DetailCell("BAÑOS", "$bathrooms baño${if (bathrooms > 1) "s" else ""}", Modifier.weight(1f))
            DetailCell("VISTA", viewText, Modifier.weight(1.35f))
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1.05f)
                    .fillMaxHeight()
                    .clip(cardShape)
                    .background(SurfaceCard)
                    .border(1.dp, BorderHairline, cardShape)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "DISTRIBUCIÓN DE DORMITORIOS",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.3.sp,
                    color = AccentCyan
                )
                if (bedrooms.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(bedrooms) { idx, rm ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(SurfaceSubtle)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(Color(0x2600E5FF)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${idx + 1}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Black,
                                        color = AccentCyan
                                    )
                                }
                                Column {
                                    Text(
                                        text = rm.name,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = rm.bedsDescription.ifBlank { "Camas equipadas" },
                                        fontSize = 11.5.sp,
                                        color = Color(0xFFCBD5E1),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = dynamicCabin?.bedsSummary?.ifBlank { unit.bedsDescription } ?: unit.bedsDescription,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        color = Color.White
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
                    .clip(cardShape)
                    .background(SurfaceCard)
                    .border(1.dp, BorderHairline, cardShape)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "EQUIPAMIENTO INCLUIDO",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.3.sp,
                    color = AccentAmber
                )
                val rows = remember(amenities) { amenities.chunked(2) }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(rows.size) { rowIdx ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rows[rowIdx].forEach { amen ->
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(SurfaceSubtle)
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text("✓", fontSize = 11.5.sp, fontWeight = FontWeight.Black, color = AccentEmerald)
                                    Text(
                                        text = amen,
                                        fontSize = 11.5.sp,
                                        color = Color.White,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        lineHeight = 14.sp
                                    )
                                }
                            }
                            if (rows[rowIdx].size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BookingWifiContactView(
    unit: AccommodationUnit,
    stay: GuestStayInfo,
    propertyInfo: DynamicPropertyInfo,
    onShowPhoneToast: () -> Unit
) {
    val cardShape = remember { RoundedCornerShape(18.dp) }
    val qrPayload = remember(stay.wifiNetwork, stay.wifiPassword) {
        "WIFI:T:WPA;S:${stay.wifiNetwork};P:${stay.wifiPassword};;"
    }

    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Izquierda: QR grande Wi-Fi Starlink
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(cardShape)
                .background(SurfaceCard)
                .border(1.dp, AccentCyan.copy(alpha = 0.30f), cardShape)
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "WI-FI STARLINK SATELITAL",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.5.sp,
                color = AccentCyan
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Escanea el código con la cámara de tu celular",
                fontSize = 12.sp,
                color = Color(0xFFCBD5E1)
            )
            Spacer(modifier = Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .size(164.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White)
                    .padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                QrCodeView(
                    content = qrPayload,
                    modifier = Modifier.size(148.dp)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DetailCell("RED WI-FI", stay.wifiNetwork, Modifier.weight(1f))
                DetailCell("CLAVE", stay.wifiPassword, Modifier.weight(1f))
            }
        }

        // Derecha: Recepción + Horarios y Estacionamiento
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(cardShape)
                    .background(SurfaceCard)
                    .border(1.dp, BorderHairline, cardShape)
                    .padding(20.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "ATENCIÓN AL HUÉSPED",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.3.sp,
                        color = AccentEmerald
                    )
                    Text(
                        text = "Recepción El Boom",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White
                    )
                    Text(
                        text = "Para leña, tinaja privada, toallas o cualquier consulta escríbenos por WhatsApp.",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = Color(0xFFCBD5E1),
                        maxLines = 2
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stay.hostWhatsappFormatted,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF6EE7B7)
                    )
                    BookingActionPill(
                        text = "Ver contacto",
                        iconName = "chat",
                        filled = true,
                        onClick = onShowPhoneToast
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.95f)
                    .clip(cardShape)
                    .background(SurfaceCard)
                    .border(1.dp, BorderHairline, cardShape)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "DATOS PRÁCTICOS",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.3.sp,
                    color = AccentCyan
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailCell("CHECK-IN", stay.checkinOfficialTime.ifBlank { "15:00 hrs" }, Modifier.weight(1f))
                    DetailCell("CHECK-OUT", stay.checkoutOfficialTime.ifBlank { "11:00 hrs" }, Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailCell("SILENCIO", propertyInfo.quietHours.ifBlank { "23:00 a 11:00" }, Modifier.weight(1f))
                    DetailCell("ESTACIONAMIENTO", unit.parkingNumber.replace("Estacionamiento techado ", "Techado "), Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun BookingTabPill(
    label: String,
    selected: Boolean,
    focusRequester: FocusRequester?,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 440f),
        label = "booking_tab_scale"
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            isFocused -> AccentCyan
            selected -> Color(0x2B00E5FF)
            else -> Color.Transparent
        },
        animationSpec = tween(140),
        label = "booking_tab_bg"
    )
    val shape = remember { RoundedCornerShape(50) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bgColor)
            .border(
                width = if (selected && !isFocused) 1.dp else 0.dp,
                color = if (selected && !isFocused) AccentCyan.copy(alpha = 0.55f) else Color.Transparent,
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 13.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (isFocused || selected) FontWeight.ExtraBold else FontWeight.Medium,
            color = when {
                isFocused -> Color(0xFF030712)
                selected -> AccentCyan
                else -> Color(0xFFCBD5E1)
            },
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun BookingActionPill(
    text: String,
    iconName: String,
    filled: Boolean,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 440f),
        label = "booking_action_scale"
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            isFocused -> AccentCyan
            filled -> Color(0x2E00E5FF)
            else -> SurfaceSubtle
        },
        animationSpec = tween(140),
        label = "booking_action_bg"
    )
    val shape = remember { RoundedCornerShape(50) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bgColor)
            .border(
                width = if (isFocused) 1.5.dp else 1.dp,
                color = if (isFocused) AccentCyan else AccentCyan.copy(alpha = if (filled) 0.60f else 0.25f),
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        TvIcon(
            name = iconName,
            size = 13.dp,
            color = if (isFocused) Color(0xFF030712) else AccentCyan
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = if (isFocused) Color(0xFF030712) else Color.White,
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun formatFullDate(raw: String): String {
    val clean = raw.trim()
    if (clean.isBlank()) return ""
    val parts = clean.take(10).split("-")
    if (parts.size == 3 && parts[0].length == 4) {
        val months = listOf("Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic")
        val y = parts[0].toIntOrNull()
        val m = parts[1].toIntOrNull()?.minus(1)
        val d = parts[2].toIntOrNull()
        if (y != null && m != null && m in 0..11 && d != null) {
            return "$d ${months[m]} $y"
        }
    }
    return clean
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
