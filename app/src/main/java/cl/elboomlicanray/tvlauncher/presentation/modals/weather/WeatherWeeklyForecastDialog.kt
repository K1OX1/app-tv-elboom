package cl.elboomlicanray.tvlauncher.presentation.modals.weather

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import cl.elboomlicanray.tvlauncher.domain.model.DayForecast
import cl.elboomlicanray.tvlauncher.domain.model.HourlyForecast
import cl.elboomlicanray.tvlauncher.domain.model.WeatherInfo
import cl.elboomlicanray.tvlauncher.presentation.home.ActivityDialog as Dialog
import cl.elboomlicanray.tvlauncher.presentation.theme.TvTokens

private val WeatherSurfaceDark = Color(0xF5071224)
private val WeatherCardSurface = Color(0xFF0E1D36)
private val WeatherCardHighlight = Color(0xFF13284A)
private val WeatherCyan = Color(0xFF00E5FF)
private val WeatherAmber = Color(0xFFFBBF24)
private val WeatherBorder = Color(0x1EFFFFFF)

/**
 * Sección de Clima rediseñada completamente para Smart TV (Licán Ray · Lago Calafquén).
 *
 * Características:
 * - Seguro contra overscan HDMI de TVs (`fillMaxWidth(0.88f)` centrado, nada se corta en los bordes).
 * - Datos reales diurnos NOAA GFS (temperatura actual, sensación térmica, humedad, viento, lluvia).
 * - Banda intermedia con próximas horas (estilo Google Weather / Apple TV).
 * - Pronóstico de 7 días con barra térmica relativa, probabilidad de lluvia y viento.
 * - Foco celeste GPU-only sin bordes blancos ni sombras pesadas.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun WeatherWeeklyForecastDialog(
    weather: WeatherInfo,
    onDismiss: () -> Unit
) {
    val closeFocusRequester = remember { FocusRequester() }
    val entrance = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        try {
            closeFocusRequester.requestFocus()
        } catch (_: Exception) {}
        entrance.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true
        )
    ) {
        val modalShape = remember { RoundedCornerShape(24.dp) }
        val bgBrush = remember {
            Brush.verticalGradient(
                colors = listOf(
                    Color(0xF80A1A36),
                    WeatherSurfaceDark,
                    Color(0xFA040A16)
                )
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .wrapContentHeight()
                .graphicsLayer {
                    val p = entrance.value
                    alpha = p
                    val s = 0.965f + (0.035f * p)
                    scaleX = s
                    scaleY = s
                }
                .clip(modalShape)
                .background(bgBrush)
                .border(1.2.dp, WeatherCyan.copy(alpha = 0.35f), modalShape)
                .padding(horizontal = 26.dp, vertical = 20.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // =====================================================================
                // 1. CABECERA ACTUAL: TEMPERATURA EN VIVO + MÉTRICAS + CERRAR
                // =====================================================================
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Weather3DIcon(
                            weatherCode = weather.weatherCode,
                            size = 54.dp
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "${kotlin.math.round(weather.temperatureC).toInt()}°",
                                    fontSize = 36.sp,
                                    fontWeight = FontWeight.Black,
                                    color = Color.White,
                                    lineHeight = 36.sp
                                )
                                Column(modifier = Modifier.padding(bottom = 3.dp)) {
                                    Text(
                                        text = weather.conditionDescription.ifBlank { "Licán Ray" },
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = WeatherCyan,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Licán Ray · Lago Calafquén",
                                        fontSize = 11.5.sp,
                                        color = TvTokens.TextMuted,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    // Telemetría actual + botón cerrar
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TelemetryChip("Sensación", "${kotlin.math.round(weather.feelsLikeC).toInt()}°")
                        TelemetryChip("Humedad", "${weather.humidityPercent}%")
                        TelemetryChip("Viento", "${weather.windKmH} km/h")
                        TelemetryChip("Lluvia", "${weather.rainProbPercent}%")

                        Spacer(modifier = Modifier.width(4.dp))

                        WeatherClosePill(
                            focusRequester = closeFocusRequester,
                            onClick = onDismiss
                        )
                    }
                }

                // =====================================================================
                // 2. BANDA INTERMEDIA: PRÓXIMAS HORAS (ESTILO GOOGLE WEATHER)
                // =====================================================================
                if (weather.hourlyForecast.isNotEmpty()) {
                    val stripShape = remember { RoundedCornerShape(16.dp) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(stripShape)
                            .background(WeatherCardSurface)
                            .border(1.dp, WeatherBorder, stripShape)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.width(96.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "PRÓXIMAS",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.2.sp,
                                color = WeatherCyan
                            )
                            Text(
                                text = "HORAS",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }

                        weather.hourlyForecast.take(6).forEach { slot ->
                            HourlySlotPill(slot = slot, modifier = Modifier.weight(1f))
                        }
                    }
                }

                // =====================================================================
                // 3. PRONÓSTICO DE 7 DÍAS CON RANGO TÉRMICO VISUAL
                // =====================================================================
                val days = weather.weeklyForecast.take(7)
                val weekMin = remember(days) { days.minOfOrNull { it.minTempC } ?: 8 }
                val weekMax = remember(days) { days.maxOfOrNull { it.maxTempC } ?: 28 }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "PRONÓSTICO A 7 DÍAS",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.4.sp,
                            color = WeatherCyan
                        )
                        Text(
                            text = "Modelo meteorológico diurno (09:00–20:00 hrs)",
                            fontSize = 10.sp,
                            color = TvTokens.TextMuted
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        days.forEachIndexed { index, day ->
                            ForecastDayCard(
                                day = day,
                                isToday = index == 0,
                                weekMin = weekMin,
                                weekMax = weekMax,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryChip(label: String, value: String) {
    val shape = remember { RoundedCornerShape(10.dp) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(shape)
            .background(WeatherCardSurface)
            .border(1.dp, WeatherBorder, shape)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label.uppercase(),
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.7.sp,
            color = TvTokens.TextMuted
        )
        Text(
            text = value,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White
        )
    }
}

@Composable
private fun HourlySlotPill(slot: HourlyForecast, modifier: Modifier = Modifier) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier.padding(horizontal = 4.dp)
    ) {
        Text(
            text = slot.hourLabel,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = TvTokens.TextMuted
        )
        Weather3DIcon(
            weatherCode = slot.weatherCode,
            size = 28.dp
        )
        Text(
            text = "${slot.tempC}°",
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Text(
            text = if (slot.rainProbPercent >= 20) "💧 ${slot.rainProbPercent}%" else " ",
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF7DD3FC)
        )
    }
}

@Composable
private fun ForecastDayCard(
    day: DayForecast,
    isToday: Boolean,
    weekMin: Int,
    weekMax: Int,
    modifier: Modifier = Modifier
) {
    val shape = remember { RoundedCornerShape(16.dp) }
    val span = (weekMax - weekMin).coerceAtLeast(1).toFloat()
    val maxFrac = ((day.maxTempC - weekMin) / span).coerceIn(0.18f, 1f)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .clip(shape)
            .background(if (isToday) WeatherCardHighlight else WeatherCardSurface)
            .border(
                width = if (isToday) 1.3.dp else 1.dp,
                color = if (isToday) WeatherCyan.copy(alpha = 0.65f) else WeatherBorder,
                shape = shape
            )
            .padding(horizontal = 6.dp, vertical = 12.dp)
    ) {
        Text(
            text = day.dayOfWeek,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.8.sp,
            color = if (isToday) WeatherCyan else Color.White,
            maxLines = 1
        )
        Text(
            text = day.dayNumber,
            fontSize = 11.sp,
            color = TvTokens.TextMuted,
            maxLines = 1
        )

        Weather3DIcon(
            weatherCode = day.weatherCode,
            size = 42.dp
        )

        Text(
            text = day.conditionDescription,
            fontSize = 9.5.sp,
            color = Color(0xFFCBD5E1),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${day.maxTempC}°",
                fontSize = 16.sp,
                fontWeight = FontWeight.Black,
                color = Color.White
            )
            Text(
                text = "${day.minTempC}°",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFF94A3B8)
            )
        }

        // Barra térmica relativa
        Box(
            modifier = Modifier
                .fillMaxWidth(0.76f)
                .height(4.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.10f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(maxFrac)
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(listOf(WeatherCyan, WeatherAmber)),
                        RoundedCornerShape(50)
                    )
            )
        }

        Text(
            text = if (day.rainProbPercent >= 25) "💧 ${day.rainProbPercent}% · ${day.windKmH} km/h" else "${day.windKmH} km/h",
            fontSize = 9.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (day.rainProbPercent >= 25) Color(0xFF7DD3FC) else TvTokens.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun WeatherClosePill(
    focusRequester: FocusRequester,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.06f else 1.0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 440f),
        label = "weather_close_scale"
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
            .background(if (isFocused) WeatherCyan else Color(0xFF13223B))
            .border(
                width = 1.2.dp,
                color = if (isFocused) WeatherCyan else WeatherCyan.copy(alpha = 0.35f),
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 15.dp, vertical = 8.dp)
    ) {
        Text(
            text = "✕",
            fontSize = 12.sp,
            fontWeight = FontWeight.Black,
            color = if (isFocused) Color(0xFF030712) else WeatherCyan
        )
        Text(
            text = "Cerrar",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = if (isFocused) Color(0xFF030712) else Color.White,
            maxLines = 1,
            softWrap = false
        )
    }
}
