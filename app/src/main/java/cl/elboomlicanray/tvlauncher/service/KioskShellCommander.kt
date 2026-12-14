package cl.elboomlicanray.tvlauncher.service

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Gestor de inyección de teclas físicas en Android TV para remapeo Kiosco (CH+ / CH-).
 *
 * Estrategias en orden de prioridad:
 * 1. Demonio Shell Local en TCP 127.0.0.1:8765 (< 1ms).
 * 2. Cliente ADB Local puro vía Dadb en 127.0.0.1:5555 con llave RSA persistente (< 5ms, sin Root).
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

    private val handlerThread = HandlerThread("KioskShellWorker").apply { start() }
    private val handler = Handler(handlerThread.looper)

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

    private fun tryDaemon8765(command: String): Boolean {
        return try {
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress("127.0.0.1", DAEMON_PORT), 220)
                socket.soTimeout = 700
                val writer = PrintWriter(OutputStreamWriter(socket.getOutputStream()), true)
                writer.println(command)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized
    private fun getOrConnectDadb(context: Context): Dadb? {
        val existing = cachedDadb
        if (existing != null) return existing
        return try {
            val keyPair = getOrCreateKeyPair(context)
            val adb = if (keyPair != null) {
                Dadb.create("127.0.0.1", ADB_LOCAL_PORT, keyPair, 900, 1800)
            } else {
                Dadb.create("127.0.0.1", ADB_LOCAL_PORT)
            }
            val probe = adb.shell("true")
            if (probe.exitCode == 0) {
                cachedDadb = adb
                lastStatusDetail = "ADB local 127.0.0.1:$ADB_LOCAL_PORT autorizado"
                adb
            } else {
                try { adb.close() } catch (_: Throwable) {}
                null
            }
        } catch (t: Throwable) {
            lastStatusDetail = "ADB local no disponible: ${t.message ?: t.javaClass.simpleName}"
            null
        }
    }

    private fun tryAdbLocal5555(context: Context, command: String): Boolean {
        val adb = getOrConnectDadb(context) ?: return false
        return try {
            val res = adb.shell(command)
            res.exitCode == 0
        } catch (_: Throwable) {
            // Reconectar una vez si el socket ADB cerró por reposo
            try { cachedDadb?.close() } catch (_: Throwable) {}
            cachedDadb = null
            val retried = getOrConnectDadb(context) ?: return false
            try {
                retried.shell(command).exitCode == 0
            } catch (_: Throwable) {
                try { cachedDadb?.close() } catch (_: Throwable) {}
                cachedDadb = null
                false
            }
        }
    }

    private fun tryRootSu(command: String): Boolean {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            p.waitFor() == 0
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Prueba los canales disponibles (8765 -> ADB 5555 -> Root su) en el hilo trabajador.
     * Útil al entrar a Zapping o desde el panel Admin/Kiosco.
     */
    fun probeInBackground(context: Context, force: Boolean = false, onResult: ((InjectionMethod, String) -> Unit)? = null) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        if (!force && now - lastProbeTimeMs < 8_000L && activeMethod != InjectionMethod.NONE) {
            onResult?.invoke(activeMethod, lastStatusDetail)
            return
        }
        handler.post {
            lastProbeTimeMs = System.currentTimeMillis()
            val detected = when {
                tryDaemon8765("true") -> {
                    lastStatusDetail = "Demonio local 127.0.0.1:$DAEMON_PORT activo"
                    InjectionMethod.DAEMON_8765
                }
                tryAdbLocal5555(appContext, "true") -> {
                    InjectionMethod.ADB_LOCAL_5555
                }
                tryRootSu("true") -> {
                    lastStatusDetail = "Permiso Superusuario (su) activo"
                    InjectionMethod.ROOT_SU
                }
                else -> {
                    if (lastStatusDetail == "Sin comprobar") {
                        lastStatusDetail = "Activa Depuración USB/Red en la TV para inyectar CH+/CH- sin Root"
                    }
                    InjectionMethod.NONE
                }
            }
            activeMethod = detected
            onResult?.invoke(detected, lastStatusDetail)
        }
    }

    /**
     * Inyecta una tecla física (`KEYCODE_CHANNEL_UP`, etc.) utilizando el canal privilegiado activo.
     */
    fun sendKeyEvent(context: Context, keyCode: Int) {
        val appContext = context.applicationContext
        val cmd = "input keyevent $keyCode"
        handler.post {
            when (activeMethod) {
                InjectionMethod.DAEMON_8765 -> {
                    if (tryDaemon8765(cmd)) return@post
                }
                InjectionMethod.ADB_LOCAL_5555 -> {
                    if (tryAdbLocal5555(appContext, cmd)) return@post
                }
                InjectionMethod.ROOT_SU -> {
                    if (tryRootSu(cmd)) return@post
                }
                InjectionMethod.NONE -> Unit
            }

            // Fallback completo en caso de pérdida de sesión o primer intento
            activeMethod = when {
                tryDaemon8765(cmd) -> InjectionMethod.DAEMON_8765
                tryAdbLocal5555(appContext, cmd) -> InjectionMethod.ADB_LOCAL_5555
                tryRootSu(cmd) -> InjectionMethod.ROOT_SU
                else -> InjectionMethod.NONE
            }
        }
    }
}
