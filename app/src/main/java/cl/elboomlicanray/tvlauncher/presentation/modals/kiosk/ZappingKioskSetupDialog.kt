package cl.elboomlicanray.tvlauncher.presentation.modals.kiosk

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cl.elboomlicanray.tvlauncher.data.helper.HomeLauncherHelper
import cl.elboomlicanray.tvlauncher.data.helper.KioskPermissionHelper
import cl.elboomlicanray.tvlauncher.presentation.home.ActivityDialog as Dialog
import cl.elboomlicanray.tvlauncher.presentation.modals.base.DialogItemRow
import cl.elboomlicanray.tvlauncher.presentation.theme.TvTokens
import cl.elboomlicanray.tvlauncher.service.KioskShellCommander
import cl.elboomlicanray.tvlauncher.service.KioskState

/**
 * Diálogo Modal: Configuración de Launcher Predeterminado y Modo Kiosco Zapping TV.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun ZappingKioskSetupDialog(
    onLaunchZapping: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var isAccessibilityEnabled by remember { mutableStateOf(KioskPermissionHelper.isAccessibilityServiceEnabled(context)) }
    var isDefaultHome by remember { mutableStateOf(HomeLauncherHelper.isDefaultHomeLauncher(context)) }
    var injectionMethod by remember { mutableStateOf(KioskShellCommander.getActiveMethod()) }
    var injectionDetail by remember { mutableStateOf(KioskShellCommander.lastStatusDetail) }
    val primaryFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        KioskShellCommander.probeInBackground(context, force = true) { method, detail ->
            injectionMethod = method
            injectionDetail = detail
            isAccessibilityEnabled = KioskPermissionHelper.isAccessibilityServiceEnabled(context)
            isDefaultHome = HomeLauncherHelper.isDefaultHomeLauncher(context)
        }
        try {
            primaryFocusRequester.requestFocus()
        } catch (_: Exception) {}
    }

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .width(880.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF7090E1A))
                .border(
                    1.5.dp,
                    if (isAccessibilityEnabled) Color(0xFF10B981) else Color(0xFFF59E0B),
                    RoundedCornerShape(24.dp)
                )
                .padding(horizontal = 28.dp, vertical = 22.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.Start
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "🛡️ Launcher Predeterminado & Kiosco TV",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp
                        ),
                        color = TvTokens.TextWhite,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusChip(
                            label = if (isDefaultHome) "HOME: PREDETERMINADO" else "HOME: SISTEMA",
                            isOk = isDefaultHome
                        )
                        StatusChip(
                            label = if (isAccessibilityEnabled) "ACCESIBILIDAD: ACTIVA" else "ACCESIBILIDAD: PENDIENTE",
                            isOk = isAccessibilityEnabled
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogItemRow(
                        icon = "🏠",
                        title = "1. Launcher Predeterminado + Botón Home / Atrás",
                        desc = "Al tocar Home o presionar Atrás hasta salir de cualquier app (Netflix, YouTube, Zapping), la TV siempre vuelve automáticamente a El Boom."
                    )
                    DialogItemRow(
                        icon = "↕️",
                        title = "2. Arriba/Abajo -> CH+ / CH- en Zapping (${injectionMethod.label})",
                        desc = if (injectionMethod != KioskShellCommander.InjectionMethod.NONE) {
                            "Remapeo hardware activo ($injectionDetail). Arriba/Abajo cambia canal directo sin abrir menús."
                        } else {
                            "Pendiente de privilegio ADB Local ($injectionDetail). Activa Depuración USB/Red en Ajustes de Desarrollador y pulsa 'Conectar ADB Local'."
                        }
                    )
                    DialogItemRow(
                        icon = "🚫",
                        title = "3. Izquierda / Derecha Bloqueadas + Atrás Directo en Zapping",
                        desc = "Volumen libre para el huésped, menús laterales 100% bloqueados y botón Atrás regresa al instante a El Boom."
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Fila 1: Permisos Launcher Predeterminado, Accesibilidad y ADB Local (1 clic)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            val result = HomeLauncherHelper.openDefaultHomeSelector(context)
                            Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                        },
                        modifier = Modifier.focusRequester(primaryFocusRequester),
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = TvTokens.CyanBrand,
                            focusedContentColor = Color.Black,
                            containerColor = Color(0xFF0E294B)
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (isDefaultHome) "✓ App de Inicio Activa" else "🏠 Elegir como Inicio",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Button(
                        onClick = {
                            val rootOk = KioskPermissionHelper.tryAutoEnableViaRoot(context)
                            if (rootOk) {
                                isAccessibilityEnabled = true
                            } else {
                                KioskPermissionHelper.openAccessibilitySettings(context)
                                onDismiss()
                            }
                        },
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = Color(0xFFFBBF24),
                            focusedContentColor = Color(0xFF0F172A),
                            containerColor = if (isAccessibilityEnabled) Color(0xFF0B3B2E) else Color(0xFFF59E0B)
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (isAccessibilityEnabled) "✓ Accesibilidad Activa" else "⚡ Activar Accesibilidad",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = if (isAccessibilityEnabled) Color.White else Color(0xFF0F172A),
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Button(
                        onClick = {
                            Toast.makeText(context, "Probando conexión ADB Local (127.0.0.1:5555)...", Toast.LENGTH_SHORT).show()
                            KioskShellCommander.probeInBackground(context, force = true) { method, detail ->
                                injectionMethod = method
                                injectionDetail = detail
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    val msg = if (method != KioskShellCommander.InjectionMethod.NONE) {
                                        "¡Conectado! CH+/CH- listo vía ${method.label}"
                                    } else {
                                        "No detectado. Activa Depuración USB/Red en Ajustes de Desarrollador."
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = Color(0xFF38BDF8),
                            focusedContentColor = Color.Black,
                            containerColor = if (injectionMethod != KioskShellCommander.InjectionMethod.NONE) Color(0xFF0B3B2E) else Color(0xFF1E293B)
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (injectionMethod != KioskShellCommander.InjectionMethod.NONE) "✓ CH+/CH- Listo" else "🔌 Conectar ADB Local",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Button(
                        onClick = {
                            HomeLauncherHelper.openDeveloperSettings(context)
                            Toast.makeText(context, "Activa 'Depuración USB / ADB por red'", Toast.LENGTH_LONG).show()
                        },
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = TvTokens.CyanBrand,
                            focusedContentColor = Color.Black,
                            containerColor = Color(0xFF111A2C)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "⚙️ Depuración TV",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Fila 2: Lanzar Zapping y Cerrar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            KioskState.adminHomeBypassUntilMs = 0L
                            onLaunchZapping()
                        },
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = Color(0xFF10B981),
                            focusedContentColor = Color.Black,
                            containerColor = Color(0xFF10B981).copy(alpha = 0.85f)
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = if (isAccessibilityEnabled) "🚀 Abrir Zapping Protegido" else "Abrir Zapping",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.5.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = TvTokens.CyanBrand,
                            focusedContentColor = Color.Black,
                            containerColor = Color(0xFF111A2C)
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = "✕ Cerrar",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.5.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChip(label: String, isOk: Boolean) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (isOk) Color(0xFF10B981).copy(alpha = 0.2f) else Color(0xFFF59E0B).copy(alpha = 0.2f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = if (isOk) Color(0xFF10B981) else Color(0xFFF59E0B),
            softWrap = false,
            maxLines = 1
        )
    }
}
