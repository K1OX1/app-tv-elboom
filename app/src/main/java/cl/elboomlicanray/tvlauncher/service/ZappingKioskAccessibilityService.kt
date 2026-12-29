package cl.elboomlicanray.tvlauncher.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import cl.elboomlicanray.tvlauncher.MainActivity
import cl.elboomlicanray.tvlauncher.data.helper.HotelPreferencesHelper

/**
 * Servicio de Accesibilidad para Kiosco y Launcher Predeterminado (El Boom Lican Ray).
 *
 * Funciones:
 * 1. Protección HOME y regreso total ("full hacia atrás"):
 *    - Intercepta KEYCODE_HOME globalmente para ir siempre a El Boom TV Launcher.
 *    - Intercepta lanzadores de fábrica (Google TV / Android TV Home / Xiaomi / TCL / Hisense)
 *      cuando una app sale hacia atrás o se presiona Home en cualquier app, redirigiendo al instante a El Boom.
 * 2. Modo Kiosco dentro de Zapping TV:
 *    - Volumen (+, -, Mute): Pasan libres a la TV.
 *    - Flechas Izquierda y Derecha: 100% bloqueadas.
 *    - Flechas Arriba y Abajo: Re-mapeadas a Channel Up / Channel Down (vía KioskShellCommander cuando
 *      ADB/Root/Daemon está disponible; si el TV no tiene aún ese privilegio, deja pasar Arriba/Abajo
 *      para no inutilizar el control).
 *    - Botón Atrás (Back): Vuelve inmediatamente a El Boom Launcher.
 */
class ZappingKioskAccessibilityService : AccessibilityService() {

    private var currentForegroundPackage: String = ""
    private var lastChannelSwitchTime = 0L
    private var lastHomeRedirectTime = 0L

    companion object {
        private const val TAG = "KioskService"
        private const val CHANNEL_COOLDOWN_MS = 240L
        private const val HOME_REDIRECT_DEBOUNCE_MS = 650L

        private val ZAPPING_IDENTIFIERS = listOf(
            "com.eltelon.zapping",
            "com.zappingtv.tv",
            "com.zapping.tv",
            "com.zapping.android",
            "com.zappingtv"
        )

        private val STOCK_LAUNCHER_PACKAGES = setOf(
            "com.google.android.tvlauncher",
            "com.google.android.apps.tv.launcherx",
            "com.google.android.leanbacklauncher",
            "com.mitv.tvhome",
            "com.xiaomi.mitv.tvhome",
            "com.miui.tv.homescreen",
            "com.tcl.home",
            "com.tcl.tvlauncher",
            "com.tcl.cyberui",
            "com.hisense.tv.launcher",
            "com.jamdeo.tv.home",
            "com.sony.dtv.homelauncher",
            "com.android.launcher",
            "com.android.launcher3",
            "com.droidlogic.launcher",
            "com.softwinner.launcher"
        )

        private val TRANSIENT_SYSTEM_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.google.android.inputmethod.latin",
            "com.google.android.leanback.ime"
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        KioskState.isAccessibilityServiceConnected = true
        KioskState.isHomeGuardEnabled = HotelPreferencesHelper.isHomeGuardEnabledStatic(this)
        KioskState.isZappingRemapEnabled = HotelPreferencesHelper.isZappingRemapEnabledStatic(this)
        KioskState.zappingStrategy = HotelPreferencesHelper.getZappingStrategyStatic(this)
        try {
            val info = AccessibilityServiceInfo().apply {
                eventTypes = AccessibilityEvent.TYPES_ALL_MASK
                feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
                flags = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS or
                        AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                        AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                notificationTimeout = 50
            }
            serviceInfo = info
            KioskShellCommander.probeInBackground(applicationContext)
            Log.i(TAG, "ZappingKioskAccessibilityService conectado con FLAG_REQUEST_FILTER_KEY_EVENTS")
        } catch (e: Exception) {
            Log.e(TAG, "Error configurando serviceInfo", e)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty()) return

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (!TRANSIENT_SYSTEM_PACKAGES.contains(pkg)) {
                val wasZapping = KioskState.isZappingForeground
                val isZappingPkg = ZAPPING_IDENTIFIERS.any { pkg.contains(it, ignoreCase = true) }
                KioskState.isZappingForeground = isZappingPkg
                currentForegroundPackage = pkg

                if (isZappingPkg && !wasZapping) {
                    KioskShellCommander.probeInBackground(applicationContext)
                }
            }

            // Si un usuario presionó Home o "full hacia atrás" al salir de YouTube/Netflix/etc.
            // y el sistema intentó abrir el launcher de fábrica, redirigir de vuelta a El Boom al instante.
            if (KioskState.isHomeGuardEnabled &&
                !KioskState.isAdminBypassActive() &&
                STOCK_LAUNCHER_PACKAGES.contains(pkg.lowercase())
            ) {
                val now = SystemClock.uptimeMillis()
                if (now - lastHomeRedirectTime >= HOME_REDIRECT_DEBOUNCE_MS) {
                    lastHomeRedirectTime = now
                    Log.i(TAG, "Interceptado launcher de sistema ($pkg) -> volviendo a El Boom")
                    returnToLauncher(useGlobalHome = false)
                }
            }
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "ZappingKioskAccessibilityService interrumpido")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        KioskState.isAccessibilityServiceConnected = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        KioskState.isAccessibilityServiceConnected = false
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val topPkg = rootInActiveWindow?.packageName?.toString() ?: currentForegroundPackage
        val isOurApp = topPkg.equals(packageName, ignoreCase = true)

        // Interceptar tecla HOME globalmente cuando el Guardián de Inicio está activo
        if (event.keyCode == KeyEvent.KEYCODE_HOME &&
            KioskState.isHomeGuardEnabled &&
            !KioskState.isAdminBypassActive()
        ) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                cl.elboomlicanray.tvlauncher.presentation.home.MainActivityEvents.triggerReturnToHome()
                if (!isOurApp) {
                    returnToLauncher(useGlobalHome = false)
                }
            }
            return true
        }

        val isZapping = KioskState.isZappingForeground ||
            ZAPPING_IDENTIFIERS.any { topPkg.contains(it, ignoreCase = true) }

        if (!isZapping) {
            return super.onKeyEvent(event)
        }

        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE -> {
                return false
            }

            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                val isUp = event.keyCode == KeyEvent.KEYCODE_DPAD_UP
                val strategy = KioskState.zappingStrategy
                if (!KioskState.isZappingRemapEnabled || strategy == "PASSTHROUGH_DPAD") {
                    return super.onKeyEvent(event)
                }
                if (strategy == "GESTURE_SWIPE") {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastChannelSwitchTime >= 320L) {
                            lastChannelSwitchTime = now
                            performChannelSwipeGesture(up = isUp)
                        }
                    }
                    return true
                }
                val targetKeyCode = KioskShellCommander.resolveChannelTargetKeyCode(strategy, isUp = isUp)
                if (targetKeyCode != null && KioskShellCommander.isInjectionAvailable()) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastChannelSwitchTime >= CHANNEL_COOLDOWN_MS) {
                            lastChannelSwitchTime = now
                            KioskShellCommander.sendKeyEvent(applicationContext, targetKeyCode)
                        }
                    }
                    return true
                }
                return super.onKeyEvent(event)
            }

            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                return true
            }

            KeyEvent.KEYCODE_BACK -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    returnToLauncher(useGlobalHome = true)
                }
                return true
            }

            KeyEvent.KEYCODE_HOME -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    returnToLauncher(useGlobalHome = false)
                }
                return true
            }
        }

        return super.onKeyEvent(event)
    }

    private fun performChannelSwipeGesture(up: Boolean) {
        try {
            val dm = resources.displayMetrics
            val x = dm.widthPixels * 0.5f
            val startY = if (up) dm.heightPixels * 0.65f else dm.heightPixels * 0.35f
            val endY = if (up) dm.heightPixels * 0.30f else dm.heightPixels * 0.70f
            val path = android.graphics.Path().apply {
                moveTo(x, startY)
                lineTo(x, endY)
            }
            val gesture = android.accessibilityservice.GestureDescription.Builder()
                .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 140L))
                .build()
            dispatchGesture(gesture, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "Error ejecutando gesto de canal: ${t.message}")
        }
    }

    private fun returnToLauncher(useGlobalHome: Boolean) {
        KioskState.isZappingForeground = false
        cl.elboomlicanray.tvlauncher.presentation.home.MainActivityEvents.triggerReturnToHome()

        if (useGlobalHome) {
            try {
                performGlobalAction(GLOBAL_ACTION_HOME)
            } catch (_: Exception) {}
        }

        try {
            val launcherIntent = Intent(this, MainActivity::class.java).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            }
            startActivity(launcherIntent)
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo lanzar MainActivity desde Accesibilidad", e)
        }
    }
}
