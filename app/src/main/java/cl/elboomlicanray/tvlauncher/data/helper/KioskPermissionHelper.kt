package cl.elboomlicanray.tvlauncher.data.helper

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import java.io.DataOutputStream

/**
 * Gestor utilitario para verificar, activar (vía menú TV, WRITE_SECURE_SETTINGS, ADB o Root)
 * y diagnosticar el Servicio de Accesibilidad en modo Kiosco para Android TV / Google TV / Android Go.
 */
object KioskPermissionHelper {

    const val SERVICE_CLASS_NAME = "cl.elboomlicanray.tvlauncher.service.ZappingKioskAccessibilityService"
    const val SERVICE_PACKAGE_NAME = "cl.elboomlicanray.tvlauncher"
    const val SERVICE_FLAT_COMPONENT = "$SERVICE_PACKAGE_NAME/$SERVICE_CLASS_NAME"

    /**
     * Combina de forma segura los servicios de accesibilidad ya activos con el componente objetivo,
     * evitando duplicados, valores vacíos o literales `"null"`.
     */
    fun mergeAccessibilityServices(
        existingRaw: String?,
        targetComponent: String = SERVICE_FLAT_COMPONENT
    ): String {
        val cleaned = existingRaw
            .orEmpty()
            .split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

        val result = ArrayList<String>(cleaned.size + 1)
        var alreadyPresent = false
        for (entry in cleaned) {
            if (entry.equals(targetComponent, ignoreCase = true) ||
                entry.contains("ZappingKioskAccessibilityService", ignoreCase = true)
            ) {
                if (!alreadyPresent) {
                    result.add(targetComponent)
                    alreadyPresent = true
                }
            } else if (result.none { it.equals(entry, ignoreCase = true) }) {
                result.add(entry)
            }
        }
        if (!alreadyPresent) {
            result.add(targetComponent)
        }
        return result.joinToString(":")
    }

    /**
     * Comprueba en Settings.Secure si el servicio figura habilitado.
     */
    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        try {
            val accessibilityEnabled = Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0
            )
            if (accessibilityEnabled != 1) return false

            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val colonSplitter = TextUtils.SimpleStringSplitter(':')
            colonSplitter.setString(enabledServices)

            while (colonSplitter.hasNext()) {
                val componentName = colonSplitter.next()
                if (componentName.equals(SERVICE_FLAT_COMPONENT, ignoreCase = true) ||
                    componentName.contains("ZappingKioskAccessibilityService", ignoreCase = true)
                ) {
                    return true
                }
            }
        } catch (_: Exception) {}
        return false
    }

    /**
     * Consulta al AccessibilityManager del sistema si el servicio fue vinculado y está realmente activo.
     * Útil en TVs Android Go / Low-RAM donde la clave Secure puede escribirse pero el sistema no conecta el servicio.
     */
    fun isAccessibilityServiceRunning(context: Context): Boolean {
        if (cl.elboomlicanray.tvlauncher.service.KioskState.isAccessibilityServiceConnected) {
            return true
        }
        return try {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                ?: return false
            val active = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            active.any { info ->
                val id = info.id.orEmpty()
                id.contains("ZappingKioskAccessibilityService", ignoreCase = true) ||
                    info.resolveInfo?.serviceInfo?.packageName == context.packageName
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun hasWriteSecureSettingsPermission(context: Context): Boolean {
        return try {
            context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
                PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun isLowRamDevice(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.isLowRamDevice == true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Construye el listado combinado actual para escribirlo vía Secure Settings / ADB / Root.
     */
    fun buildMergedAccessibilityValue(context: Context): String {
        val current = try {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
        } catch (_: Throwable) {
            null
        }
        return mergeAccessibilityServices(current, SERVICE_FLAT_COMPONENT)
    }

    /**
     * Activa silenciosamente el Servicio de Accesibilidad usando WRITE_SECURE_SETTINGS nativo
     * (tras otorgarse una sola vez vía ADB/PC, sobrevive reinicios sin volver a necesitar ADB ni menú en Ajustes).
     */
    fun tryAutoEnableViaSecureSettings(context: Context): Boolean {
        if (!hasWriteSecureSettingsPermission(context)) return false
        return try {
            val merged = buildMergedAccessibilityValue(context)
            Settings.Secure.putString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                merged
            )
            Settings.Secure.putInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                1
            )
            isAccessibilityServiceEnabled(context)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Intenta activación silenciosa si el TV Box cuenta con WRITE_SECURE_SETTINGS o privilegios Root (`su`).
     */
    fun tryAutoEnableViaRoot(context: Context): Boolean {
        if (tryAutoEnableViaSecureSettings(context)) {
            return true
        }
        try {
            val merged = buildMergedAccessibilityValue(context)
            val process = Runtime.getRuntime().exec("su")
            DataOutputStream(process.outputStream).use { os ->
                os.writeBytes("settings put secure enabled_accessibility_services $merged\n")
                os.writeBytes("settings put secure accessibility_enabled 1\n")
                os.writeBytes("exit\n")
                os.flush()
            }
            val exitCode = process.waitFor()
            if (exitCode == 0 && isAccessibilityServiceEnabled(context)) {
                return true
            }
        } catch (_: Exception) {}
        return false
    }

    /**
     * Re-activa silenciosamente el servicio si ya existe permiso WRITE_SECURE_SETTINGS o Root.
     */
    fun tryAutoEnableSilently(context: Context): Boolean {
        if (isAccessibilityServiceRunning(context)) return true
        return tryAutoEnableViaSecureSettings(context) || tryAutoEnableViaRoot(context)
    }

    /**
     * Intenta abrir la pantalla de Accesibilidad probando rutas estándar y específicas OEM (Google TV,
     * Android TV Leanback, Xiaomi, TCL, AOSP). Devuelve false cuando la TV oculta por completo dicho menú.
     */
    fun openAccessibilitySettings(context: Context): HomeLauncherHelper.LaunchActionResult {
        cl.elboomlicanray.tvlauncher.service.KioskState.adminHomeBypassUntilMs = System.currentTimeMillis() + 120_000L

        val candidates = listOf(
            Intent("android.settings.ACCESSIBILITY_SETTINGS"),
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Intent().setComponent(
                ComponentName("com.android.tv.settings", "com.android.tv.settings.system.AccessibilityActivity")
            ),
            Intent().setComponent(
                ComponentName("com.android.tv.settings", "com.android.tv.settings.system.accessibility.AccessibilityActivity")
            ),
            Intent().setComponent(
                ComponentName("com.android.tv.settings", "com.android.tv.settings.accessibility.AccessibilityActivity")
            ),
            Intent().setComponent(
                ComponentName("com.android.settings", "com.android.settings.Settings\$AccessibilitySettingsActivity")
            )
        )

        for (candidate in candidates) {
            try {
                candidate.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (candidate.resolveActivity(context.packageManager) != null) {
                    context.startActivity(candidate)
                    return HomeLauncherHelper.LaunchActionResult(
                        opened = true,
                        message = "Activa 'El Boom Lican Ray' o 'Protección Kiosco El Boom' en Accesibilidad."
                    )
                }
            } catch (_: Throwable) {}
        }

        val fallbackMsg = "Esta TV oculta el menú de Accesibilidad. Actívalo directo con 'Auto-Activar Todo (ADB)' o desde PC/Celular."
        Toast.makeText(context, fallbackMsg, Toast.LENGTH_LONG).show()
        return HomeLauncherHelper.LaunchActionResult(opened = false, message = fallbackMsg)
    }
}
