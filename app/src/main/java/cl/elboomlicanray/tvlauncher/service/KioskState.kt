package cl.elboomlicanray.tvlauncher.service

/**
 * Estado en memoria global para coordinar el Launcher con el Servicio de Accesibilidad.
 */
object KioskState {
    @Volatile
    var isZappingForeground: Boolean = false

    @Volatile
    var isHomeGuardEnabled: Boolean = true

    @Volatile
    var isZappingRemapEnabled: Boolean = true

    @Volatile
    var isAccessibilityServiceConnected: Boolean = false

    @Volatile
    var zappingStrategy: String = "HARDWARE_CHANNEL"

    /**
     * Ventana temporal de bypass administrativo (ej. 2 minutos) para entrar a Ajustes del TV
     * o al launcher del sistema sin que el guardián regrese automáticamente a El Boom.
     */
    @Volatile
    var adminHomeBypassUntilMs: Long = 0L

    fun isAdminBypassActive(): Boolean = System.currentTimeMillis() < adminHomeBypassUntilMs
}
