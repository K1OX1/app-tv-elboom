package cl.elboomlicanray.tvlauncher.data.helper

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import cl.elboomlicanray.tvlauncher.presentation.home.MainActivityEvents
import cl.elboomlicanray.tvlauncher.presentation.inputs.HdmiInputActivity
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class ConnectedTvInput(
    val inputId: String,
    val label: String,
    val typeLabel: String,
    val stateLabel: String,
    val isActivelyConnected: Boolean,
    val type: Int
)

/**
 * Detector en tiempo real de entradas de video físicas conectadas en Smart TVs Android TV / Google TV.
 * Filtra estrictamente fuentes desconectadas para mostrar solo dispositivos conectados
 * (ej. PlayStation, Xbox, Nintendo Switch, Notebook vía HDMI).
 */
object TvInputSourceHelper {

    private const val TAG = "TvInputSourceHelper"

    private fun resolveTypeLabel(type: Int, rawLabel: String): String {
        val upper = rawLabel.uppercase()
        return when {
            type == TvInputInfo.TYPE_HDMI || upper.contains("HDMI") -> "HDMI"
            type == TvInputInfo.TYPE_DISPLAY_PORT -> "DisplayPort"
            type == TvInputInfo.TYPE_COMPOSITE -> "AV"
            type == TvInputInfo.TYPE_COMPONENT -> "Componente"
            type == TvInputInfo.TYPE_VGA -> "VGA"
            type == TvInputInfo.TYPE_DVI -> "DVI"
            type == TvInputInfo.TYPE_SCART -> "SCART"
            type == TvInputInfo.TYPE_SVIDEO -> "S-Video"
            else -> "Entrada Externa"
        }
    }

    internal fun shouldIncludeInput(
        isPassthrough: Boolean,
        type: Int,
        inputState: Int
    ): Boolean {
        val isExternalHardware = isPassthrough || type != TvInputInfo.TYPE_TUNER
        val isConnected = inputState == TvInputManager.INPUT_STATE_CONNECTED ||
            inputState == TvInputManager.INPUT_STATE_CONNECTED_STANDBY
        return isExternalHardware && isConnected
    }

    fun getConnectedExternalInputs(context: Context): List<ConnectedTvInput> {
        return try {
            val tvInputManager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
                ?: return emptyList()

            tvInputManager.tvInputList.mapNotNull { info ->
                val state = try {
                    tvInputManager.getInputState(info.id)
                } catch (_: Throwable) {
                    TvInputManager.INPUT_STATE_DISCONNECTED
                }
                if (!shouldIncludeInput(info.isPassthroughInput, info.type, state)) {
                    return@mapNotNull null
                }

                val baseLabel = info.loadLabel(context)?.toString()?.trim().orEmpty()
                val customLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    info.loadCustomLabel(context)?.toString()?.trim().orEmpty()
                } else ""

                val displayLabel = when {
                    customLabel.isNotBlank() && baseLabel.isNotBlank() && !customLabel.equals(baseLabel, ignoreCase = true) ->
                        "$customLabel ($baseLabel)"
                    customLabel.isNotBlank() -> customLabel
                    baseLabel.isNotBlank() -> baseLabel
                    else -> resolveTypeLabel(info.type, "")
                }

                val isActive = state == TvInputManager.INPUT_STATE_CONNECTED
                ConnectedTvInput(
                    inputId = info.id,
                    label = displayLabel,
                    typeLabel = resolveTypeLabel(info.type, displayLabel),
                    stateLabel = if (isActive) "Conectado" else "En espera (cable detectado)",
                    isActivelyConnected = isActive,
                    type = info.type
                )
            }.sortedWith(
                compareByDescending<ConnectedTvInput> { it.isActivelyConnected }
                    .thenBy { it.label.lowercase() }
            )
        } catch (t: Throwable) {
            Log.w(TAG, "No fue posible consultar TvInputManager: ${t.message}")
            emptyList()
        }
    }

    fun observeConnectedInputs(context: Context): Flow<List<ConnectedTvInput>> = callbackFlow {
        val tvInputManager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
        trySend(getConnectedExternalInputs(context))

        if (tvInputManager == null) {
            awaitClose {}
            return@callbackFlow
        }

        val handler = Handler(Looper.getMainLooper())
        val callback = object : TvInputManager.TvInputCallback() {
            override fun onInputStateChanged(inputId: String, state: Int) {
                trySend(getConnectedExternalInputs(context))
            }

            override fun onInputAdded(inputId: String) {
                trySend(getConnectedExternalInputs(context))
            }

            override fun onInputRemoved(inputId: String) {
                trySend(getConnectedExternalInputs(context))
            }

            override fun onInputUpdated(inputId: String) {
                trySend(getConnectedExternalInputs(context))
            }
        }

        try {
            tvInputManager.registerCallback(callback, handler)
        } catch (_: Throwable) {}

        awaitClose {
            try {
                tvInputManager.unregisterCallback(callback)
            } catch (_: Throwable) {}
        }
    }

    /**
     * Cambia la pantalla del televisor hacia la fuente HDMI / externa seleccionada.
     */
    fun switchToInput(context: Context, input: ConnectedTvInput): Boolean {
        MainActivityEvents.triggerReleaseDecoders()

        // Intento 1: Entregar passthrough URI a la app nativa de TV/HDMI del fabricante si existe
        try {
            val channelUri = TvContract.buildChannelUriForPassthroughInput(input.inputId)
            val externalIntent = Intent(Intent.ACTION_VIEW, channelUri).apply {
                putExtra("android.media.tv.extra.CHANNEL_URI", channelUri)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val matches = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.queryIntentActivities(externalIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryIntentActivities(externalIntent, 0)
            }.filter { it.activityInfo?.packageName != context.packageName }

            if (matches.isNotEmpty()) {
                externalIntent.setClassName(matches.first().activityInfo.packageName, matches.first().activityInfo.name)
                context.startActivity(externalIntent)
                return true
            }
        } catch (_: ActivityNotFoundException) {
        } catch (t: Throwable) {
            Log.w(TAG, "Intent ACTION_VIEW HDMI no soportado directo, usando visor integrado: ${t.message}")
        }

        // Intento 2: Visor nativo integrado mediante TvView passthrough
        return HdmiInputActivity.launch(context, input.inputId, input.label)
    }

    /**
     * Intenta abrir el selector de entradas nativo del sistema TV si el dispositivo no expone TIF.
     */
    fun openSystemInputPicker(context: Context): Boolean {
        val candidateIntents = listOf(
            Intent("android.tv.action.INPUT_SOURCE"),
            Intent("com.android.tv.action.PLAY_INPUT"),
            Intent("com.tcl.tv.action.INPUT_SOURCE"),
            Intent("com.xiaomi.mitv.action.INPUT_SOURCE")
        )
        for (intent in candidateIntents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    return true
                }
            } catch (_: Throwable) {}
        }
        return false
    }
}
