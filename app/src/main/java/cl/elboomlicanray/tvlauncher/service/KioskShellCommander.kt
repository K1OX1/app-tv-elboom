package cl.elboomlicanray.tvlauncher.service

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import cl.elboomlicanray.tvlauncher.data.helper.HomeLauncherHelper
import cl.elboomlicanray.tvlauncher.data.helper.HotelPreferencesHelper
import cl.elboomlicanray.tvlauncher.data.helper.KioskPermissionHelper
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/**
 * Gestor de comandos privilegiados en Android TV para:
 * 1. Remapeo Kiosco físico en Zapping (CH+ / CH-).
 * 2. Activación directa de Accesibilidad y permiso WRITE_SECURE_SETTINGS sin necesidad de menú en Ajustes.
 * 3. Establecimiento de El Boom como App de Inicio predeterminada (RoleManager / set-home-activity).
 * 4. Reemplazo o restauración reversible del launcher de fábrica cuando el TV oculta el selector nativo.
 *
 * Estrategias en orden de prioridad:
 * 1. Demonio Shell Local en TCP 127.0.0.1:8765 (< 1ms).
 * 2. Cliente ADB Local puro vía Dadb en 127.0.0.1:5555 o IP Wi-Fi/Ethernet local:5555 con llave RSA persistente.
 * 3. Superusuario (su) para TV Boxes rooteadas.
 */
object KioskShellCommander {

    private const val TAG = "KioskShellCommander"
    private const val DAEMON_PORT = 8765
    private const val ADB_LOCAL_PORT = 5555

    enum class InjectionMethod(val label: String) {
        DAEMON_8765("Shell Daemon Local (8765)"),
        ADB_LOCAL_5555("ADB Local TCP (5555)"),
        ROOT_SU("Superusuario (Root)"),
        NONE("Sin privilegio ADB/Root")
    }

    data class ShellExecResult(
        val ok: Boolean,
        val method: InjectionMethod,
        val output: String = ""
    )

    data class AutoSetupReport(
        val shellAvailable: Boolean,
        val method: InjectionMethod,
        val writeSecureGranted: Boolean,
        val accessibilityInSettings: Boolean,
        val accessibilityServiceBound: Boolean,
        val defaultHomeSet: Boolean,
        val isLowRamDevice: Boolean,
        val message: String
    )

    private val handlerThread: HandlerThread by lazy {
        HandlerThread("KioskShellWorker").apply { start() }
    }
    private val handler: Handler by lazy {
        Handler(handlerThread.looper)
    }

    @Volatile
    private var cachedDadb: Dadb? = null

    @Volatile
    private var activeMethod: InjectionMethod = InjectionMethod.NONE

    @Volatile
    private var lastProbeTimeMs: Long = 0L

    @Volatile
    var lastStatusDetail: String = "Sin comprobar"
        private set

    fun isInjectionAvailable(): Boolean = activeMethod != InjectionMethod.NONE

    fun getActiveMethod(): InjectionMethod = activeMethod

    fun isTclTvManufacturer(): Boolean {
        return try {
            android.os.Build.MANUFACTURER.orEmpty().contains("tcl", ignoreCase = true) ||
                android.os.Build.BRAND.orEmpty().contains("tcl", ignoreCase = true)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Resuelve qué código KeyEvent físico debe inyectarse para Arriba/Abajo en Zapping según
     * la estrategia elegida para este modelo de TV (ej. HARDWARE_CHANNEL vs PAGE_UP_DOWN en TCL).
     */
    fun resolveChannelTargetKeyCode(strategy: String, isUp: Boolean): Int? {
        return when (strategy.uppercase()) {
            "HARDWARE_CHANNEL" -> if (isUp) android.view.KeyEvent.KEYCODE_CHANNEL_UP else android.view.KeyEvent.KEYCODE_CHANNEL_DOWN
            "PAGE_UP_DOWN" -> if (isUp) android.view.KeyEvent.KEYCODE_PAGE_UP else android.view.KeyEvent.KEYCODE_PAGE_DOWN
            else -> null
        }
    }

    /**
     * Obtiene la IPv4 local activa del televisor (Wi-Fi o Ethernet) para conexión ADB alternativa
     * o para mostrar el comando exacto al administrador cuando Depuración solo está en red local.
     */
    fun getLocalIpv4Address(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            val candidates = mutableListOf<String>()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (iface.name.startsWith("eth", ignoreCase = true) ||
                            iface.name.startsWith("wlan", ignoreCase = true)
                        ) {
                            return ip
                        }
                        candidates.add(ip)
                    }
                }
            }
            candidates.firstOrNull()
        } catch (_: Throwable) {
            null
        }
    }

    private fun getOrCreateKeyPair(context: Context): AdbKeyPair? {
        return try {
            val priv = File(context.filesDir, "adb_kiosk_key")
            val pub = File(context.filesDir, "adb_kiosk_key.pub")
            if (!priv.exists() || !pub.exists()) {
                AdbKeyPair.generate(priv, pub)
            }
            AdbKeyPair.read(priv, pub)
        } catch (t: Throwable) {
            Log.w(TAG, "Error generando/leyendo llave ADB RSA", t)
            null
        }
    }

    private fun tryDaemon8765(command: String): ShellExecResult {
        return try {
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress("127.0.0.1", DAEMON_PORT), 220)
                socket.soTimeout = 700
                val writer = PrintWriter(OutputStreamWriter(socket.getOutputStream()), true)
                writer.println(command)
                ShellExecResult(true, InjectionMethod.DAEMON_8765, "")
            }
        } catch (_: Throwable) {
            ShellExecResult(false, InjectionMethod.NONE)
        }
    }

    @Synchronized
    private fun getOrConnectDadb(context: Context, interactiveTimeout: Boolean = false): Dadb? {
        val existing = cachedDadb
        if (existing != null) return existing

        val keyPair = getOrCreateKeyPair(context)
        val connectTimeoutMs = if (interactiveTimeout) 1500 else 800
        val socketTimeoutMs = if (interactiveTimeout) 12_000 else 1800

        val hosts = buildList {
            add("127.0.0.1")
            getLocalIpv4Address()?.takeIf { it != "127.0.0.1" }?.let { add(it) }
        }

        var lastErrorMsg = "ADB local no disponible"
        for (host in hosts) {
            try {
                val adb = if (keyPair != null) {
                    Dadb.create(host, ADB_LOCAL_PORT, keyPair, connectTimeoutMs, socketTimeoutMs)
                } else {
                    Dadb.create(host, ADB_LOCAL_PORT)
                }
                val probe = adb.shell("true")
                if (probe.exitCode == 0) {
                    cachedDadb = adb
                    lastStatusDetail = "ADB autorizado en $host:$ADB_LOCAL_PORT"
                    return adb
                } else {
                    try { adb.close() } catch (_: Throwable) {}
                }
            } catch (t: Throwable) {
                lastErrorMsg = "ADB $host:$ADB_LOCAL_PORT no disponible (${t.message ?: t.javaClass.simpleName})"
            }
        }
        lastStatusDetail = lastErrorMsg
        return null
    }

    private fun tryAdbLocal5555(
        context: Context,
        command: String,
        interactiveTimeout: Boolean = false
    ): ShellExecResult {
        val adb = getOrConnectDadb(context, interactiveTimeout) ?: return ShellExecResult(false, InjectionMethod.NONE)
        return try {
            val res = adb.shell(command)
            val out = listOfNotNull(res.output, res.errorOutput).joinToString("\n").trim()
            ShellExecResult(res.exitCode == 0, InjectionMethod.ADB_LOCAL_5555, out)
        } catch (_: Throwable) {
            try { cachedDadb?.close() } catch (_: Throwable) {}
            cachedDadb = null
            val retried = getOrConnectDadb(context, interactiveTimeout) ?: return ShellExecResult(false, InjectionMethod.NONE)
            try {
                val res = retried.shell(command)
                val out = listOfNotNull(res.output, res.errorOutput).joinToString("\n").trim()
                ShellExecResult(res.exitCode == 0, InjectionMethod.ADB_LOCAL_5555, out)
            } catch (_: Throwable) {
                try { cachedDadb?.close() } catch (_: Throwable) {}
                cachedDadb = null
                ShellExecResult(false, InjectionMethod.NONE)
            }
        }
    }

    private fun tryRootSu(command: String): ShellExecResult {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            val out = p.inputStream.bufferedReader().readText().trim()
            val code = p.waitFor()
            ShellExecResult(code == 0, InjectionMethod.ROOT_SU, out)
        } catch (_: Throwable) {
            ShellExecResult(false, InjectionMethod.NONE)
        }
    }

    private fun executeDirectSync(
        context: Context,
        command: String,
        interactiveTimeout: Boolean = false
    ): ShellExecResult {
        val daemonRes = tryDaemon8765(command)
        if (daemonRes.ok) {
            activeMethod = InjectionMethod.DAEMON_8765
            return daemonRes
        }
        val adbRes = tryAdbLocal5555(context, command, interactiveTimeout)
        if (adbRes.ok || activeMethod == InjectionMethod.ADB_LOCAL_5555 || cachedDadb != null) {
            if (adbRes.method != InjectionMethod.NONE) {
                activeMethod = InjectionMethod.ADB_LOCAL_5555
            }
            return adbRes
        }
        val suRes = tryRootSu(command)
        if (suRes.ok) {
            activeMethod = InjectionMethod.ROOT_SU
            lastStatusDetail = "Permiso Superusuario (su) activo"
            return suRes
        }
        return ShellExecResult(false, InjectionMethod.NONE)
    }

    /**
     * Prueba los canales disponibles (8765 -> ADB 5555 -> Root su) en el hilo trabajador.
     */
    fun probeInBackground(
        context: Context,
        force: Boolean = false,
        interactiveTimeout: Boolean = false,
        onResult: ((InjectionMethod, String) -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        if (!force && now - lastProbeTimeMs < 8_000L && activeMethod != InjectionMethod.NONE) {
            onResult?.invoke(activeMethod, lastStatusDetail)
            return
        }
        handler.post {
            lastProbeTimeMs = System.currentTimeMillis()
            val detected = when {
                tryDaemon8765("true").ok -> {
                    lastStatusDetail = "Demonio local 127.0.0.1:$DAEMON_PORT activo"
                    InjectionMethod.DAEMON_8765
                }
                tryAdbLocal5555(appContext, "true", interactiveTimeout).ok -> {
                    InjectionMethod.ADB_LOCAL_5555
                }
                tryRootSu("true").ok -> {
                    lastStatusDetail = "Permiso Superusuario (su) activo"
                    InjectionMethod.ROOT_SU
                }
                else -> {
                    if (lastStatusDetail == "Sin comprobar") {
                        lastStatusDetail = "Activa Depuración USB/Red en la TV para usar ADB sin Root"
                    }
                    InjectionMethod.NONE
                }
            }
            activeMethod = detected
            onResult?.invoke(detected, lastStatusDetail)
        }
    }

    /**
     * Configura automáticamente en 1 paso (sin necesidad de menús en Ajustes del TV):
     * 1. Concede WRITE_SECURE_SETTINGS a El Boom (persiste tras reinicios sin volver a depender de ADB).
     * 2. Activa ZappingKioskAccessibilityService conservando otros servicios activos.
     * 3. Fija El Boom como App de Inicio predeterminada (RoleManager + set-home-activity).
     * 4. Verifica si la TV realmente vinculó el Servicio de Accesibilidad o si el firmware Low-RAM/Go lo restringe.
     */
    fun autoConfigureKioskAndHome(
        context: Context,
        onComplete: (AutoSetupReport) -> Unit
    ) {
        val appContext = context.applicationContext
        handler.post {
            val isLowRam = KioskPermissionHelper.isLowRamDevice(appContext)
            var shellRes = executeDirectSync(appContext, "true", interactiveTimeout = true)
            val shellOk = shellRes.ok

            if (shellOk) {
                val pkg = appContext.packageName
                // 1. Conceder WRITE_SECURE_SETTINGS para auto-reparación nativa futura
                executeDirectSync(appContext, "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS")

                // 2. Activar Accesibilidad combinando con servicios previos
                val mergedServices = KioskPermissionHelper.buildMergedAccessibilityValue(appContext)
                executeDirectSync(appContext, "settings put secure enabled_accessibility_services $mergedServices")
                executeDirectSync(appContext, "settings put secure accessibility_enabled 1")

                // 3. Intentar asignar App de Inicio predeterminada por sistema
                executeDirectSync(appContext, "cmd role add-role-holder android.app.role.HOME $pkg")
                executeDirectSync(appContext, "cmd package set-home-activity $pkg/.MainActivity")
            }

            // Fallback nativo si WRITE_SECURE_SETTINGS ya había sido otorgado previamente aunque ADB no responda ahora
            if (!KioskPermissionHelper.isAccessibilityServiceEnabled(appContext)) {
                KioskPermissionHelper.tryAutoEnableSilently(appContext)
            }

            // Dar tiempo a AccessibilityManagerService y PackageManager para vincular el servicio
            try { Thread.sleep(750L) } catch (_: InterruptedException) {}

            val writeSecure = KioskPermissionHelper.hasWriteSecureSettingsPermission(appContext)
            val accInSettings = KioskPermissionHelper.isAccessibilityServiceEnabled(appContext)
            val accBound = KioskPermissionHelper.isAccessibilityServiceRunning(appContext)
            val defaultHome = HomeLauncherHelper.isDefaultHomeLauncher(appContext)

            val summary = buildString {
                if (!shellOk && !writeSecure) {
                    append("Sin conexión ADB/Root. Enciende Depuración USB/Red en Ajustes del TV o conéctate desde PC/celular a ")
                    append(getLocalIpv4Address() ?: "la IP del TV")
                    append(":5555.")
                } else {
                    if (accBound) {
                        append("Accesibilidad vinculada y operativa (CH+/CH-, bloqueo lateral, Home/Atrás). ")
                    } else if (accInSettings && isLowRam) {
                        append("TV Android Go / Low-RAM: el sistema activó la clave pero el firmware no vincula Accesibilidad de terceros. ")
                    } else if (accInSettings) {
                        append("Accesibilidad activada en el sistema (reinicia o abre Zapping para comprobar enlace). ")
                    } else {
                        append("No se pudo activar Accesibilidad. ")
                    }
                    if (defaultHome) {
                        append("El Boom quedó como App de Inicio predeterminada.")
                    } else {
                        append("El launcher de fábrica sigue activo; usa 'Reemplazar Launcher Fábrica' si el selector nativo está bloqueado.")
                    }
                }
            }.trim()

            onComplete(
                AutoSetupReport(
                    shellAvailable = shellOk,
                    method = activeMethod,
                    writeSecureGranted = writeSecure,
                    accessibilityInSettings = accInSettings,
                    accessibilityServiceBound = accBound,
                    defaultHomeSet = defaultHome,
                    isLowRamDevice = isLowRam,
                    message = summary
                )
            )
        }
    }

    /**
     * Deshabilita temporalmente (pm disable-user --user 0) el launcher de fábrica detectado para que
     * Android use exclusivamente El Boom Lican Ray como App de Inicio incluso en TVs sin selector nativo.
     * Guarda el paquete para restaurarlo en 1 clic.
     */
    fun replaceStockLauncherViaShell(
        context: Context,
        stockPackage: String,
        onComplete: (Boolean, String) -> Unit
    ) {
        val appContext = context.applicationContext
        val candidate = stockPackage.trim()
        if (candidate.isEmpty() || candidate == appContext.packageName || candidate == "android") {
            onComplete(false, "No hay otro launcher de fábrica válido para reemplazar.")
            return
        }
        handler.post {
            val res = executeDirectSync(appContext, "pm disable-user --user 0 $candidate", interactiveTimeout = true)
            if (res.ok) {
                HotelPreferencesHelper.setSavedStockLauncherPackageStatic(appContext, candidate)
                executeDirectSync(appContext, "cmd package set-home-activity ${appContext.packageName}/.MainActivity")
                try { Thread.sleep(350L) } catch (_: InterruptedException) {}
                val isNowHome = HomeLauncherHelper.isDefaultHomeLauncher(appContext)
                onComplete(
                    true,
                    if (isNowHome) {
                        "Launcher original ($candidate) deshabilitado de forma segura. El Boom es ahora el Inicio único."
                    } else {
                        "Se deshabilitó $candidate. Presiona HOME para verificar."
                    }
                )
            } else {
                onComplete(false, "Se requiere ADB/Root activo para reemplazar $candidate.")
            }
        }
    }

    /**
     * Restaura el launcher de fábrica previamente deshabilitado (`pm enable`).
     */
    fun restoreStockLauncherViaShell(
        context: Context,
        stockPackage: String,
        onComplete: (Boolean, String) -> Unit
    ) {
        val appContext = context.applicationContext
        val candidate = stockPackage.trim()
        if (candidate.isEmpty()) {
            onComplete(false, "No hay launcher de fábrica guardado para restaurar.")
            return
        }
        handler.post {
            val res = executeDirectSync(appContext, "pm enable $candidate", interactiveTimeout = true)
            if (res.ok) {
                HotelPreferencesHelper.setSavedStockLauncherPackageStatic(appContext, null)
                onComplete(true, "Launcher de fábrica ($candidate) restaurado correctamente.")
            } else {
                onComplete(false, "No se pudo restaurar $candidate (conecta ADB o Root).")
            }
        }
    }

    fun testChannelSwitch(context: Context, strategy: String, onResult: (Boolean, String) -> Unit) {
        val keyCode = resolveChannelTargetKeyCode(strategy, isUp = true)
        if (keyCode == null) {
            onResult(true, "Modo $strategy no depende de ADB; funcionará al abrir Zapping.")
            return
        }
        val appContext = context.applicationContext
        handler.post {
            val res = executeDirectSync(appContext, "input keyevent $keyCode", interactiveTimeout = true)
            if (res.ok) {
                onResult(true, "Señal keyCode=$keyCode enviada con éxito vía ${res.method.label}.")
            } else {
                onResult(
                    false,
                    if (isTclTvManufacturer()) {
                        "TCL bloqueó ADB en puerto 5555. Enciende Depuración USB/Red, usa 'adb tcpip 5555' o cambia a 'Gesto Vertical (Sin ADB)' / 'Arriba/Abajo Nativo'."
                    } else {
                        "ADB/Shell no conectado. Activa Depuración USB/Red o usa modo sin ADB."
                    }
                )
            }
        }
    }

    /**
     * Inyecta una tecla física (`KEYCODE_CHANNEL_UP`, `KEYCODE_PAGE_UP`, etc.) utilizando el canal privilegiado activo.
     */
    fun sendKeyEvent(context: Context, keyCode: Int) {
        val appContext = context.applicationContext
        val cmd = "input keyevent $keyCode"
        handler.post {
            when (activeMethod) {
                InjectionMethod.DAEMON_8765 -> {
                    if (tryDaemon8765(cmd).ok) return@post
                }
                InjectionMethod.ADB_LOCAL_5555 -> {
                    if (tryAdbLocal5555(appContext, cmd).ok) return@post
                }
                InjectionMethod.ROOT_SU -> {
                    if (tryRootSu(cmd).ok) return@post
                }
                InjectionMethod.NONE -> Unit
            }

            // Fallback completo en caso de pérdida de sesión o primer intento
            activeMethod = when {
                tryDaemon8765(cmd).ok -> InjectionMethod.DAEMON_8765
                tryAdbLocal5555(appContext, cmd).ok -> InjectionMethod.ADB_LOCAL_5555
                tryRootSu(cmd).ok -> InjectionMethod.ROOT_SU
                else -> InjectionMethod.NONE
            }
        }
    }
}
