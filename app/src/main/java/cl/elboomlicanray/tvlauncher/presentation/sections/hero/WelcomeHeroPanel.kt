package cl.elboomlicanray.tvlauncher.presentation.sections.hero

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.tv.material3.Button
import cl.elboomlicanray.tvlauncher.presentation.home.ActivityDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import cl.elboomlicanray.tvlauncher.R
import cl.elboomlicanray.tvlauncher.domain.model.GuestStayInfo
import cl.elboomlicanray.tvlauncher.domain.model.ScreenStayState
import cl.elboomlicanray.tvlauncher.presentation.components.TvIcon
import cl.elboomlicanray.tvlauncher.presentation.theme.TvTokens
import cl.elboomlicanray.tvlauncher.presentation.i18n.AppStringsCatalog
import coil.compose.AsyncImage
import java.text.NumberFormat
import java.util.Locale

/**
 * Panel Hero Izquierdo: Bienvenida y Estado de la Reserva.
 *
 * Basado estrictamente en la imagen de referencia:
 * - Capa oscura sobre fotografía real de cabaña para legibilidad perfecta.
 * - "¡Bienvenido, huésped!" (o nombre dinámico).
 * - "Tu alojamiento" y nombre real de la unidad ("Cabaña N°1").
 * - Insignia "✓ RESERVA CONFIRMADA".
 * - Filas de Check-in, Check-out y Saldo pendiente con datos reales.
 * - Acción interactiva con D-Pad "Pagar saldo en el sitio web" cuando existe saldo pendiente.
 */
/**
 * Desglosa la descripción de camas en la cantidad y tipos de sábanas requeridas para el personal de preparación.
 */


@Composable
fun WelcomeHeroPanel(
    unitName: String,
    guestStay: GuestStayInfo,
    cabinImageUrl: String? = null,
    selectedLanguage: String = "ES",
    isPairedSession: Boolean = true,
    modifier: Modifier = Modifier,
    onPayBalance: () -> Unit = {},
    onDismissCleaningOrWelcomeGuest: () -> Unit = {},
    onOpenQrPairing: () -> Unit = {}
) {
    val strings = remember(selectedLanguage) { AppStringsCatalog.get(selectedLanguage) }

        // Nombre completo del huésped (sin cortar apellidos; la tipografía se ajusta automáticamente)
    val guestDisplayName = remember(guestStay.guestFullName, guestStay.guestFirstName) {
        when {
            guestStay.guestFullName.isNotBlank() -> guestStay.guestFullName.trim()
            guestStay.guestFirstName.isNotBlank() -> guestStay.guestFirstName.trim()
            else -> strings.guestFallback
        }
    }

    // Formateo exacto con día de la semana + fecha (ej: "Vie 4 Dic · 15:00 hrs")
    val checkinText = remember(guestStay.checkinDate, guestStay.checkinOfficialTime) {
        val officialTime = guestStay.checkinOfficialTime.ifBlank { "15:00 hrs" }
        val timeClean = if (officialTime.endsWith("hrs", ignoreCase = true)) officialTime else "$officialTime hrs"
        val formatted = formatHeroExactDayDate(guestStay.checkinDate)
        if (formatted.isNotBlank()) {
            "$formatted · $timeClean"
        } else {
            "Desde $timeClean"
        }
    }

    val checkoutText = remember(guestStay.checkoutDate, guestStay.checkoutOfficialTime) {
        val officialTime = guestStay.checkoutOfficialTime.ifBlank { "11:00 hrs" }
        val timeClean = if (officialTime.endsWith("hrs", ignoreCase = true)) officialTime else "$officialTime hrs"
        val formatted = formatHeroExactDayDate(guestStay.checkoutDate)
        if (formatted.isNotBlank() && !guestStay.checkoutDate.contains("Salida", ignoreCase = true)) {
            "$formatted · $timeClean"
        } else {
            "Hasta $timeClean"
        }
    }

    // Formateo de saldo
    val hasPendingBalance = guestStay.isOccupied && !guestStay.isPaid
    val clpFormatter = remember { NumberFormat.getIntegerInstance(Locale("es", "CL")) }
    val balanceText = when {
        hasPendingBalance && guestStay.balance > 0L -> "$${clpFormatter.format(guestStay.balance)} CLP pendiente"
        hasPendingBalance -> guestStay.balanceMessage.ifBlank { "Pendiente de pago" }
        else -> "Cuenta al día ✓"
    }

    val heroShape = remember { RoundedCornerShape(20.dp) }
    val entranceProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entranceProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
        )
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                alpha = entranceProgress.value
                translationY = (1f - entranceProgress.value) * 14f
            }
            .clip(heroShape)
            .background(TvTokens.CardBackgroundRest)
            .border(
                1.2.dp,
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.28f),
                        Color.White.copy(alpha = 0.08f)
                    )
                ),
                heroShape
            )
    ) {
        // 1. Fotografía real de cabaña alineada a la derecha (decodificada a 720x420 RGB_565)
        val context = androidx.compose.ui.platform.LocalContext.current
        val photoModel = if (isPairedSession && !cabinImageUrl.isNullOrBlank() && !cabinImageUrl.contains("postimg.cc")) {
            cabinImageUrl
        } else {
            R.drawable.bg_cabana
        }
        val heroPhotoRequest = remember(photoModel) {
            coil.request.ImageRequest.Builder(context)
                .data(photoModel)
                .size(720, 420)
                .precision(coil.size.Precision.INEXACT)
                .bitmapConfig(android.graphics.Bitmap.Config.RGB_565)
                .crossfade(false)
                .build()
        }
        AsyncImage(
            model = heroPhotoRequest,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.CenterEnd,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = 0.82f }
        )

        // 2. Degradado horizontal oscuro para legibilidad garantizada desde el sofá
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to Color(0xFF030816),
                        0.46f to Color(0xFF030816).copy(alpha = 0.98f),
                        0.68f to Color(0xFF030816).copy(alpha = 0.52f),
                        1.0f to Color(0xFF030816).copy(alpha = 0.08f)
                    )
                )
        )

        // 3. Bisel especular de cristal Apple TV (Frosted glass sheen superior)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.22f),
                            Color.White.copy(alpha = 0.05f),
                            Color.Transparent
                        )
                    )
                )
        )

        // 4. Contenido interior estructurado
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 22.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            if (!isPairedSession) {
                Column {
                    Text(
                        text = "BIENVENIDO A",
                        color = TvTokens.CyanNeon,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Alojamientos El Boom",
                        color = Color.White,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-0.5).sp,
                        lineHeight = 34.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TvIcon(name = "home", size = 17.dp, color = Color.White)
                        Spacer(modifier = Modifier.width(7.dp))
                        Column {
                            Text("Licán Ray · Lago Calafquén", color = TvTokens.TextMuted, fontSize = 10.sp)
                            Text("Televisor sin cabaña vinculada", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x3338BDF8))
                        .border(1.dp, Color(0xCC38BDF8), RoundedCornerShape(50))
                        .padding(horizontal = 11.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "🔓 MODO PÚBLICO · CERO DATOS PRIVADOS",
                        color = TvTokens.BlueSky,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    )
                }

                Text(
                    text = "Disfruta TV en vivo, streaming, clima y guía turística. Vincula este televisor con código QR para activar reservas y datos de una cabaña.",
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                val pairInteraction = remember { MutableInteractionSource() }
                val isPairFocused by pairInteraction.collectIsFocusedAsState()
                val pairScale by animateFloatAsState(
                    targetValue = if (isPairFocused) 1.03f else 1.0f,
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
                    label = "pair_scale"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { scaleX = pairScale; scaleY = pairScale }
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isPairFocused) Color(0x5200E5FF) else Color(0x2600E5FF), RoundedCornerShape(10.dp))
                        .border(if (isPairFocused) 1.8.dp else 1.dp, TvTokens.CyanNeon, RoundedCornerShape(10.dp))
                        .focusable(interactionSource = pairInteraction)
                        .onKeyEvent { keyEvent ->
                            if (keyEvent.type == KeyEventType.KeyUp && (keyEvent.key == Key.DirectionCenter || keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)) {
                                onOpenQrPairing()
                                true
                            } else false
                        }
                        .clickable(interactionSource = pairInteraction, indication = null, onClick = onOpenQrPairing)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TvIcon(name = "external", size = 14.dp, color = TvTokens.CyanNeon)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Vincular televisor con código QR",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    TvIcon(name = "chevron_right", size = 11.dp, color = TvTokens.CyanNeon)
                }
            } else {
            val isCleaning = guestStay.screenState == ScreenStayState.CLEANING
            val isPrepared = guestStay.screenState == ScreenStayState.PREPARED
            val isStandby = guestStay.screenState == ScreenStayState.STANDBY

            val headerPrefix = when {
                isCleaning -> "PREPARACIÓN DE ALOJAMIENTO"
                else -> strings.welcomePrefix
            }

            val headerPrefixColor = when {
                isCleaning -> Color(0xFFF59E0B)
                else -> TvTokens.CyanNeon
            }

            val headerMainTitle = when {
                isCleaning -> "Aseo y Preparación"
                isStandby -> "Alojamiento disponible"
                else -> guestDisplayName
            }

            val badgeText = when {
                isCleaning -> "🧹 PREPARACIÓN Y ASEO PENDIENTE"
                isPrepared -> "✓ ALOJAMIENTO PREPARADO · BIENVENIDO"
                isStandby -> "ALOJAMIENTO DISPONIBLE"
                else -> strings.bookingConfirmed
            }

            val badgeColor = when {
                isCleaning -> Color(0xFFF59E0B)
                isPrepared -> Color(0xFF10B981)
                isStandby -> Color(0xFF38BDF8)
                else -> Color(0xFF10B981)
            }

            val badgeBg = when {
                isCleaning -> Color(0x33F59E0B)
                isPrepared -> Color(0x3310B981)
                isStandby -> Color(0x3338BDF8)
                else -> Color(0x3310B981)
            }

            val badgeTextColor = when {
                isCleaning -> Color(0xFFFDE047)
                isPrepared -> TvTokens.EmeraldSuccessText
                isStandby -> TvTokens.BlueSky
                else -> TvTokens.EmeraldSuccessText
            }

            // TÍTULO Y ALOJAMIENTO
            Column {
                Text(
                    text = if (isCleaning) unitName else headerPrefix,
                    color = headerPrefixColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isCleaning) "Preparación de alojamiento" else headerMainTitle,
                    color = Color.White,
                    fontSize = if (headerMainTitle.length > 20) 24.sp else 30.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-0.5).sp,
                    lineHeight = if (headerMainTitle.length > 20) 28.sp else 34.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(5.dp))

                // Fila Tu Alojamiento
                if (!isCleaning) Row(verticalAlignment = Alignment.CenterVertically) {
                    TvIcon(
                        name = "home",
                        size = 17.dp,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Column {
                        Text(
                            text = strings.yourAccommodation,
                            color = TvTokens.TextMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = unitName,
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Estado de reserva
            if (!isCleaning) Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(badgeBg)
                    .border(1.dp, badgeColor.copy(alpha = 0.8f), RoundedCornerShape(50))
                    .padding(horizontal = 11.dp, vertical = 4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(badgeColor),
                    contentAlignment = Alignment.Center
                ) {
                    TvIcon(
                        name = if (isCleaning) "settings" else "check",
                        size = 9.dp,
                        color = Color.White,
                        strokeWidth = 2.6f
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = badgeText,
                    color = badgeTextColor,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
            }

            if (isCleaning) {
                val clean = guestStay.cleaningInfo
                val arrival = guestStay.nextGuestInfo
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val sheets = when {
                        clean.sheetDetails.isNotBlank() -> clean.sheetDetails
                        clean.sheetTotal == 0 -> "Trae propias (0 juegos)"
                        clean.sheetTotal != null && clean.sheetTotal > 0 -> "${clean.sheetTotal} juegos"
                        else -> ""
                    }
                    if (sheets.isNotBlank()) {
                        Text("Sábanas · $sheets", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    arrival?.let {
                        Text(it.fullName, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                        listOf(it.peopleLabel, it.pets?.let { has -> if (has) "Con mascota" else "Sin mascota" }.orEmpty(),
                            it.phone).filter { value -> value.isNotBlank() }.forEach { value ->
                            Text(value, color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                // FICHA DE HUÉSPED (EN ESTADÍA / PREPARADO / ACTIVO)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Check-in detallado
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TvIcon(name = "calendar", size = 13.dp, color = TvTokens.CyanNeon)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = "Llegada", color = TvTokens.TextSlate, fontSize = 11.sp)
                        }
                        Text(text = checkinText, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }

                    // Check-out detallado
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TvIcon(name = "calendar", size = 13.dp, color = TvTokens.TextSlate)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = "Salida", color = TvTokens.TextSlate, fontSize = 11.sp)
                        }
                        Text(text = checkoutText, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }

                    // Huéspedes / Ocupantes
                    val totalP = guestStay.totalGuests.coerceAtLeast(1)
                    val adP = guestStay.adultsCount.coerceAtLeast(1)
                    val chP = guestStay.childrenCount
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TvIcon(name = "user", size = 13.dp, color = TvTokens.TextSlate)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = "Ocupantes", color = TvTokens.TextSlate, fontSize = 11.sp)
                        }
                        val occLabel = when {
                            chP > 0 && adP + chP == totalP -> "$totalP personas ($adP Ad · $chP Niñ)"
                            chP > 0 -> "$totalP personas ($chP Niñ)"
                            else -> "$totalP persona${if (totalP > 1) "s" else ""}"
                        }
                        Text(
                            text = occLabel,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Estado de cuenta / Estadía
                    val hasFinancialInfo = guestStay.totalAmount > 0L || guestStay.prepaidAmount > 0L || guestStay.balance > 0L || !guestStay.isPaid
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TvIcon(name = if (hasFinancialInfo) "card" else "moon", size = 13.dp, color = TvTokens.TextSlate)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (hasFinancialInfo) "Estado de cuenta" else "Estadía",
                                color = TvTokens.TextSlate,
                                fontSize = 11.sp
                            )
                        }
                        Text(
                            text = if (hasFinancialInfo) balanceText else guestStay.stayProgress.ifBlank { "En curso" },
                            color = if (hasFinancialInfo && hasPendingBalance) TvTokens.AmberPending else TvTokens.EmeraldSuccessText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // BOTÓN DE ACCIÓN RÁPIDA (PAGAR SALDO O ACTIVAR BIENVENIDA DE HUÉSPED)
            if (isCleaning && guestStay.cleaningInfo.readyToken.isNotBlank()) {
                val cleanActionInteractionSource = remember { MutableInteractionSource() }
                val isCleanActionFocused by cleanActionInteractionSource.collectIsFocusedAsState()

                val cleanScale by animateFloatAsState(
                    targetValue = if (isCleanActionFocused) 1.03f else 1.0f,
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
                    label = "clean_scale"
                )

                var confirming by remember(unitName, guestStay.cleaningInfo.readyToken) { mutableStateOf(false) }
                if (confirming) {
                    ActivityDialog(onDismissRequest = { confirming = false }) {
                        val cancelFocus = remember { FocusRequester() }
                        Column(
                            modifier = Modifier.widthIn(max = 460.dp)
                                .background(Color(0xFF101D29), RoundedCornerShape(16.dp))
                                .padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text("¿Marcar $unitName como lista?", color = Color.White,
                                fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text("Confirma solo si el aseo terminó y la cabaña ya puede recibir al huésped. Al confirmar, el sitio puede avisarle de inmediato que ya puede ingresar.",
                                color = Color(0xFFE2E8F0), fontSize = 15.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                Button(onClick = { confirming = false }, modifier = Modifier.focusRequester(cancelFocus)) {
                                    Text("Cancelar")
                                }
                                Button(onClick = {
                                    if (confirming) {
                                        confirming = false
                                        onDismissCleaningOrWelcomeGuest()
                                    }
                                }) { Text("Sí, marcar lista") }
                            }
                        }
                        LaunchedEffect(Unit) { cancelFocus.requestFocus() }
                    }
                }
                val buttonLabel = "Marcar alojamiento listo"
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = cleanScale
                                scaleY = cleanScale
                            }
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isCleanActionFocused) Color(0x6610B981) else Color(0x3310B981),
                                RoundedCornerShape(10.dp)
                            )
                            .border(
                                width = if (isCleanActionFocused) 1.8.dp else 1.dp,
                                color = if (isCleanActionFocused) Color(0xFF4ADE80) else Color(0xFF10B981).copy(alpha = 0.70f),
                                shape = RoundedCornerShape(10.dp)
                            )
                            .focusable(interactionSource = cleanActionInteractionSource)
                            .onKeyEvent { keyEvent ->
                                if (keyEvent.type == KeyEventType.KeyUp && (keyEvent.key == Key.DirectionCenter || keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)) {
                                    confirming = true
                                    true
                                } else false
                            }
                            .clickable(
                                interactionSource = cleanActionInteractionSource,
                                indication = null,
                                onClick = { confirming = true }
                            )
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TvIcon(
                                name = "check",
                                size = 14.dp,
                                color = if (isCleanActionFocused) Color(0xFF4ADE80) else Color.White
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = buttonLabel,
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        TvIcon(
                            name = "chevron_right",
                            size = 11.dp,
                            color = Color(0xFF4ADE80)
                        )
                    }


                }
            } else if (hasPendingBalance && !isPrepared && !isCleaning) {
                val payInteractionSource = remember { MutableInteractionSource() }
                val isPayFocused by payInteractionSource.collectIsFocusedAsState()

                val payScale by animateFloatAsState(
                    targetValue = if (isPayFocused) 1.03f else 1.0f,
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
                    label = "pay_scale"
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = payScale
                                scaleY = payScale
                            }
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isPayFocused) Color(0x5200E5FF) else Color(0x2400E5FF),
                                RoundedCornerShape(10.dp)
                            )
                            .border(
                                width = if (isPayFocused) 1.8.dp else 1.dp,
                                color = if (isPayFocused) TvTokens.CyanNeon else TvTokens.CyanNeon.copy(alpha = 0.70f),
                                shape = RoundedCornerShape(10.dp)
                            )
                            .focusable(interactionSource = payInteractionSource)
                            .onKeyEvent { keyEvent ->
                                if (keyEvent.type == KeyEventType.KeyUp && (keyEvent.key == Key.DirectionCenter || keyEvent.key == Key.Enter)) {
                                    onPayBalance()
                                    true
                                } else false
                            }
                            .clickable(
                                interactionSource = payInteractionSource,
                                indication = null,
                                onClick = onPayBalance
                            )
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TvIcon(
                                name = "external",
                                size = 14.dp,
                                color = if (isPayFocused) TvTokens.CyanNeon else Color.White
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = strings.payBalanceWeb,
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        TvIcon(
                            name = "chevron_right",
                            size = 11.dp,
                            color = TvTokens.CyanNeon
                        )
                    }

                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "Enlace personal de tu reserva",
                        color = TvTokens.TextMuted,
                        fontSize = 9.sp,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
            } else {
                // Espacio inferior limpio para preservar altura exacta y balance visual
                Spacer(modifier = Modifier.height(4.dp))
            }
            }
        }
    }
}

private fun formatHeroExactDayDate(raw: String): String {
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
            val cal = java.util.Calendar.getInstance().apply { set(y, m - 1, d) }
            val days = listOf("", "Dom", "Lun", "Mar", "Mié", "Jue", "Vie", "Sáb")
            val months = listOf("", "Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic")
            val dow = days.getOrElse(cal.get(java.util.Calendar.DAY_OF_WEEK)) { "" }
            val mon = months.getOrElse(m) { "" }
            "$dow $d $mon".trim()
        } else clean
    } catch (_: Exception) {
        clean
    }
}
