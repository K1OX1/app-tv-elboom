package cl.elboomlicanray.tvlauncher.presentation.modals.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import cl.elboomlicanray.tvlauncher.data.helper.RemoteBatteryStatus
import cl.elboomlicanray.tvlauncher.presentation.components.TvBatteryIcon
import cl.elboomlicanray.tvlauncher.presentation.home.ActivityDialog as Dialog
import cl.elboomlicanray.tvlauncher.presentation.theme.TvTokens

/**
 * Diálogo de detalle de batería de controles remotos y mandos conectados.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RemoteBatteryDialog(
    batteryStatus: RemoteBatteryStatus,
    onRequestBluetoothPermission: () -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val closeFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        onRefresh()
        try {
            closeFocus.requestFocus()
        } catch (_: Exception) {}
    }

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .width(640.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF7070D19))
                .border(1.5.dp, TvTokens.CyanNeon.copy(alpha = 0.50f), RoundedCornerShape(24.dp))
                .padding(horizontal = 28.dp, vertical = 22.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TvBatteryIcon(
                        percent = batteryStatus.primaryPercent ?: 100,
                        size = 22.dp,
                        color = if (batteryStatus.isLowBattery) Color(0xFFFBBF24) else Color(0xFF34D399)
                    )
                    Column {
                        Text(
                            text = "Batería de Controles Conectados",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "Nivel reportado por controles remotos Bluetooth / mandos HID",
                            fontSize = 11.5.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (batteryStatus.devices.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF0E1729))
                            .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(14.dp))
                            .padding(18.dp)
                    ) {
                        Text(
                            text = if (batteryStatus.missingBluetoothPermission) {
                                "Se requiere permiso de Bluetooth para consultar la batería del control remoto."
                            } else {
                                "No se detectaron controles Bluetooth con lectura de batería activa (los controles infrarrojos no reportan porcentaje)."
                            },
                            fontSize = 13.sp,
                            color = Color(0xFFCBD5E1),
                            lineHeight = 18.sp
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (device in batteryStatus.devices) {
                            val pct = device.percent
                            val accent = when {
                                pct == null -> Color(0xFF94A3B8)
                                pct <= 20 -> Color(0xFFEF4444)
                                pct <= 40 -> Color(0xFFF59E0B)
                                else -> Color(0xFF10B981)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF0E1729))
                                    .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(14.dp))
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    TvBatteryIcon(percent = pct, size = 20.dp, color = accent)
                                    Column {
                                        Text(
                                            text = device.name,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                        Text(
                                            text = buildString {
                                                append(device.source.ifBlank { "Conectado" })
                                                if (device.isCharging) append(" · Cargando")
                                            },
                                            fontSize = 11.sp,
                                            color = Color(0xFF94A3B8)
                                        )
                                    }
                                }

                                Text(
                                    text = pct?.let { "$it%" } ?: "Sin lectura",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = accent
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (batteryStatus.missingBluetoothPermission) {
                        Button(
                            onClick = onRequestBluetoothPermission,
                            colors = ButtonDefaults.colors(
                                focusedContainerColor = Color(0xFFFBBF24),
                                focusedContentColor = Color.Black,
                                containerColor = Color(0xFFF59E0B)
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "Autorizar Bluetooth",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.Black,
                                softWrap = false,
                                maxLines = 1
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                    }

                    Button(
                        onClick = onRefresh,
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = TvTokens.CyanBrand,
                            focusedContentColor = Color.Black,
                            containerColor = Color(0xFF111A2C)
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Actualizar",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.focusRequester(closeFocus),
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = TvTokens.CyanBrand,
                            focusedContentColor = Color.Black,
                            containerColor = Color(0xFF1E293B)
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "✕ Cerrar",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            softWrap = false,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
