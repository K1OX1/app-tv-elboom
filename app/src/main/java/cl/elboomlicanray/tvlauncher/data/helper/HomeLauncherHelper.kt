package cl.elboomlicanray.tvlauncher.data.helper

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/**
 * Utilidad para comprobar y solicitar que El Boom Lican Ray sea la app de Inicio (Launcher)
 * predeterminada del televisor Android TV / Google TV, y abrir opciones de sistema relacionadas.
 */
object HomeLauncherHelper {

    data class LaunchActionResult(
        val opened: Boolean,
        val message: String
    )

    fun isDefaultHomeLauncher(context: Context): Boolean {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roleManager = context.getSystemService(RoleManager::class.java)
                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                    if (roleManager.isRoleHeld(RoleManager.ROLE_HOME)) return true
                }
            }
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveActivity(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            return resolved?.activityInfo?.packageName == context.packageName
        } catch (_: Throwable) {
            return false
        }
    }

    fun getCurrentDefaultHomePackage(context: Context): String? {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveActivity(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            resolved?.activityInfo?.packageName
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Solicita al sistema establecer El Boom como app de Inicio predeterminada (RoleManager -> Home Settings -> Chooser).
     */
    fun openDefaultHomeSelector(context: Context): LaunchActionResult {
        // Pausa temporal del guardián de accesibilidad para que el usuario pueda interactuar con el selector del sistema
        cl.elboomlicanray.tvlauncher.service.KioskState.adminHomeBypassUntilMs = System.currentTimeMillis() + 120_000L

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val roleManager = context.getSystemService(RoleManager::class.java)
                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                    val roleIntent = roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (roleIntent.resolveActivity(context.packageManager) != null) {
                        context.startActivity(roleIntent)
                        return LaunchActionResult(true, "Selecciona 'El Boom Lican Ray' como App de Inicio.")
                    }
                }
            } catch (_: Throwable) {}
        }

        val candidates = listOf(
            Intent(Settings.ACTION_HOME_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            Intent("android.settings.MANAGE_DEFAULT_APPS_SETTINGS").apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            Intent.createChooser(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                "Seleccionar Launcher El Boom"
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        )

        for (candidate in candidates) {
            try {
                if (candidate.resolveActivity(context.packageManager) != null) {
                    context.startActivity(candidate)
                    return LaunchActionResult(true, "Elige 'El Boom Lican Ray' en Aplicaciones predeterminadas > App de Inicio.")
                }
            } catch (_: Throwable) {}
        }

        return LaunchActionResult(
            false,
            "Esta TV bloquea cambiar la App de Inicio nativa. Activa el Servicio de Accesibilidad para interceptar el botón Home automáticamente."
        )
    }

    fun openDeveloperSettings(context: Context): Boolean {
        cl.elboomlicanray.tvlauncher.service.KioskState.adminHomeBypassUntilMs = System.currentTimeMillis() + 120_000L
        val intents = listOf(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            Intent().setComponent(
                android.content.ComponentName(
                    "com.android.tv.settings",
                    "com.android.tv.settings.system.development.DevelopmentActivity"
                )
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            Intent().setComponent(
                android.content.ComponentName(
                    "com.android.settings",
                    "com.android.settings.Settings\$DevelopmentSettingsDashboardActivity"
                )
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        )
        for (intent in intents) {
            try {
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    return true
                }
            } catch (_: Throwable) {}
        }
        return false
    }

    fun openDeviceAboutSettings(context: Context): Boolean {
        cl.elboomlicanray.tvlauncher.service.KioskState.adminHomeBypassUntilMs = System.currentTimeMillis() + 120_000L
        val intents = listOf(
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            Intent().setComponent(
                android.content.ComponentName(
                    "com.android.tv.settings",
                    "com.android.tv.settings.about.AboutActivity"
                )
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        )
        for (intent in intents) {
            try {
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    return true
                }
            } catch (_: Throwable) {}
        }
        return false
    }
}
