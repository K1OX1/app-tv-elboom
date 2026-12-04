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

private enum class StaySection(val label: String, val icon: String) {
    OVERVIEW("Resumen", "home"),
    GALLERY("Fotos", "star"),
    ROOMS("Camas y Espacios", "bed"),
    WIFI_CONTACT("Wi-Fi y Contacto", "wifi")
}

private val StayBgDark = Color(0xFF050A14)
private val StayPanelSurface = Color(0xFF0B1426)
private val StayCardSurface = Color(0xFF0F1B30)
private val StayBorderRest = Color(0x1EFFFFFF)
private val StayCyan = Color(0xFF00E5FF)
private val StayCyanSoft = Color(0x2400E5FF)
private val StayEmerald = Color(0xFF10B981)
private val StayAmber = Color(0xFFF59E0B)

/**
 * Sección "Mi Alojamiento" rediseñada completamente desde 0 para Android TV.
 *
 * Arquitectura Boutique Concierge en 2 zonas:
 * - Barra lateral izquierda limpia (identidad de la cabaña + 4 secciones + volver).
 * - Lienzo principal modular tipo Bento (Resumen con foto real y acciones, Galería HD a 60 FPS,
 *   Espacios/Camas + Equipamiento, y Wi-Fi Starlink QR + Recepción).
 * - Foco unificado en celeste (`#00E5FF`) con animaciones GPU-only y sin bordes blancos duros.
 * - Imágenes con dimensiones explícitas RGB_565 para consumo mínimo de RAM en TV Boxes 1-2 GB.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MyStayDialog(
    unit: AccommodationUnit,
    stay: GuestStayInfo,
    dynamicCabin: DynamicCabinDetails? = null,
    propertyInfo: DynamicPropertyInfo = DynamicPropertyInfo(),
    selectedLanguage: String = "es",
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
        val list = dynamicCabin?.images?.filter { it.isNotBlank() } ?: emptyList()
        if (list.isNotEmpty()) list else emptyList()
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

    var activeSection by remember { mutableStateOf(StaySection.OVERVIEW) }
    var selectedImageIndex by remember { mutableIntStateOf(0) }
    var isPlayingVideo by remember { mutableStateOf(false) }

    val primaryActionFocus = remember { FocusRequester() }
    val firstNavFocus = remember { FocusRequester() }
    val entranceProgress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        entranceProgress.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
        delay(80)
        try {
            primaryActionFocus.requestFocus()
        } catch (_: Exception) {
            try {
                firstNavFocus.requestFocus()
            } catch (_: Exception) {}
        }
    }

    LaunchedEffect(isPlayingVideo) {
        if (!isPlayingVideo) {
            delay(100)
            try {
                primaryActionFocus.requestFocus()
            } catch (_: Exception) {
                try {
                    firstNavFocus.requestFocus()
                } catch (_: Exception) {}
            }
        }
    }

    val handleBack: () -> Unit = {
        when {
            isPlayingVideo -> isPlayingVideo = false
            activeSection != StaySection.OVERVIEW -> activeSection = StaySection.OVERVIEW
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

        val backdropBrush = remember {
            Brush.radialGradient(
                colors = listOf(
                    Color(0xFF0B1930),
                    Color(0xFF060D1C),
                    StayBgDark
                ),
                radius = 1400f
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backdropBrush)
                .graphicsLayer {
                    val p = entranceProgress.value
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
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 32.dp, vertical = 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    // =================================================================
                    // ZONA 1: BARRA LATERAL CONCIERGE (NAVEGACIÓN LIMPIA)
                    // =================================================================
                    StaySidebarRail(
                        cabinName = cabinName,
                        cabinType = cabinType,
                        isOccupied = stay.isOccupied,
                        photoCount = allImages.size,
                        activeSection = activeSection,
                        firstNavFocus = firstNavFocus,
                        onSelectSection = { activeSection = it },
                        onClose = onDismiss,
                        modifier = Modifier
                            .width(226.dp)
                            .fillMaxHeight()
                    )

                    // =================================================================
                    // ZONA 2: LIENZO PRINCIPAL MODULAR
                    // =================================================================
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        when (activeSection) {
                            StaySection.OVERVIEW -> StayOverviewCanvas(
                                unit = unit,
                                stay = stay,
                                dynamicCabin = dynamicCabin,
                                propertyInfo = propertyInfo,
                                heroPhotoUrl = heroPhotoUrl,
                                photoCount = allImages.size,
                                primaryFocus = primaryActionFocus,
                                onPlayVideo = { isPlayingVideo = true },
                                onOpenGallery = { activeSection = StaySection.GALLERY },
                                onOpenWifi = { activeSection = StaySection.WIFI_CONTACT }
                            )

                            StaySection.GALLERY -> StayGalleryCanvas(
                                images = allImages,
                                selectedIndex = selectedImageIndex.coerceIn(0, (allImages.size - 1).coerceAtLeast(0)),
                                cabinName = cabinName,
                                onSelectIndex = { selectedImageIndex = it }
                            )

                            StaySection.ROOMS -> StayRoomsCanvas(
                                unit = unit,
                                dynamicCabin = dynamicCabin
                            )

                            StaySection.WIFI_CONTACT -> StayWifiContactCanvas(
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
private fun StaySidebarRail(
    cabinName: String,
    cabinType: String,
    isOccupied: Boolean,
    photoCount: Int,
    activeSection: StaySection,
    firstNavFocus: FocusRequester,
    onSelectSection: (StaySection) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val railShape = remember { RoundedCornerShape(20.dp) }

    Column(
        modifier = modifier
            .clip(railShape)
            .background(StayPanelSurface)
            .border(1.dp, StayBorderRest, railShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Identidad del alojamiento
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(22.dp)
                            .background(StayCyan, RoundedCornerShape(50))
                    )
                    Text(
                        text = "MI ALOJAMIENTO",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.6.sp,
                        color = StayCyan
                    )
                }

                Text(
                    text = cabinName,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                    maxLines = 2,
                    lineHeight = 24.sp,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = cabinType,
                    fontSize = 11.5.sp,
                    color = TvTokens.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                // Badge de estado de estadía
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (isOccupied) Color(0x2610B981) else StayCyanSoft)
                        .border(
                            1.dp,
                            if (isOccupied) StayEmerald.copy(alpha = 0.55f) else StayCyan.copy(alpha = 0.45f),
                            RoundedCornerShape(50)
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isOccupied) StayEmerald else StayCyan)
                    )
                    Text(
                        text = if (isOccupied) "Estadía activa" else "Disponible",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isOccupied) Color(0xFF6EE7B7) else StayCyan
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color.White.copy(alpha = 0.08f))
            )

            // Menú vertical de 4 secciones
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StaySection.entries.forEachIndexed { idx, section ->
                    val label = if (section == StaySection.GALLERY && photoCount > 0) {
                        "${section.label} ($photoCount)"
                    } else {
                        section.label
                    }
                    StayNavItem(
                        label = label,
                        iconName = section.icon,
                        selected = activeSection == section,
                        focusRequester = if (idx == 0) firstNavFocus else null,
                        onClick = { onSelectSection(section) }
                    )
                }
            }
        }

        // Botón inferior de salida
        StayActionPill(
            text = "Volver al inicio",
            iconName = "chevron_left",
            accentColor = StayCyan,
            filledByDefault = false,
            modifier = Modifier.fillMaxWidth(),
            onClick = onClose
        )
    }
}

@Composable
private fun StayNavItem(
    label: String,
    iconName: String,
    selected: Boolean,
    focusRequester: FocusRequester?,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.035f else 1.0f,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 440f),
        label = "stay_nav_scale"
    )
    val indicatorProgress by animateFloatAsState(
        targetValue = if (isFocused || selected) 1f else 0f,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "stay_nav_bar"
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            isFocused -> Color(0x3800E5FF)
            selected -> Color(0x1C00E5FF)
            else -> Color.Transparent
        },
        animationSpec = tween(140),
        label = "stay_nav_bg"
    )
    val itemShape = remember { RoundedCornerShape(12.dp) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(itemShape)
            .background(bgColor)
            .border(
                width = if (isFocused) 1.5.dp else if (selected) 1.dp else 0.dp,
                color = when {
                    isFocused -> StayCyan
                    selected -> StayCyan.copy(alpha = 0.40f)
                    else -> Color.Transparent
                },
                shape = itemShape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 12.dp, vertical = 11.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(16.dp)
                .graphicsLayer {
                    scaleY = indicatorProgress
                    alpha = indicatorProgress
                }
                .background(StayCyan, RoundedCornerShape(50))
        )
        Spacer(modifier = Modifier.width(10.dp))
        TvIcon(
            name = iconName,
            size = 16.dp,
            color = if (isFocused || selected) StayCyan else TvTokens.TextMuted
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (isFocused || selected) FontWeight.Bold else FontWeight.Medium,
            color = if (isFocused) StayCyan else if (selected) Color.White else Color(0xFFCBD5E1),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StayOverviewCanvas(
    unit: AccommodationUnit,
    stay: GuestStayInfo,
    dynamicCabin: DynamicCabinDetails?,
    propertyInfo: DynamicPropertyInfo,
    heroPhotoUrl: String?,
    photoCount: Int,
    primaryFocus: FocusRequester,
    onPlayVideo: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenWifi: () -> Unit
) {
    val context = LocalContext.current
    val cardShape = remember { RoundedCornerShape(20.dp) }
    val capacity = dynamicCabin?.capacity?.takeIf { it > 0 } ?: unit.capacity
    val area = dynamicCabin?.area?.takeIf { it > 0 } ?: unit.area
    val bathrooms = dynamicCabin?.bathrooms?.takeIf { it > 0 } ?: unit.bathrooms
    val hasTinaja = unit.hasTinaja || !dynamicCabin?.tinajaDetails.isNullOrBlank()
    val cabinDescription = remember(dynamicCabin?.description, unit.name, capacity) {
        dynamicCabin?.description?.takeIf { it.isNotBlank() }
            ?: "Alojamiento equipado en Licán Ray para $capacity personas con Wi-Fi Starlink satelital, cocina completa y estacionamiento privado."
    }

    val heroImageRequest = remember(heroPhotoUrl) {
        ImageRequest.Builder(context)
            .data(heroPhotoUrl ?: R.drawable.bg_stay_cinematic)
            .size(720, 420)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .crossfade(false)
            .build()
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // =====================================================================
        // TARJETA HERO SUPERIOR (TEXTO Y ACCIONES A LA IZQ · FOTO REAL A LA DER)
        // =====================================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.18f)
                .clip(cardShape)
                .background(StayCardSurface)
                .border(1.dp, StayBorderRest, cardShape)
        ) {
            // Lado Izquierdo: Presentación limpia + métricas + CTAs
            Column(
                modifier = Modifier
                    .weight(1.12f)
                    .fillMaxHeight()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (stay.isOccupied && stay.guestFirstName.isNotBlank()) {
                                "¡Bienvenido, ${stay.guestFirstName}!"
                            } else {
                                "ALOJAMIENTOS EL BOOM · LICÁN RAY"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp,
                            color = StayCyan
                        )
                        if (hasTinaja) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color(0x2EF59E0B))
                                    .border(1.dp, StayAmber.copy(alpha = 0.55f), RoundedCornerShape(50))
                                    .padding(horizontal = 9.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "TINAJA PRIVADA",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFFFCD34D),
                                    letterSpacing = 0.6.sp
                                )
                            }
                        }
                    }

                    Text(
                        text = dynamicCabin?.name?.ifBlank { unit.name } ?: unit.name,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = cabinDescription,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = Color(0xFFCBD5E1),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Fila de especificaciones compactas
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SpecChip("$capacity pers")
                    SpecChip("$area m²")
                    SpecChip("$bathrooms baño${if (bathrooms > 1) "s" else ""}")
                    SpecChip("Estacionamiento")
                }

                // Acciones principales (foco celeste sin borde blanco)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StayActionPill(
                        text = "Ver Video Tour",
                        iconName = "play",
                        accentColor = StayCyan,
                        filledByDefault = true,
                        focusRequester = primaryFocus,
                        onClick = onPlayVideo
                    )
                    if (photoCount > 0) {
                        StayActionPill(
                            text = "Galería ($photoCount)",
                            iconName = "star",
                            accentColor = StayCyan,
                            filledByDefault = false,
                            onClick = onOpenGallery
                        )
                    }
                    StayActionPill(
                        text = "Wi-Fi QR",
                        iconName = "wifi",
                        accentColor = StayCyan,
                        filledByDefault = false,
                        onClick = onOpenWifi
                    )
                }
            }

            // Lado Derecho: Fotografía real de la cabaña con viñeta elegante
            Box(
                modifier = Modifier
                    .weight(0.88f)
                    .fillMaxHeight()
            ) {
                AsyncImage(
                    model = heroImageRequest,
                    fallback = painterResource(R.drawable.bg_stay_cinematic),
                    error = painterResource(R.drawable.bg_stay_cinematic),
                    contentDescription = unit.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                val edgeFade = remember {
                    Brush.horizontalGradient(
                        0.0f to StayCardSurface,
                        0.28f to StayCardSurface.copy(alpha = 0.25f),
                        1.0f to Color.Transparent
                    )
                }
                Box(modifier = Modifier.fillMaxSize().background(edgeFade))
            }
        }

        // =====================================================================
        // FILA INFERIOR BENTO: 3 TARJETAS DE INFORMACIÓN ESENCIAL
        // =====================================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.82f),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Card 1: Tu Reserva / Estadía
            BentoInfoCard(
                eyebrow = if (stay.isOccupied) "TU RESERVA" else "HORARIOS OFICIALES",
                accent = StayCyan,
                modifier = Modifier.weight(1f).fillMaxHeight()
            ) {
                val checkinFriendly = remember(stay.checkinDate) { formatShortDate(stay.checkinDate) }
                val checkoutFriendly = remember(stay.checkoutDate) { formatShortDate(stay.checkoutDate) }
                if (stay.isOccupied) {
                    val totalG = stay.totalGuests.coerceAtLeast(1)
                    val adG = stay.adultsCount.coerceAtLeast(1)
                    val chG = stay.childrenCount
                    val people = "$totalG pers ($adG Ad${if (chG > 0) " · $chG Niñ" else ""})"

                    KeyValueLine("Entrada", checkinFriendly.ifBlank { stay.checkinOfficialTime })
                    KeyValueLine("Salida", checkoutFriendly.ifBlank { stay.checkoutOfficialTime })
                    KeyValueLine("Ocupantes", people)
                    KeyValueLine("Estadía", stay.stayProgress.ifBlank { "${stay.nights} noche(s)" })
                } else {
                    KeyValueLine("Check-in", "Desde ${stay.checkinOfficialTime.ifBlank { "15:00 hrs" }}")
                    KeyValueLine("Check-out", "Hasta ${stay.checkoutOfficialTime.ifBlank { "11:00 hrs" }}")
                    KeyValueLine("Silencio", propertyInfo.quietHours.ifBlank { "23:00 a 11:00 hrs" })
                    KeyValueLine("Vista", dynamicCabin?.view?.ifBlank { unit.view } ?: unit.view)
                }
            }

            // Card 2: Estado de Cuenta y Normas rápidas
            val clpFormatter = remember { NumberFormat.getIntegerInstance(Locale("es", "CL")) }
            val hasPending = stay.isOccupied && !stay.isPaid
            BentoInfoCard(
                eyebrow = "CUENTA Y HORARIOS",
                accent = if (hasPending) StayAmber else StayEmerald,
                modifier = Modifier.weight(1f).fillMaxHeight()
            ) {
                val accountStatus = when {
                    !stay.isOccupied -> "Alojamiento disponible"
                    hasPending && stay.balance > 0L -> "$${clpFormatter.format(stay.balance)} CLP pendiente"
                    hasPending -> stay.balanceMessage.ifBlank { "Pendiente de pago" }
                    else -> "Cuenta al día ✓"
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (hasPending) Color(0x28F59E0B) else Color(0x2410B981))
                        .border(
                            1.dp,
                            if (hasPending) StayAmber.copy(alpha = 0.55f) else StayEmerald.copy(alpha = 0.50f),
                            RoundedCornerShape(10.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = accountStatus,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (hasPending) Color(0xFFFCD34D) else Color(0xFF6EE7B7),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                KeyValueLine("Check-in", stay.checkinOfficialTime.ifBlank { "15:00 hrs" })
                KeyValueLine("Check-out", stay.checkoutOfficialTime.ifBlank { "11:00 hrs" })
                KeyValueLine("Silencio", propertyInfo.quietHours.ifBlank { "23:00 a 11:00" })
            }

            // Card 3: Wi-Fi Starlink Instantáneo con QR
            BentoInfoCard(
                eyebrow = "WI-FI STARLINK",
                accent = StayCyan,
                modifier = Modifier.weight(1.05f).fillMaxHeight()
            ) {
                val qrPayload = remember(stay.wifiNetwork, stay.wifiPassword) {
                    "WIFI:T:WPA;S:${stay.wifiNetwork};P:${stay.wifiPassword};;"
                }
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(92.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White)
                            .padding(5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        QrCodeView(
                            content = qrPayload,
                            modifier = Modifier.size(82.dp)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = "Escanea para conectar",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                        Text(
                            text = "Red: ${stay.wifiNetwork}",
                            fontSize = 11.sp,
                            color = TvTokens.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Clave: ${stay.wifiPassword}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = StayCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Recepción: ${stay.hostWhatsappFormatted}",
                            fontSize = 10.sp,
                            color = Color(0xFF94A3B8),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StayGalleryCanvas(
    images: List<String>,
    selectedIndex: Int,
    cabinName: String,
    onSelectIndex: (Int) -> Unit
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val viewportShape = remember { RoundedCornerShape(20.dp) }

    // Debounce breve de 110ms para que el carrusel de miniaturas corra a 60 FPS sin trabarse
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
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Visor principal panorámico
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(viewportShape)
                .background(Color(0xFF040812))
                .border(1.dp, StayBorderRest, viewportShape),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = mainImageRequest,
                contentDescription = "Foto ${displayedIndex + 1} de $cabinName",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )

            // Contador superior/inferior sutil
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xCC060D1C))
                        .border(1.dp, StayCyan.copy(alpha = 0.40f), RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = if (images.isNotEmpty()) {
                            "Foto ${selectedIndex + 1} de ${images.size} · $cabinName"
                        } else {
                            cabinName
                        },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xB3060D1C))
                        .padding(horizontal = 11.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "◀ ▶ Desplázate por las fotos",
                        fontSize = 10.5.sp,
                        color = Color(0xFFCBD5E1)
                    )
                }
            }
        }

        // Tira de miniaturas 60 FPS (decodificación exacta 240x135 RGB_565)
        if (images.isNotEmpty()) {
            LazyRow(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(86.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                itemsIndexed(
                    items = images,
                    key = { idx, url -> "$idx-$url" },
                    contentType = { _, _ -> "stay_thumb" }
                ) { index, imgUrl ->
                    StayGalleryThumb(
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
private fun StayGalleryThumb(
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
        targetValue = if (isFocused) 1.08f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 460f),
        label = "gallery_thumb_scale"
    )
    val liftPx = with(LocalDensity.current) { (-3).dp.toPx() }
    val lift by animateFloatAsState(
        targetValue = if (isFocused) liftPx else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 460f),
        label = "gallery_thumb_lift"
    )
    val shape = remember { RoundedCornerShape(10.dp) }
    val thumbReq = remember(imgUrl) {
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
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = lift
                alpha = if (isFocused || isSelected) 1f else 0.72f
            }
    ) {
        Box(
            modifier = Modifier
                .size(width = 118.dp, height = 66.dp)
                .clip(shape)
                .background(StayPanelSurface)
                .border(
                    width = if (isFocused) 2.dp else 1.dp,
                    color = when {
                        isFocused -> StayCyan
                        isSelected -> StayCyan.copy(alpha = 0.65f)
                        else -> StayBorderRest
                    },
                    shape = shape
                )
                .clickable(interactionSource = interaction, indication = null, onClick = onSelect)
                .focusable(interactionSource = interaction)
        ) {
            AsyncImage(
                model = thumbReq,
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
                .background(if (isFocused || isSelected) StayCyan else Color.Transparent, RoundedCornerShape(50))
        )
    }
}

@Composable
private fun StayRoomsCanvas(
    unit: AccommodationUnit,
    dynamicCabin: DynamicCabinDetails?
) {
    val cardShape = remember { RoundedCornerShape(20.dp) }
    val bedrooms = dynamicCabin?.bedrooms ?: emptyList()
    val amenities = (dynamicCabin?.amenities?.takeIf { it.isNotEmpty() } ?: unit.amenities)
    val capacity = dynamicCabin?.capacity?.takeIf { it > 0 } ?: unit.capacity
    val area = dynamicCabin?.area?.takeIf { it > 0 } ?: unit.area
    val bathrooms = dynamicCabin?.bathrooms?.takeIf { it > 0 } ?: unit.bathrooms
    val viewText = dynamicCabin?.view?.ifBlank { unit.view } ?: unit.view

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Cinta superior de métricas espaciales
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MetricTile("CAPACIDAD", "$capacity personas", Modifier.weight(1f))
            MetricTile("SUPERFICIE", "$area m²", Modifier.weight(1f))
            MetricTile("BAÑOS", "$bathrooms baño${if (bathrooms > 1) "s" else ""}", Modifier.weight(1f))
            MetricTile("VISTA", viewText, Modifier.weight(1.35f))
        }

        // 2 Columnas: Dormitorios + Equipamiento
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Columna Izquierda: Dormitorios y Camas
            Column(
                modifier = Modifier
                    .weight(1.05f)
                    .fillMaxHeight()
                    .clip(cardShape)
                    .background(StayCardSurface)
                    .border(1.dp, StayBorderRest, cardShape)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "DISTRIBUCIÓN DE DORMITORIOS",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.4.sp,
                    color = StayCyan
                )

                if (bedrooms.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(bedrooms) { idx, rm ->
                            val itemShape = remember { RoundedCornerShape(12.dp) }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(itemShape)
                                    .background(Color(0xFF13223B))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), itemShape)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(StayCyanSoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${idx + 1}",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Black,
                                        color = StayCyan
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = rm.name,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Text(
                                        text = rm.bedsDescription.ifBlank { "Camas listas y equipadas" },
                                        fontSize = 12.sp,
                                        color = Color(0xFFCBD5E1)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val summary = dynamicCabin?.bedsSummary?.ifBlank { unit.bedsDescription } ?: unit.bedsDescription
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF13223B))
                            .padding(16.dp)
                    ) {
                        Text(
                            text = summary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = Color.White
                        )
                    }
                }
            }

            // Columna Derecha: Equipamiento incluido en 2 sub-columnas
            Column(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
                    .clip(cardShape)
                    .background(StayCardSurface)
                    .border(1.dp, StayBorderRest, cardShape)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "EQUIPAMIENTO INCLUIDO",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.4.sp,
                    color = StayAmber
                )

                val chunked = remember(amenities) { amenities.chunked(2) }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(chunked.size) { rowIdx ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            chunked[rowIdx].forEach { item ->
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF13223B))
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Text(
                                        text = "✓",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Black,
                                        color = StayEmerald
                                    )
                                    Text(
                                        text = item,
                                        fontSize = 11.5.sp,
                                        color = Color.White,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        lineHeight = 14.sp
                                    )
                                }
                            }
                            if (chunked[rowIdx].size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StayWifiContactCanvas(
    unit: AccommodationUnit,
    stay: GuestStayInfo,
    propertyInfo: DynamicPropertyInfo,
    onShowPhoneToast: () -> Unit
) {
    val cardShape = remember { RoundedCornerShape(20.dp) }
    val qrPayload = remember(stay.wifiNetwork, stay.wifiPassword) {
        "WIFI:T:WPA;S:${stay.wifiNetwork};P:${stay.wifiPassword};;"
    }

    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Izquierda: Tarjeta Grande Wi-Fi Starlink QR
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(cardShape)
                .background(StayCardSurface)
                .border(1.dp, StayCyan.copy(alpha = 0.30f), cardShape)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "WI-FI STARLINK SATELITAL",
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.6.sp,
                color = StayCyan
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Escanea el código con la cámara de tu celular",
                fontSize = 12.5.sp,
                color = Color(0xFFCBD5E1)
            )
            Spacer(modifier = Modifier.height(18.dp))

            Box(
                modifier = Modifier
                    .size(182.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .padding(10.dp),
                contentAlignment = Alignment.Center
            ) {
                QrCodeView(
                    content = qrPayload,
                    modifier = Modifier.size(162.dp)
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF13223B))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                KeyValueLine("Nombre de red", stay.wifiNetwork)
                KeyValueLine("Contraseña", stay.wifiPassword, valueColor = StayCyan)
                KeyValueLine("Conexión", stay.wifiSpeedText.ifBlank { "Alta velocidad satelital" })
            }
        }

        // Derecha: Recepción WhatsApp + Datos prácticos
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Recepción directa
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(cardShape)
                    .background(StayCardSurface)
                    .border(1.dp, StayBorderRest, cardShape)
                    .padding(22.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "ATENCIÓN AL HUÉSPED",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.4.sp,
                        color = StayEmerald
                    )
                    Text(
                        text = "Recepción El Boom",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White
                    )
                    Text(
                        text = "¿Necesitas leña extra, tinaja, toallas o recomendaciones? Escríbenos directo por WhatsApp.",
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = Color(0xFFCBD5E1)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stay.hostWhatsappFormatted,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF6EE7B7)
                    )
                    StayActionPill(
                        text = "Ver número en pantalla",
                        iconName = "chat",
                        accentColor = StayCyan,
                        filledByDefault = true,
                        onClick = onShowPhoneToast
                    )
                }
            }

            // Horarios y Estacionamiento
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.92f)
                    .clip(cardShape)
                    .background(StayCardSurface)
                    .border(1.dp, StayBorderRest, cardShape)
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "DATOS PRÁCTICOS",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.4.sp,
                    color = StayCyan
                )
                KeyValueLine("Check-in", "Desde ${stay.checkinOfficialTime.ifBlank { "15:00 hrs" }}")
                KeyValueLine("Check-out", "Hasta ${stay.checkoutOfficialTime.ifBlank { "11:00 hrs" }}")
                KeyValueLine("Horario de silencio", propertyInfo.quietHours.ifBlank { "23:00 a 11:00 hrs" })
                val parking = stay.vehiclePlate.trim().takeIf {
                    it.isNotBlank() && !it.contains("Asignado", ignoreCase = true)
                } ?: unit.parkingNumber
                KeyValueLine("Estacionamiento", parking)
            }
        }
    }
}

@Composable
private fun BentoInfoCard(
    eyebrow: String,
    accent: Color,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = remember { RoundedCornerShape(18.dp) }
    Column(
        modifier = modifier
            .clip(shape)
            .background(StayCardSurface)
            .border(1.dp, StayBorderRest, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = eyebrow,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 1.3.sp,
            color = accent
        )
        content()
    }
}

@Composable
private fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    val shape = remember { RoundedCornerShape(14.dp) }
    Column(
        modifier = modifier
            .clip(shape)
            .background(StayCardSurface)
            .border(1.dp, StayBorderRest, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = label,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.1.sp,
            color = TvTokens.TextMuted
        )
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SpecChip(text: String) {
    val shape = remember { RoundedCornerShape(8.dp) }
    Box(
        modifier = Modifier
            .clip(shape)
            .background(Color(0xFF152542))
            .border(1.dp, Color.White.copy(alpha = 0.08f), shape)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = text,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFE2E8F0)
        )
    }
}

@Composable
private fun KeyValueLine(
    label: String,
    value: String,
    valueColor: Color = Color.White
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            color = TvTokens.TextMuted
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StayActionPill(
    text: String,
    iconName: String,
    accentColor: Color,
    filledByDefault: Boolean,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 440f),
        label = "stay_pill_scale"
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            isFocused -> accentColor
            filledByDefault -> accentColor.copy(alpha = 0.22f)
            else -> Color(0xFF13223B)
        },
        animationSpec = tween(140),
        label = "stay_pill_bg"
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
                color = if (isFocused) accentColor else accentColor.copy(alpha = if (filledByDefault) 0.55f else 0.22f),
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        TvIcon(
            name = iconName,
            size = 13.dp,
            color = if (isFocused) Color(0xFF030712) else accentColor
        )
        Spacer(modifier = Modifier.width(7.dp))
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

private fun formatShortDate(raw: String): String {
    val clean = raw.trim()
    if (clean.isBlank()) return ""
    val parts = clean.take(10).split("-")
    if (parts.size == 3 && parts[0].length == 4) {
        val months = listOf("Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic")
        val m = parts[1].toIntOrNull()?.minus(1)
        val d = parts[2].toIntOrNull()
        if (m != null && m in 0..11 && d != null) {
            return "$d ${months[m]}"
        }
    }
    return clean
}

/**
 * Overlay de reproducción de video a pantalla completa (usado por Mi Alojamiento y Guía Turística).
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
