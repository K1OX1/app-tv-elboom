package cl.elboomlicanray.tvlauncher.presentation.modals.weather

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import cl.elboomlicanray.tvlauncher.R
import cl.elboomlicanray.tvlauncher.domain.model.DayForecast
import cl.elboomlicanray.tvlauncher.domain.model.HourlyForecast
import cl.elboomlicanray.tvlauncher.domain.model.WeatherInfo
import cl.elboomlicanray.tvlauncher.presentation.components.TvIcon
import cl.elboomlicanray.tvlauncher.presentation.home.ActivityDialog as Dialog
import cl.elboomlicanray.tvlauncher.presentation.theme.TvTokens
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import kotlinx.coroutines.delay
import java.util.Locale

private val WxObsidianGlass = Color(0xBD040812)
private val WxObsidianDeep = Color(0xD9050A14)
private val WxCyan = Color(0xFF00E5FF)
private val WxAmber = Color(0xFFFBBF24)
private val WxBorderSubtle = Color(0x22FFFFFF)

/**
 * Experiencia Cinematográfica a Pantalla Completa del Clima (Licán Ray · Lago Calafquén).
 *
 * - Ocupa el 100% de la pantalla con fotografía panorámica real de Licán Ray y atmósfera dinámica
 *   (resplandor solar dorado para días despejados, bruma alpina para nublados, lluvia sutil GPU en días de lluvia).
 * - Selector inferior de 7 días 100% navegable con D-Pad: al moverse día por día actualiza
 *   instantáneamente temperatura, condición, recomendación turística, evolución por horas (08:00 a 23:00),
 *   humedad, viento, probabilidad y mm de lluvia, índice UV y amanecer/atardecer.
 * - Márgenes seguros contra overscan HDMI (46dp horizontal) y foco celeste sin bordes blancos.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun WeatherWeeklyForecastDialog(
    weather: WeatherInfo,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val days = remember(weather.weeklyForecast) { weather.weeklyForecast.take(7) }
    var selectedDayIndex by remember { mutableIntStateOf(0) }
    val safeIndex = selectedDayIndex.coerceIn(0, (days.size - 1).coerceAtLeast(0))
    val selectedDay = days.getOrNull(safeIndex)

    // Debounce breve del fondo escénico (120ms) para navegación 60 FPS al recorrer los 7 días rápido
    var displayedBgDayIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(safeIndex) {
        delay(120)
        displayedBgDayIndex = safeIndex
    }

    val firstDayFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val entrance = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        entrance.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
        delay(60)
        try {
            firstDayFocus.requestFocus()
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

        val bgWeatherCode = days.getOrNull(displayedBgDayIndex)?.weatherCode ?: weather.weatherCode
        val activeCode = if (safeIndex == 0) weather.weatherCode else (selectedDay?.weatherCode ?: weather.weatherCode)
        val isRainyDay = activeCode in 51..99
        val isSunnyDay = activeCode <= 1

        val bgDrawable = remember(bgWeatherCode) { resolveWeatherBackdrop(bgWeatherCode) }
        val bgRequest = remember(bgDrawable) {
            ImageRequest.Builder(context)
                .data(bgDrawable)
                .size(1280, 720)
                .precision(Precision.INEXACT)
                .bitmapConfig(Bitmap.Config.RGB_565)
                .crossfade(220)
                .build()
        }

        // Degradados atmosféricos memorizados (obsidiana cálida/oscura — jamás azul plano)
        val leftScrim = remember {
            Brush.horizontalGradient(
                0.00f to Color(0xEB03060E),
                0.42f to Color(0xBD03060E),
                0.72f to Color(0x7803060E),
                1.00f to Color(0x9E03060E)
            )
        }
        val bottomScrim = remember {
            Brush.verticalGradient(
                0.0f to Color.Transparent,
                0.45f to Color(0x7803060E),
                1.0f to Color(0xF503060E)
            )
        }
        val topScrim = remember {
            Brush.verticalGradient(
                0.0f to Color(0xCC03060E),
                1.0f to Color.Transparent
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF03060E))
                .graphicsLayer {
                    val p = entrance.value
                    alpha = p
                    val s = 0.98f + (0.02f * p)
                    scaleX = s
                    scaleY = s
                }
        ) {
            // 1. FOTOGRAFÍA PANORÁMICA REAL DE LICÁN RAY A PANTALLA COMPLETA
            AsyncImage(
                model = bgRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            // 2. TINTE ATMOSFÉRICO DINÁMICO SEGÚN EL CLIMA DEL DÍA SELECCIONADO
            val atmosphereTint by animateColorAsState(
                targetValue = when {
                    activeCode >= 95 -> Color(0x4A0F172A) // Tormenta profunda
                    isRainyDay -> Color(0x3D0B1324)       // Lluvia fresca
                    isSunnyDay -> Color(0x1FF59E0B)       // Calidez solar dorada
                    else -> Color(0x26080E1A)             // Parcial/nublado alpino
                },
                animationSpec = tween(320),
                label = "wx_atmosphere_tint"
            )
            Box(modifier = Modifier.fillMaxSize().background(atmosphereTint))
            Box(modifier = Modifier.fillMaxSize().background(leftScrim))
            Box(modifier = Modifier.fillMaxWidth().height(100.dp).align(Alignment.TopCenter).background(topScrim))
            Box(modifier = Modifier.fillMaxWidth().height(185.dp).align(Alignment.BottomCenter).background(bottomScrim))

            // 3. EFECTO SUTIL DE LLUVIA GPU-ONLY (solo si el día seleccionado tiene lluvia/tormenta)
            if (isRainyDay) {
                SubtleRainOverlay(
                    isStorm = activeCode >= 95,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // 4. CAPA PRINCIPAL DE CONTENIDO (CON MARGEN ANTI-OVERSCAN 46dp)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 46.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // -----------------------------------------------------------------
                // CABECERA SUPERIOR
                // -----------------------------------------------------------------
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                                .height(28.dp)
                                .background(WxCyan, RoundedCornerShape(50))
                        )
                        Column {
                            Text(
                                text = "CLIMA EN LICÁN RAY",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 1.6.sp,
                                color = Color.White
                            )
                            Text(
                                text = "Lago Calafquén · Selecciona un día abajo para ver su detalle",
                                fontSize = 10.5.sp,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Pill en vivo de temperatura actual
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(WxObsidianGlass)
                                .border(1.dp, WxBorderSubtle, RoundedCornerShape(50))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF10B981))
                            )
                            Text(
                                text = "AHORA · ${kotlin.math.round(weather.temperatureC).toInt()}°C · ${weather.conditionDescription}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1
                            )
                        }

                        WeatherFullClosePill(
                            focusRequester = closeFocus,
                            onClick = onDismiss
                        )
                    }
                }

                // -----------------------------------------------------------------
                // ZONA CENTRAL: HERO DEL DÍA SELECCIONADO + EVOLUCIÓN POR HORAS
                // -----------------------------------------------------------------
                val isToday = safeIndex == 0
                val displayDayTitle = when {
                    isToday -> "HOY · ${(selectedDay?.fullDayLabel ?: "En vivo").uppercase()}"
                    else -> (selectedDay?.fullDayLabel ?: "${selectedDay?.dayOfWeek ?: ""} ${selectedDay?.dayNumber ?: ""}").uppercase()
                }
                val displayCondition = if (isToday) weather.conditionDescription else (selectedDay?.conditionDescription ?: weather.conditionDescription)
                val displayFeelsLike = if (isToday) kotlin.math.round(weather.feelsLikeC).toInt() else (selectedDay?.feelsLikeMaxC ?: 18)
                val displayHumidity = if (isToday) weather.humidityPercent else (selectedDay?.humidityPercent ?: 55)
                val displayWind = if (isToday) weather.windKmH else (selectedDay?.windKmH ?: 10)
                val displayRainProb = selectedDay?.rainProbPercent ?: weather.rainProbPercent
                val displayRainMm = selectedDay?.precipitationMm ?: 0.0
                val displayUv = selectedDay?.uvIndexMax ?: 5.0
                val displaySunrise = selectedDay?.sunrise ?: "06:15"
                val displaySunset = selectedDay?.sunset ?: "21:00"
                val activeHourly = remember(selectedDay, weather.hourlyForecast, isToday) {
                    selectedDay?.hourlySlots?.takeIf { it.isNotEmpty() } ?: weather.hourlyForecast.take(6)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // IZQUIERDA (58%): GRAN HERO METEOROLÓGICO + RECOMENDACIÓN + TELEMETRÍA
                    Column(
                        modifier = Modifier
                            .weight(0.58f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = displayDayTitle,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.6.sp,
                                color = WxCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                Weather3DIcon(
                                    weatherCode = activeCode,
                                    size = 86.dp
                                )
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.Bottom,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text(
                                            text = if (isToday) {
                                                "${kotlin.math.round(weather.temperatureC).toInt()}°"
                                            } else {
                                                "${selectedDay?.maxTempC ?: 18}°"
                                            },
                                            fontSize = 62.sp,
                                            fontWeight = FontWeight.Black,
                                            color = Color.White,
                                            lineHeight = 62.sp
                                        )
                                        Column(modifier = Modifier.padding(bottom = 8.dp)) {
                                            Text(
                                                text = displayCondition,
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "Máx ${selectedDay?.maxTempC ?: 20}°  ·  Mín ${selectedDay?.minTempC ?: 10}°",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFFE2E8F0)
                                            )
                                        }
                                    }
                                }
                            }

                            // Recomendación inteligente para huéspedes de El Boom
                            val recommendation = remember(activeCode, selectedDay?.maxTempC) {
                                buildGuestWeatherTip(activeCode, selectedDay?.maxTempC ?: 20)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(WxObsidianGlass)
                                    .border(1.dp, WxCyan.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (isRainyDay) WxAmber else WxCyan)
                                )
                                Text(
                                    text = recommendation,
                                    fontSize = 11.5.sp,
                                    color = Color(0xFFE2E8F0),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Barra inferior de 6 métricas clave del día seleccionado
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(WxObsidianDeep)
                                .border(1.dp, WxBorderSubtle, RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            WxStatColumn("SENSACIÓN", "${displayFeelsLike}°")
                            WxDivider()
                            WxStatColumn("HUMEDAD", "$displayHumidity%")
                            WxDivider()
                            WxStatColumn("VIENTO", "$displayWind km/h")
                            WxDivider()
                            WxStatColumn(
                                label = "LLUVIA",
                                value = if (displayRainMm >= 0.5) "$displayRainProb% · ${String.format(Locale.US, "%.1f", displayRainMm)}mm" else "$displayRainProb%",
                                valueColor = if (displayRainProb >= 40) Color(0xFF7DD3FC) else Color.White
                            )
                            WxDivider()
                            WxStatColumn(
                                label = "ÍNDICE UV",
                                value = "${String.format(Locale.US, "%.0f", displayUv)} ${uvLevelLabel(displayUv)}",
                                valueColor = if (displayUv >= 8.0) WxAmber else Color.White
                            )
                            WxDivider()
                            WxStatColumn("SOL", "$displaySunrise – $displaySunset")
                        }
                    }

                    // DERECHA (42%): PANEL FLOTANTE DE EVOLUCIÓN POR HORAS DEL DÍA SELECCIONADO
                    val panelShape = remember { RoundedCornerShape(18.dp) }
                    Column(
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight()
                            .clip(panelShape)
                            .background(WxObsidianGlass)
                            .border(1.dp, WxBorderSubtle, panelShape)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "EVOLUCIÓN POR HORAS",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.3.sp,
                                color = WxCyan
                            )
                            Text(
                                text = "${selectedDay?.dayOfWeek ?: "HOY"} ${selectedDay?.dayNumber ?: ""}",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFCBD5E1)
                            )
                        }

                        val dayMinT = remember(activeHourly) { activeHourly.minOfOrNull { it.tempC } ?: 8 }
                        val dayMaxT = remember(activeHourly) { activeHourly.maxOfOrNull { it.tempC } ?: 26 }
                        val span = (dayMaxT - dayMinT).coerceAtLeast(1).toFloat()

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            activeHourly.take(6).forEach { slot ->
                                HourlyDetailRow(
                                    slot = slot,
                                    fraction = ((slot.tempC - dayMinT) / span).coerceIn(0.18f, 1f)
                                )
                            }
                        }
                    }
                }

                // -----------------------------------------------------------------
                // FRANJA INFERIOR: SELECTOR INTERACTIVO DE 7 DÍAS (D-PAD IZQ / DER)
                // -----------------------------------------------------------------
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    days.forEachIndexed { idx, day ->
                        DaySelectorCard(
                            day = day,
                            isSelected = idx == safeIndex,
                            focusRequester = if (idx == 0) firstDayFocus else null,
                            onSelect = { selectedDayIndex = idx },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DaySelectorCard(
    day: DayForecast,
    isSelected: Boolean,
    focusRequester: FocusRequester?,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()

    LaunchedEffect(isFocused) {
        if (isFocused) onSelect()
    }

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.06f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 460f),
        label = "wx_day_scale"
    )
    val liftPx = with(LocalDensity.current) { (-4).dp.toPx() }
    val lift by animateFloatAsState(
        targetValue = if (isFocused) liftPx else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 460f),
        label = "wx_day_lift"
    )
    val accentProgress by animateFloatAsState(
        targetValue = if (isFocused || isSelected) 1f else 0f,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "wx_day_bar"
    )
    val shape = remember { RoundedCornerShape(14.dp) }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = lift
                alpha = if (isFocused || isSelected) 1f else 0.78f
            }
            .clip(shape)
            .background(
                when {
                    isFocused -> Color(0xE00A192E)
                    isSelected -> Color(0xD4071122)
                    else -> WxObsidianGlass
                }
            )
            .border(
                width = if (isFocused) 2.dp else if (isSelected) 1.2.dp else 1.dp,
                color = when {
                    isFocused -> WxCyan
                    isSelected -> WxCyan.copy(alpha = 0.55f)
                    else -> WxBorderSubtle
                },
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onSelect)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 6.dp, vertical = 9.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = day.dayOfWeek,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (isFocused || isSelected) WxCyan else Color.White,
                maxLines = 1
            )
            Text(
                text = day.dayNumber,
                fontSize = 10.5.sp,
                color = TvTokens.TextMuted,
                maxLines = 1
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Weather3DIcon(
            weatherCode = day.weatherCode,
            size = 34.dp
        )

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${day.maxTempC}°",
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
                color = Color.White
            )
            Text(
                text = "${day.minTempC}°",
                fontSize = 12.sp,
                color = Color(0xFF94A3B8)
            )
        }

        Text(
            text = if (day.rainProbPercent >= 25) "💧 ${day.rainProbPercent}%" else day.conditionDescription,
            fontSize = 9.sp,
            color = if (day.rainProbPercent >= 25) Color(0xFF7DD3FC) else Color(0xFF94A3B8),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(4.dp))

        Box(
            modifier = Modifier
                .width(34.dp)
                .height(2.5.dp)
                .graphicsLayer {
                    scaleX = accentProgress
                    alpha = accentProgress
                }
                .background(WxCyan, RoundedCornerShape(50))
        )
    }
}

@Composable
private fun HourlyDetailRow(slot: HourlyForecast, fraction: Float) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = slot.hourLabel,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFFCBD5E1),
            modifier = Modifier.width(42.dp)
        )
        Weather3DIcon(
            weatherCode = slot.weatherCode,
            size = 24.dp
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(5.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.10f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(listOf(WxCyan, WxAmber)),
                        RoundedCornerShape(50)
                    )
            )
        }
        Text(
            text = "${slot.tempC}°",
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Black,
            color = Color.White,
            modifier = Modifier.width(30.dp)
        )
        Text(
            text = if (slot.rainProbPercent >= 15) "💧${slot.rainProbPercent}%" else "",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF7DD3FC),
            modifier = Modifier.width(42.dp)
        )
    }
}

@Composable
private fun WxStatColumn(label: String, value: String, valueColor: Color = Color.White) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            color = valueColor,
            maxLines = 1
        )
    }
}

@Composable
private fun WxDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(22.dp)
            .background(Color.White.copy(alpha = 0.14f))
    )
}

@Composable
private fun WeatherFullClosePill(
    focusRequester: FocusRequester,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.06f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 440f),
        label = "wx_close_scale"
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
            .background(if (isFocused) WxCyan else WxObsidianGlass)
            .border(
                width = 1.2.dp,
                color = if (isFocused) WxCyan else WxCyan.copy(alpha = 0.35f),
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        TvIcon(
            name = "chevron_left",
            size = 12.dp,
            color = if (isFocused) Color(0xFF030712) else WxCyan
        )
        Text(
            text = "Cerrar",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (isFocused) Color(0xFF030712) else Color.White,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * Animación atmosférica ultra-liviana de gotas diagonales de lluvia (solo activa en días de lluvia/tormenta).
 */
@Composable
private fun SubtleRainOverlay(isStorm: Boolean, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "wx_rain_loop")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isStorm) 900 else 1300, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wx_rain_phase"
    )
    val dropColor = if (isStorm) Color(0x2EA5F3FC) else Color(0x20BAE6FD)
    Canvas(modifier = modifier) {
        val count = if (isStorm) 24 else 16
        for (i in 0 until count) {
            val seedX = ((i * 73 + 19) % 100) / 100f
            val seedOffset = ((i * 37) % 100) / 100f
            val yFrac = (phase + seedOffset) % 1f
            val x = size.width * seedX
            val y = size.height * yFrac
            val len = if (isStorm) 26f else 18f
            drawLine(
                color = dropColor,
                start = Offset(x, y),
                end = Offset(x - 6f, y + len),
                strokeWidth = 1.4f,
                cap = StrokeCap.Round
            )
        }
    }
}

@DrawableRes
private fun resolveWeatherBackdrop(code: Int): Int = when (code) {
    0, 1 -> R.drawable.bg_calafquen_perfect
    2, 3, 45, 48 -> R.drawable.bg_calafquen_clean
    else -> R.drawable.bg_licanray_sunset
}

private fun uvLevelLabel(uv: Double): String = when {
    uv >= 8.0 -> "Muy alto"
    uv >= 6.0 -> "Alto"
    uv >= 3.0 -> "Moderado"
    else -> "Bajo"
}

private fun buildGuestWeatherTip(code: Int, maxTemp: Int): String = when {
    code >= 95 -> "Día ideal para relajarse en la cabaña, estufa Bosca a leña y tinaja privada."
    code in 51..86 -> "Lluvia sureña: excelente momento para Termas Geométricas o tinaja caliente."
    code <= 1 && maxTemp >= 23 -> "Clima ideal para Playa Grande, Península Ziwilwe y deportes en el lago."
    code <= 2 -> "Jornada agradable para recorrer miradores, senderos y el borde del Lago Calafquén."
    else -> "Cielo cubierto y fresco: perfecto para paseos por Villarrica, Coñaripe o termas."
}
