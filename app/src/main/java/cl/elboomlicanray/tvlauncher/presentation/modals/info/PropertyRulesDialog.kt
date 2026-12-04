package cl.elboomlicanray.tvlauncher.presentation.modals.info

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import cl.elboomlicanray.tvlauncher.R
import cl.elboomlicanray.tvlauncher.domain.model.DynamicPropertyInfo
import cl.elboomlicanray.tvlauncher.presentation.components.TvIcon
import cl.elboomlicanray.tvlauncher.presentation.components.qr.QrCodeView
import cl.elboomlicanray.tvlauncher.presentation.home.ActivityDialog as Dialog
import cl.elboomlicanray.tvlauncher.presentation.i18n.AppStrings
import cl.elboomlicanray.tvlauncher.presentation.i18n.AppStringsCatalog
import cl.elboomlicanray.tvlauncher.presentation.theme.TvTokens
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision

private data class InfoTabSpec(
    val id: String,
    val title: String,
    @DrawableRes val imageRes: Int
)

private val InfoBgDark = Color(0xFF050A14)
private val InfoCardBg = Color(0xFF0D192E)
private val InfoTileBg = Color(0xFF12223D)
private val InfoBorder = Color(0x1EFFFFFF)
private val InfoCyan = Color(0xFF00E5FF)
private val InfoAmber = Color(0xFFF59E0B)
private val InfoEmerald = Color(0xFF10B981)
private val InfoCoral = Color(0xFFF87171)

/**
 * Sección "Información de tu estadía" rediseñada desde cero para Smart TV.
 *
 * - Margen seguro contra overscan HDMI (`42dp` horizontal), 0 desbordes en 960×540dp.
 * - Cabecera única con 5 pestañas horizontales (Horarios, Normas, Tinajas, Mascotas, Preguntas)
 *   con foco celeste GPU-only sin bordes blancos.
 * - Contenido en 2 columnas limpias: tarjetas estructuradas a la izquierda + ficha visual/QR a la derecha.
 * - Imágenes locales decodificadas a 520×340 RGB_565 (ultra liviano, 60 FPS).
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PropertyRulesDialog(
    propertyInfo: DynamicPropertyInfo,
    selectedLanguage: String = "ES",
    onDismiss: () -> Unit
) {
    val strings = remember(selectedLanguage) { AppStringsCatalog.get(selectedLanguage) }
    val tabs = remember(strings) {
        listOf(
            InfoTabSpec("horarios", strings.tabSchedules, R.drawable.bg_info_horarios),
            InfoTabSpec("normas", strings.tabRules, R.drawable.bg_info_normas),
            InfoTabSpec("tinajas", strings.tabHotTubs, R.drawable.bg_info_tinajas),
            InfoTabSpec("mascotas", strings.tabPets, R.drawable.bg_info_mascotas),
            InfoTabSpec("preguntas", strings.tabFaq, R.drawable.bg_info_preguntas)
        )
    }

    var selectedIndex by remember { mutableIntStateOf(0) }
    val firstTabFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val entrance = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        entrance.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
        try {
            firstTabFocus.requestFocus()
        } catch (_: Exception) {
            try {
                closeFocus.requestFocus()
            } catch (_: Exception) {}
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true
        )
    ) {
        BackHandler(onBack = onDismiss)

        val backdrop = remember {
            Brush.radialGradient(
                colors = listOf(Color(0xFF0A1830), Color(0xFF060E1E), InfoBgDark),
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 42.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // =====================================================================
                // BARRA SUPERIOR LIMPIA: TÍTULO + 5 PESTAÑAS + CERRAR
                // =====================================================================
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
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
                                .background(InfoCyan, RoundedCornerShape(50))
                        )
                        Column {
                            Text(
                                text = strings.infoStayTitle.uppercase(),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 1.2.sp,
                                color = Color.White,
                                maxLines = 1
                            )
                            Text(
                                text = strings.infoStaySubtitle,
                                fontSize = 10.sp,
                                color = TvTokens.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(InfoCardBg)
                            .border(1.dp, InfoBorder, RoundedCornerShape(50))
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        tabs.forEachIndexed { idx, tab ->
                            InfoCategoryPill(
                                label = tab.title,
                                selected = selectedIndex == idx,
                                focusRequester = if (idx == 0) firstTabFocus else null,
                                onFocus = { selectedIndex = idx },
                                onClick = { selectedIndex = idx }
                            )
                        }
                    }

                    InfoClosePill(
                        label = strings.close,
                        focusRequester = closeFocus,
                        onClick = onDismiss
                    )
                }

                // =====================================================================
                // CONTENIDO PRINCIPAL EN 2 COLUMNAS (62% TARJETAS · 38% VISUAL/RESUMEN)
                // =====================================================================
                val activeTab = tabs[selectedIndex]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Columna Izquierda (62%): Tarjetas de datos hechas a la medida
                    Box(
                        modifier = Modifier
                            .weight(0.62f)
                            .fillMaxHeight()
                    ) {
                        when (selectedIndex) {
                            0 -> SchedulesGrid(propertyInfo, strings)
                            1 -> RulesGrid(strings)
                            2 -> HotTubsList(propertyInfo, strings)
                            3 -> PetsList(propertyInfo, strings)
                            else -> FaqsGrid(propertyInfo, strings)
                        }
                    }

                    // Columna Derecha (38%): Foto ambiental enmarcada + tarjeta contextual
                    InfoRightContextColumn(
                        selectedIndex = selectedIndex,
                        imageRes = activeTab.imageRes,
                        title = activeTab.title,
                        propertyInfo = propertyInfo,
                        strings = strings,
                        modifier = Modifier
                            .weight(0.38f)
                            .fillMaxHeight()
                    )
                }
            }
        }
    }
}

@Composable
private fun SchedulesGrid(propertyInfo: DynamicPropertyInfo, strings: AppStrings) {
    val quietHours = remember(propertyInfo.quietHours) { extractHours(propertyInfo.quietHours, "23:00 – 11:00") }
    val checkIn = remember(propertyInfo.checkIn) { extractHours(propertyInfo.checkIn, "15:00 – 22:00") }
    val checkOut = remember(propertyInfo.checkOut) { extractHours(propertyInfo.checkOut, "09:00 – 11:00") }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = strings.schedulesHeading,
            fontSize = 20.sp,
            fontWeight = FontWeight.Black,
            color = Color.White,
            maxLines = 1
        )
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            InfoDataCard(
                eyebrow = strings.silenceTitle.uppercase(),
                highlight = quietHours,
                description = strings.silenceDesc,
                accent = InfoAmber,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
            InfoDataCard(
                eyebrow = strings.checkinTitle.uppercase(),
                highlight = checkIn,
                description = strings.checkinDesc,
                accent = InfoCyan,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            InfoDataCard(
                eyebrow = strings.checkoutTitle.uppercase(),
                highlight = checkOut,
                description = strings.checkoutDesc,
                accent = InfoCyan,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
            InfoDataCard(
                eyebrow = strings.woodStoveTitle.uppercase(),
                highlight = strings.woodStoveNotice,
                description = strings.woodStoveDesc,
                accent = InfoEmerald,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
    }
}

@Composable
private fun RulesGrid(strings: AppStrings) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = strings.rulesHeading,
            fontSize = 20.sp,
            fontWeight = FontWeight.Black,
            color = Color.White,
            maxLines = 1
        )
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            InfoDataCard(
                eyebrow = strings.familyEnvTitle.uppercase(),
                highlight = strings.familyEnvHighlight,
                description = strings.familyEnvDesc,
                accent = InfoCyan,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
            InfoDataCard(
                eyebrow = strings.speedLimitTitle.uppercase(),
                highlight = strings.speedLimitHighlight,
                description = strings.speedLimitDesc,
                accent = InfoAmber,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            InfoDataCard(
                eyebrow = strings.firePreventionTitle.uppercase(),
                highlight = strings.firePreventionHighlight,
                description = strings.firePreventionDesc,
                accent = InfoCoral,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
            InfoDataCard(
                eyebrow = strings.gateSecurityTitle.uppercase(),
                highlight = strings.gateSecurityHighlight,
                description = strings.gateSecurityDesc,
                accent = InfoEmerald,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
    }
}

@Composable
private fun HotTubsList(propertyInfo: DynamicPropertyInfo, strings: AppStrings) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Text(
            text = strings.hotTubsHeading,
            fontSize = 20.sp,
            fontWeight = FontWeight.Black,
            color = Color.White,
            maxLines = 1
        )
        InfoDataCard(
            eyebrow = strings.tubPrepTitle.uppercase(),
            highlight = strings.tubPrepHighlight,
            description = propertyInfo.tinajasNotice.ifBlank { strings.tubPrepNotice },
            accent = InfoAmber,
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
        InfoDataCard(
            eyebrow = strings.tubFeatureTitle.uppercase(),
            highlight = strings.tubFeatureHighlight,
            description = strings.tubFeatureDesc,
            accent = InfoCyan,
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
        InfoDataCard(
            eyebrow = strings.tubBookingTitle.uppercase(),
            highlight = "${strings.tubBookingHighlight} ${propertyInfo.hostWhatsapp}",
            description = strings.tubBookingDesc,
            accent = InfoEmerald,
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
    }
}

@Composable
private fun PetsList(propertyInfo: DynamicPropertyInfo, strings: AppStrings) {
    val feeFormatted = remember(propertyInfo.petFeePerNight) {
        "$" + propertyInfo.petFeePerNight.toString().reversed().chunked(3).joinToString(".").reversed()
    }
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Text(
            text = strings.petsHeading,
            fontSize = 20.sp,
            fontWeight = FontWeight.Black,
            color = Color.White,
            maxLines = 1
        )
        InfoDataCard(
            eyebrow = strings.petAdmissionTitle.uppercase(),
            highlight = "${propertyInfo.petAllowedTypes} · Máx. ${propertyInfo.petMaxAllowed} mascota",
            description = propertyInfo.petRequirement.ifBlank { strings.petAdmissionDesc },
            accent = InfoCyan,
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
        InfoDataCard(
            eyebrow = strings.petFeeTitle.uppercase(),
            highlight = "$feeFormatted ${strings.petFeePerNightSuffix}",
            description = strings.petFeeDesc,
            accent = InfoAmber,
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
        InfoDataCard(
            eyebrow = strings.petCareTitle.uppercase(),
            highlight = strings.petCareHighlight,
            description = strings.petCareDesc,
            accent = InfoEmerald,
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
    }
}

@Composable
private fun FaqsGrid(propertyInfo: DynamicPropertyInfo, strings: AppStrings) {
    val items = remember(propertyInfo, strings) {
        if (propertyInfo.faqs.isNotEmpty()) {
            propertyInfo.faqs.take(4).map { it.question to it.answer }
        } else {
            val wifiAnswer = try {
                String.format(strings.faqWifiAnswer, propertyInfo.wifiNetwork, propertyInfo.wifiPassword)
            } catch (_: Exception) {
                "Starlink Wi-Fi · ${propertyInfo.wifiNetwork} / ${propertyInfo.wifiPassword}"
            }
            listOf(
                strings.faqWifiQuestion to wifiAnswer,
                strings.faqWaterQuestion to strings.faqWaterAnswer,
                strings.faqSuppliesQuestion to strings.faqSuppliesAnswer,
                strings.faqParkingQuestion to strings.faqParkingAnswer
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = strings.faqHeading,
            fontSize = 20.sp,
            fontWeight = FontWeight.Black,
            color = Color.White,
            maxLines = 1
        )
        val rows = items.chunked(2)
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                rowItems.forEach { (q, a) ->
                    InfoDataCard(
                        eyebrow = "PREGUNTA FRECUENTE",
                        highlight = q,
                        description = a,
                        accent = InfoCyan,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
                if (rowItems.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun InfoRightContextColumn(
    selectedIndex: Int,
    @DrawableRes imageRes: Int,
    title: String,
    propertyInfo: DynamicPropertyInfo,
    strings: AppStrings,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cardShape = remember { RoundedCornerShape(18.dp) }
    val imgReq = remember(imageRes) {
        ImageRequest.Builder(context)
            .data(imageRes)
            .size(520, 320)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .crossfade(160)
            .build()
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Fotografía ambiental encuadrada
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(cardShape)
                .background(InfoCardBg)
                .border(1.dp, InfoBorder, cardShape)
        ) {
            AsyncImage(
                model = imgReq,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            val scrim = remember {
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.55f to Color(0x40050A14),
                    1.0f to Color(0xE8050A14)
                )
            }
            Box(modifier = Modifier.fillMaxSize().background(scrim))
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(14.dp)
            ) {
                Text(
                    text = "ALOJAMIENTOS EL BOOM",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.2.sp,
                    color = InfoCyan
                )
                Text(
                    text = title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                    maxLines = 1
                )
            }
        }

        // Panel contextual inferior (QR Tinaja / Recepción / Wi-Fi)
        if (selectedIndex == 2) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(124.dp)
                    .clip(cardShape)
                    .background(InfoCardBg)
                    .border(1.dp, InfoEmerald.copy(alpha = 0.45f), cardShape)
                    .padding(14.dp),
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
                        content = "https://wa.me/56972694597?text=Hola,%20quisiera%20agendar%20una%20tinaja%20de%20agua%20caliente",
                        modifier = Modifier.size(82.dp)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = strings.tubQrBadge,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp,
                        color = InfoEmerald,
                        maxLines = 1
                    )
                    Text(
                        text = strings.tubQrScan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = strings.tubQrLeadTime,
                        fontSize = 10.sp,
                        color = TvTokens.TextMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(124.dp)
                    .clip(cardShape)
                    .background(InfoCardBg)
                    .border(1.dp, InfoCyan.copy(alpha = 0.25f), cardShape)
                    .padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (selectedIndex == 4) "WI-FI STARLINK SATELITAL" else "RECEPCIÓN Y ASISTENCIA",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.2.sp,
                    color = InfoCyan
                )
                if (selectedIndex == 4) {
                    Text(
                        text = "Red: ${propertyInfo.wifiNetwork}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Clave: ${propertyInfo.wifiPassword}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Black,
                        color = InfoCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = "¿Necesitas ayuda durante tu estadía?",
                        fontSize = 12.sp,
                        color = Color(0xFFCBD5E1),
                        maxLines = 2
                    )
                    Text(
                        text = "WhatsApp: ${propertyInfo.hostWhatsapp}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black,
                        color = Color(0xFF6EE7B7),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoDataCard(
    eyebrow: String,
    highlight: String,
    description: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val shape = remember { RoundedCornerShape(16.dp) }
    Column(
        modifier = modifier
            .clip(shape)
            .background(InfoCardBg)
            .border(1.dp, InfoBorder, shape)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(12.dp)
                        .background(accent, RoundedCornerShape(50))
                )
                Text(
                    text = eyebrow,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.1.sp,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = highlight,
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
                color = Color.White,
                maxLines = 2,
                lineHeight = 19.sp,
                overflow = TextOverflow.Ellipsis
            )
        }

        Text(
            text = description,
            fontSize = 11.5.sp,
            color = Color(0xFFBAC4D0),
            lineHeight = 15.5.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun InfoCategoryPill(
    label: String,
    selected: Boolean,
    focusRequester: FocusRequester?,
    onFocus: () -> Unit,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()

    LaunchedEffect(isFocused) {
        if (isFocused) onFocus()
    }

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 440f),
        label = "info_tab_scale"
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            isFocused -> InfoCyan
            selected -> Color(0x2B00E5FF)
            else -> Color.Transparent
        },
        animationSpec = tween(140),
        label = "info_tab_bg"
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
                color = if (selected && !isFocused) InfoCyan.copy(alpha = 0.55f) else Color.Transparent,
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (isFocused || selected) FontWeight.ExtraBold else FontWeight.Medium,
            color = when {
                isFocused -> Color(0xFF030712)
                selected -> InfoCyan
                else -> Color(0xFFCBD5E1)
            },
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun InfoClosePill(
    label: String,
    focusRequester: FocusRequester,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 440f),
        label = "info_close_scale"
    )
    val shape = remember { RoundedCornerShape(50) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .focusRequester(focusRequester)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(if (isFocused) InfoCyan else InfoTileBg)
            .border(
                width = 1.2.dp,
                color = if (isFocused) InfoCyan else InfoCyan.copy(alpha = 0.30f),
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        TvIcon(
            name = "chevron_left",
            size = 12.dp,
            color = if (isFocused) Color(0xFF030712) else InfoCyan
        )
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (isFocused) Color(0xFF030712) else Color.White,
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun extractHours(raw: String, default: String): String {
    if (raw.isBlank()) return default
    val regex = Regex("(\\d{1,2}:\\d{2})\\s*(?:a|–|-|hasta)\\s*(\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE)
    val match = regex.find(raw)
    if (match != null) {
        return "${match.groupValues[1]} – ${match.groupValues[2]}"
    }
    return raw.take(26)
}
