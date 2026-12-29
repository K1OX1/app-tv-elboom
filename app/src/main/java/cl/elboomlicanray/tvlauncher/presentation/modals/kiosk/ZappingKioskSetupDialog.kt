package cl.elboomlicanray.tvlauncher.presentation.modals.kiosk

import android.os.Handler
import android.os.Looper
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cl.elboomlicanray.tvlauncher.data.helper.HomeLauncherHelper
import cl.elboomlicanray.tvlauncher.data.helper.HotelPreferencesHelper
import cl.elboomlicanray.tvlauncher.data.helper.KioskPermissionHelper
import cl.elboomlicanray.tvlauncher.presentation.home.ActivityDialog as Dialog
import cl.elboomlicanray.tvlauncher.presentation.modals.base.DialogItemRow
import cl.elboomlicanray.tvlauncher.presentation.theme.TvTokens
import cl.elboomlicanray.tvlauncher.service.KioskShellCommander
import cl.elboomlicanray.tvlauncher.service.KioskState

/**
 * Diálogo Modal: Configuración de Launcher Predeterminado, Arranque en TVs sin Accesibilidad y Modo Kiosco Zapping TV.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun ZappingKioskSetupDialog(
    onLaunchZapping: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var isAccessibilityInSettings by remember {
        mutableStateOf(KioskPermissionHelper.isAccessibilityServiceEnabled(context))
    }
    var isAccessibilityRunning by remember {
        mutableStateOf(KioskPermissionHelper.isAccessibilityServiceRunning(context))
    }
    var hasWriteSecure by remember {
        mutableStateOf(KioskPermissionHelper.hasWriteSecureSettingsPermission(context))
    }
    var isDefaultHome by remember {
        mutableStateOf(HomeLauncherHelper.isDefaultHomeLauncher(context))
    }
    var currentHomePkg by remember {
        mutableStateOf(HomeLauncherHelper.getCurrentDefaultHomePackage(context))
    }
    var savedStockLauncher by remember {
        mutableStateOf(HotelPreferencesHelper.getSavedStockLauncherPackageStatic(context))
    }
    var launchOnBoot by remember {
        mutableStateOf(HotelPreferencesHelper.isLaunchOnBootEnabledStatic(context))
    }
    var zappingStrategy by remember {
        mutableStateOf(HotelPreferencesHelper.getZappingStrategyStatic(context))
    }
    var injectionMethod by remember { mutableStateOf(KioskShellCommander.getActiveMethod()) }
    var injectionDetail by remember { mutableStateOf(KioskShellCommander.lastStatusDetail) }
    var isBusy by remember { mutableStateOf(false) }
    var showAdbGuide by remember { mutableStateOf(false) }
    var reportMessage by remember { mutableStateOf<String?>(null) }

    val isLowRam = remember { KioskPermissionHelper.isLowRamDevice(context) }
    val isTclTv = remember { KioskShellCommander.isTclTvManufacturer() }
    val deviceIp = remember { KioskShellCommander.getLocalIpv4Address() }
    val primaryFocusRequester = remember { FocusRequester() }

    fun syncStatusSnapshot(forceProbe: Boolean = false) {
        KioskShellCommander.probeInBackground(context, force = forceProbe) { method, detail ->
            mainHandler.post {
                injectionMethod = method
                injectionDetail = detail
                isAccessibilityInSettings = KioskPermissionHelper.isAccessibilityServiceEnabled(context)
                isAccessibilityRunning = KioskPermissionHelper.isAccessibilityServiceRunning(context)
                hasWriteSecure = KioskPermissionHelper.hasWriteSecureSettingsPermission(context)
                isDefaultHome = HomeLauncherHelper.isDefaultHomeLauncher(context)
                currentHomePkg = HomeLauncherHelper.getCurrentDefaultHomePackage(context)
                savedStockLauncher = HotelPreferencesHelper.getSavedStockLauncherPackageStatic(context)
                launchOnBoot = HotelPreferencesHelper.isLaunchOnBootEnabledStatic(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        syncStatusSnapshot(forceProbe = true)
        try {
            primaryFocusRequester.requestFocus()
        } catch (_: Exception) {}
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                KioskPermissionHelper.tryAutoEnableSilently(context)
                syncStatusSnapshot(forceProbe = true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val everythingReady = isDefaultHome && isAccessibilityRunning

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .width(930.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF7090E1A))
                .border(
                    1.5.dp,
                    if (everythingReady) Color(0xFF10B981) else Color(0xFFF59E0B),
                    RoundedCornerShape(24.dp)
                )
                .padding(horizontal = 28.dp, vertical = 20.dp)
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
                            fontSize = 19.sp
                        ),
                        color = TvTokens.TextWhite,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusChip(
                            label = if (isDefaultHome) "HOME: EL BOOM" else "HOME: SISTEMA",
                            isOk = isDefaultHome
                        )
                        StatusChip(
                            label = when {
                                isAccessibilityRunning -> "ACCESIBILIDAD: CONECTADA"
                                isAccessibilityInSettings -> "ACCESIBILIDAD: EN ESPERA"
                                else -> "ACCESIBILIDAD: INACTIVA"
                            },
                            isOk = isAccessibilityRunning
                        )
                        StatusChip(
                            label = if (injectionMethod != KioskShellCommander.InjectionMethod.NONE) "ADB: LISTO" else "ADB: OFF",
                            isOk = injectionMethod != KioskShellCommander.InjectionMethod.NONE
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DialogItemRow(
                        icon = "🏠",
                        title = "1. Inicio Predeterminado + Auto-Inicio al Encender (${if (launchOnBoot) "Activo" else "Inactivo"})",
                        desc = if (isDefaultHome) {
                            "El Boom está activo como Pantalla de Inicio del TV. Home y Atrás regresan directo aquí."
                        } else {
                            "Fíjalo con 'Elegir como Inicio', o vía ADB sin menús ('Auto-Activar Todo' / 'Reemplazar Inicio Fábrica')."
                        }
                    )
                    DialogItemRow(
                        icon = "↕️",
                        title = "2. Zapping CH+ / CH- y Bloqueo de Botones (${injectionMethod.label})",
                        desc = when {
                            isAccessibilityRunning && injectionMethod != KioskShellCommander.InjectionMethod.NONE ->
                                "Activo al 100%: Arriba/Abajo cambia canales, Izquierda/Derecha bloqueadas, Atrás vuelve a El Boom."
                            isAccessibilityInSettings && isLowRam && !isAccessibilityRunning ->
                                "Este TV es Android Go / Low-RAM: el sistema restringe servicios de Accesibilidad de terceros; Inicio + Boot siguen operativos."
                            !isAccessibilityRunning ->
                                "Si tu TV no tiene menú de Accesibilidad en Ajustes, actívalo directo sin menús usando 'Auto-Activar Todo (ADB)'."
                            else ->
                                "Accesibilidad conectada; activa Depuración USB/Red en la TV para inyectar CH+/CH- sin abrir menús."
                        }
                    )
                }

                if (!reportMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0F2942))
                            .border(1.dp, TvTokens.CyanBrand.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = reportMessage!!,
                            fontSize = 11.5.sp,
                            color = Color(0xFFE2E8F0),
                            lineHeight = 15.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Fila 1 de acciones principales: Auto-Activación ADB (sin menú UI), Home, Accesibilidad y Depuración
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            if (isBusy) return@Button
                            isBusy = true
                            reportMessage = "Conectando ADB y configurando Accesibilidad + App de Inicio automáticamente..."
                            Toast.makeText(
                                context,
                                "Si aparece '¿Permitir depuración USB?', presiona Permitir siempre.",
                                Toast.LENGTH_LONG
                            ).show()
                            KioskShellCommander.autoConfigureKioskAndHome(context) { report ->
                                mainHandler.post {
                                    isBusy = false
                                    injectionMethod = report.method
                                    hasWriteSecure = report.writeSecureGranted
                                    isAccessibilityInSettings = report.accessibilityInSettings
                                    isAccessibilityRunning = report.accessibilityServiceBound
                                    isDefaultHome = report.defaultHomeSet
                                    currentHomePkg = HomeLauncherHelper.getCurrentDefaultHomePackage(context)
                                    reportMessage = report.message
                                    if (!report.shellAvailable && !report.writeSecureGranted) {
                                        showAdbGuide = true
                                    }
                                    Toast.makeText(context, report.message, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        modifier = Modifier.focusRequester(primaryFocusRequester),
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = Color(0xFF22D3EE),
                            focusedContentColor = Color(0xFF020617),
                            containerColor = if (everythingReady) Color(0xFF0B3B2E) else Color(0xFF0284C7)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = when {
                                isBusy -> "⏳ Configurando..."
                                everythingReady -> "✓ Todo Activado (ADB)"
                                else -> "⚡ Auto-Activar Todo (ADB)"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.5.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Button(
                        onClick = {
                            val result = HomeLauncherHelper.openDefaultHomeSelector(context)
                            reportMessage = result.message
                            Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                            if (!result.opened) {
                                showAdbGuide = true
                            }
                        },
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = TvTokens.CyanBrand,
                            focusedContentColor = Color.Black,
                            containerColor = if (isDefaultHome) Color(0xFF0B3B2E) else Color(0xFF0E294B)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (isDefaultHome) "✓ Inicio: El Boom" else "🏠 Elegir Inicio",
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.5.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Button(
                        onClick = {
                            val silentOk = KioskPermissionHelper.tryAutoEnableSilently(context)
                            if (silentOk) {
                                isAccessibilityInSettings = true
                                isAccessibilityRunning = KioskPermissionHelper.isAccessibilityServiceRunning(context)
                                val msg = if (isAccessibilityRunning) {
                                    "¡Accesibilidad activada sin abrir Ajustes!"
                                } else {
                                    "Clave de Accesibilidad activada; comprobando enlace del sistema..."
                                }
                                reportMessage = msg
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            } else {
                                val res = KioskPermissionHelper.openAccessibilitySettings(context)
                                reportMessage = res.message
                                if (!res.opened) {
                                    showAdbGuide = true
                                } else {
                                    onDismiss()
                                }
                            }
                        },
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = Color(0xFFFBBF24),
                            focusedContentColor = Color(0xFF0F172A),
                            containerColor = if (isAccessibilityRunning) Color(0xFF0B3B2E) else Color(0xFFF59E0B)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (isAccessibilityRunning) "✓ Accesibilidad OK" else "🧩 Menú Accesibilidad",
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.5.sp,
                            color = if (isAccessibilityRunning) Color.White else Color(0xFF0F172A),
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Button(
                        onClick = {
                            val opened = HomeLauncherHelper.openDeveloperSettings(context)
                            val msg = if (opened) {
                                "Activa 'Depuración USB / ADB por red', regresa y pulsa 'Auto-Activar Todo (ADB)'."
                            } else {
                                HomeLauncherHelper.openDeviceAboutSettings(context)
                                "Ve a Acerca del TV y toca 'Compilación' 7 veces para activar Depuración."
                            }
                            reportMessage = msg
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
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
                            fontSize = 11.5.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Fila 2 de utilidades para TVs sin menú Accesibilidad / sin selector de inicio: Reemplazar Launcher + Auto-Boot + Guía PC/Celular
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val stockToRestore = savedStockLauncher
                    if (!stockToRestore.isNullOrBlank()) {
                        Button(
                            onClick = {
                                if (isBusy) return@Button
                                isBusy = true
                                KioskShellCommander.restoreStockLauncherViaShell(context, stockToRestore) { ok, msg ->
                                    mainHandler.post {
                                        isBusy = false
                                        reportMessage = msg
                                        if (ok) {
                                            savedStockLauncher = null
                                            isDefaultHome = HomeLauncherHelper.isDefaultHomeLauncher(context)
                                            currentHomePkg = HomeLauncherHelper.getCurrentDefaultHomePackage(context)
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            colors = ButtonDefaults.colors(
                                focusedContainerColor = Color(0xFFFBBF24),
                                focusedContentColor = Color.Black,
                                containerColor = Color(0xFF3B1D0A)
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "↩️ Restaurar Launcher Original",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.5.sp,
                                softWrap = false,
                                maxLines = 1
                            )
                        }
                    } else if (!isDefaultHome && !currentHomePkg.isNullOrBlank() && currentHomePkg != context.packageName) {
                        Button(
                            onClick = {
                                if (isBusy) return@Button
                                val targetPkg = currentHomePkg ?: return@Button
                                isBusy = true
                                KioskShellCommander.replaceStockLauncherViaShell(context, targetPkg) { ok, msg ->
                                    mainHandler.post {
                                        isBusy = false
                                        reportMessage = msg
                                        if (ok) {
                                            savedStockLauncher = HotelPreferencesHelper.getSavedStockLauncherPackageStatic(context)
                                            isDefaultHome = HomeLauncherHelper.isDefaultHomeLauncher(context)
                                            currentHomePkg = HomeLauncherHelper.getCurrentDefaultHomePackage(context)
                                        } else {
                                            showAdbGuide = true
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            colors = ButtonDefaults.colors(
                                focusedContainerColor = Color(0xFFF59E0B),
                                focusedContentColor = Color.Black,
                                containerColor = Color(0xFF1E293B)
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "🔒 Forzar Inicio (Sin Selector)",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.5.sp,
                                softWrap = false,
                                maxLines = 1
                            )
                        }
                    }

                    Button(
                        onClick = {
                            val next = !launchOnBoot
                            HotelPreferencesHelper.setLaunchOnBootEnabledStatic(context, next)
                            launchOnBoot = next
                            Toast.makeText(
                                context,
                                if (next) "El Boom se abrirá automáticamente al encender el TV." else "Auto-inicio al encender desactivado.",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = TvTokens.CyanBrand,
                            focusedContentColor = Color.Black,
                            containerColor = if (launchOnBoot) Color(0xFF0B3B2E) else Color(0xFF1E293B)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (launchOnBoot) "✓ Auto-Inicio TV: ON" else "Auto-Inicio TV: OFF",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.5.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Button(
                        onClick = { showAdbGuide = !showAdbGuide },
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = TvTokens.CyanBrand,
                            focusedContentColor = Color.Black,
                            containerColor = if (showAdbGuide) Color(0xFF1D4ED8) else Color(0xFF111A2C)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (showAdbGuide) "▲ Ocultar Guía PC/Celular" else "💻 Guía PC/Celular",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.5.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Fila 2b: Selector de estrategia Arriba/Abajo en Zapping (Soporte TVs TCL / PageUp / Swipe / Nativo) + Test
                val strategies = remember {
                    listOf(
                        "HARDWARE_CHANNEL" to "📺 Zapping: CH+/CH- (166/167)",
                        "PAGE_UP_DOWN" to "📺 Zapping: PageUp/Down (TCL)",
                        "GESTURE_SWIPE" to "📺 Zapping: Gesto Swipe (Sin ADB)",
                        "PASSTHROUGH_DPAD" to "📺 Zapping: Arriba/Abajo Libre"
                    )
                }
                val currentStrategyLabel = strategies.firstOrNull { it.first == zappingStrategy }?.second
                    ?: strategies.first().second

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            val idx = strategies.indexOfFirst { it.first == zappingStrategy }.coerceAtLeast(0)
                            val next = strategies[(idx + 1) % strategies.size]
                            zappingStrategy = next.first
                            HotelPreferencesHelper.setZappingStrategyStatic(context, next.first)
                            reportMessage = when (next.first) {
                                "PAGE_UP_DOWN" -> "Modo TCL activado: Arriba/Abajo enviará PageUp/PageDown (92/93) vía ADB."
                                "GESTURE_SWIPE" -> "Modo Sin ADB: Arriba/Abajo enviará deslizamiento vertical vía Accesibilidad."
                                "PASSTHROUGH_DPAD" -> "Arriba/Abajo nativo libre en Zapping (se mantiene bloqueo Izq/Der y Back/Home)."
                                else -> "Modo estándar: Arriba/Abajo enviará CH+/CH- (166/167) vía ADB."
                            }
                        },
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = Color(0xFF38BDF8),
                            focusedContentColor = Color.Black,
                            containerColor = Color(0xFF0E294B)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "$currentStrategyLabel ↻",
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.5.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Button(
                        onClick = {
                            KioskShellCommander.testChannelSwitch(context, zappingStrategy) { ok, msg ->
                                mainHandler.post {
                                    reportMessage = msg
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = TvTokens.CyanBrand,
                            focusedContentColor = Color.Black,
                            containerColor = Color(0xFF1E293B)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "🧪 Probar CH+",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.5.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    if (isTclTv) {
                        Text(
                            text = "TV TCL detectada: si CH+ no cambia en Zapping, prueba 'PageUp/Down (TCL)' o 'Gesto Swipe'.",
                            fontSize = 10.5.sp,
                            color = Color(0xFFFCD34D),
                            modifier = Modifier.weight(1f),
                            maxLines = 2
                        )
                    }
                }

                if (showAdbGuide || (!everythingReady && (injectionMethod == KioskShellCommander.InjectionMethod.NONE || isLowRam))) {
                    Spacer(modifier = Modifier.height(10.dp))
                    val ipText = deviceIp ?: "<IP-DEL-TV>"
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0F172A))
                            .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "💡 Cómo activar en TVs que NO muestran Accesibilidad ni Selector de Inicio (IP TV: $ipText)",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF38BDF8)
                        )
                        Text(
                            text = "• Opción rápida (en el TV): Pulsa '⚙️ Depuración TV' (si está oculto, ve a Sistema > Acerca de y pulsa Compilación 7 veces) -> activa 'Depuración USB / ADB' -> vuelve y pulsa '⚡ Auto-Activar Todo (ADB)'.",
                            fontSize = 10.5.sp,
                            color = Color(0xFFCBD5E1),
                            lineHeight = 14.sp
                        )
                        Text(
                            text = "• Desde PC o celular (atVTools / Bugjaeger en el mismo Wi-Fi, una sola vez y sobrevive reinicios):",
                            fontSize = 10.5.sp,
                            color = Color(0xFFE2E8F0),
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "adb connect $ipText:5555\n" +
                                "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS\n" +
                                "adb shell settings put secure enabled_accessibility_services ${KioskPermissionHelper.SERVICE_FLAT_COMPONENT} && adb shell settings put secure accessibility_enabled 1\n" +
                                "adb shell cmd package set-home-activity ${context.packageName}/.MainActivity",
                            fontSize = 9.5.sp,
                            color = Color(0xFF94A3B8),
                            lineHeight = 13.sp
                        )
                        if (isLowRam) {
                            Text(
                                text = "Nota TV Low-RAM / Android Go: si el firmware rechaza servicios de Accesibilidad incluso por ADB, usa '🔒 Forzar Inicio (Sin Selector)' + 'Auto-Inicio TV: ON' para controlar Home y arranque; el bloqueo de teclas dentro de Zapping depende de que el firmware permita Accesibilidad.",
                                fontSize = 9.5.sp,
                                color = Color(0xFFFBBF24),
                                lineHeight = 13.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Fila 3: Lanzar Zapping y Cerrar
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
                            text = if (isAccessibilityRunning) "🚀 Abrir Zapping Protegido" else "Abrir Zapping",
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
