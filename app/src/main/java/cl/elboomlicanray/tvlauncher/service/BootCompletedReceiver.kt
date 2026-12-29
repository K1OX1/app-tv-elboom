package cl.elboomlicanray.tvlauncher.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import cl.elboomlicanray.tvlauncher.MainActivity
import cl.elboomlicanray.tvlauncher.data.helper.HotelPreferencesHelper
import cl.elboomlicanray.tvlauncher.data.helper.KioskPermissionHelper

/**
 * Receptor de arranque automático del televisor (BOOT_COMPLETED / QUICKBOOT_POWERON).
 *
 * Permite que en televisores donde el fabricante oculta el selector de App de Inicio
 * o bloquea Accesibilidad, El Boom Lican Ray abra automáticamente al encender la TV
 * y re-habilite el Servicio de Accesibilidad si cuenta con WRITE_SECURE_SETTINGS o ADB.
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != "android.intent.action.QUICKBOOT_POWERON" &&
            action != "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            return
        }

        val appContext = context.applicationContext
        val homeGuard = HotelPreferencesHelper.isHomeGuardEnabledStatic(appContext)
        val zappingRemap = HotelPreferencesHelper.isZappingRemapEnabledStatic(appContext)
        KioskState.isHomeGuardEnabled = homeGuard
        KioskState.isZappingRemapEnabled = zappingRemap
        KioskState.zappingStrategy = HotelPreferencesHelper.getZappingStrategyStatic(appContext)

        if (homeGuard || zappingRemap) {
            try {
                KioskPermissionHelper.tryAutoEnableSilently(appContext)
            } catch (_: Throwable) {}
            try {
                KioskShellCommander.probeInBackground(appContext, force = true)
            } catch (_: Throwable) {}
        }

        if (HotelPreferencesHelper.isLaunchOnBootEnabledStatic(appContext)) {
            try {
                val launchIntent = Intent(appContext, MainActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                }
                appContext.startActivity(launchIntent)
            } catch (t: Throwable) {
                Log.w("BootCompletedReceiver", "No se pudo auto-iniciar en boot: ${t.message}")
            }
        }
    }
}
