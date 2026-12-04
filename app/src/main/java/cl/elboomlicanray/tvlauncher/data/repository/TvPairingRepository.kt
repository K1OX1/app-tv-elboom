package cl.elboomlicanray.tvlauncher.data.repository

import android.util.Log
import cl.elboomlicanray.tvlauncher.BuildConfig
import cl.elboomlicanray.tvlauncher.data.helper.HotelPreferencesHelper
import cl.elboomlicanray.tvlauncher.data.security.PersistentCookieJar
import cl.elboomlicanray.tvlauncher.data.security.TvDeviceSecurityManager
import cl.elboomlicanray.tvlauncher.domain.model.NetworkOfflineException
import cl.elboomlicanray.tvlauncher.domain.model.PairingStartResponse
import cl.elboomlicanray.tvlauncher.domain.model.PairingStatusResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TvPairingRepository @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val persistentCookieJar: PersistentCookieJar,
    private val securityManager: TvDeviceSecurityManager,
    private val preferencesHelper: HotelPreferencesHelper
) {
    companion object {
        private const val TAG = "TvPairingRepository"
        private const val BASE_PAIRING_URL = "https://elboom.cl/api/hotel-tv/pairing"
        private const val START_ENDPOINT = "$BASE_PAIRING_URL/start"
        private const val STATUS_ENDPOINT = "$BASE_PAIRING_URL/status"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    /**
     * Paso 1: Inicia el emparejamiento enviando el identificador permanente del televisor.
     * POST /api/hotel-tv/pairing/start
     */
    suspend fun startPairing(): Result<PairingStartResponse> = withContext(Dispatchers.IO) {
        try {
            val deviceId = securityManager.getDeviceId()
            val deviceLabel = securityManager.getDeviceLabel()

            val bodyJson = JSONObject().apply {
                put("deviceId", deviceId)
                put("deviceLabel", deviceLabel)
            }

            val request = Request.Builder()
                .url(START_ENDPOINT)
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("User-Agent", "ElBoom-SmartTV/${BuildConfig.VERSION_NAME}")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                val statusCode = response.code
                val responseText = response.body?.string().orEmpty()

                if (statusCode == 200) {
                    val json = JSONObject(responseText)
                    if (json.optBoolean("success", false)) {
                        val code = json.getString("code")
                        val expiresAt = json.getLong("expiresAt")
                        val approvalUrl = json.optString("approvalUrl", "https://elboom.cl/admin?tab=tv_updates&tv_pair=$code")
                        val qrDataUrl = json.optString("qrDataUrl", "").takeIf { it.isNotBlank() }

                        return@withContext Result.success(
                            PairingStartResponse(
                                success = true,
                                code = code,
                                expiresAt = expiresAt,
                                deviceId = deviceId,
                                approvalUrl = approvalUrl,
                                qrDataUrl = qrDataUrl
                            )
                        )
                    } else {
                        val errorMsg = json.optString("error", "Error al iniciar emparejamiento")
                        return@withContext Result.failure(Exception(errorMsg))
                    }
                } else {
                    val errorMsg = try {
                        JSONObject(responseText).optString("error", "Error de servidor (HTTP $statusCode)")
                    } catch (_: Exception) {
                        "Error de servidor (HTTP $statusCode)"
                    }
                    return@withContext Result.failure(Exception(errorMsg))
                }
            }
        } catch (_: IOException) {
            return@withContext Result.failure(NetworkOfflineException("Sin conexión a internet o tiempo de espera agotado"))
        } catch (e: Exception) {
            Log.e(TAG, "Error iniciando emparejamiento", e)
            return@withContext Result.failure(e)
        }
    }

    /**
     * Paso 2: Consulta el estado del emparejamiento usando POST (GET devuelve 405).
     * POST /api/hotel-tv/pairing/status con {"action": "status", "code": "...", "deviceId": "..."}
     */
    suspend fun pollPairingStatus(code: String): Result<PairingStatusResponse> = withContext(Dispatchers.IO) {
        try {
            val deviceId = securityManager.getDeviceId()
            val bodyJson = JSONObject().apply {
                put("action", "status")
                put("code", code.trim())
                put("deviceId", deviceId.trim())
            }

            val request = Request.Builder()
                .url(STATUS_ENDPOINT)
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("User-Agent", "ElBoom-SmartTV/${BuildConfig.VERSION_NAME}")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                val statusCode = response.code
                val responseText = response.body?.string().orEmpty()

                if (statusCode == 200) {
                    val json = JSONObject(responseText)
                    val status = json.optString("status", "pending")
                    val unitId = if (json.has("unitId") && !json.isNull("unitId")) json.optInt("unitId") else null

                    return@withContext Result.success(
                        PairingStatusResponse(
                            success = json.optBoolean("success", true),
                            status = status,
                            unitId = unitId
                        )
                    )
                } else {
                    return@withContext Result.failure(Exception("Error consultando estado (HTTP $statusCode)"))
                }
            }
        } catch (_: IOException) {
            return@withContext Result.failure(NetworkOfflineException("Sin conexión"))
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }
    }

    /**
     * Paso 3: Canje único de sesión (claim) al recibir status == "approved".
     * POST /api/hotel-tv/pairing/status con {"action": "claim", "code": "...", "deviceId": "..."}
     * El CookieJar persistente guarda automáticamente la cookie `elboom_tv_device` en disco.
     */
    suspend fun claimPairing(code: String): Result<PairingStatusResponse> = withContext(Dispatchers.IO) {
        try {
            val deviceId = securityManager.getDeviceId()
            val bodyJson = JSONObject().apply {
                put("action", "claim")
                put("code", code.trim())
                put("deviceId", deviceId.trim())
            }

            val request = Request.Builder()
                .url(STATUS_ENDPOINT)
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("User-Agent", "ElBoom-SmartTV/${BuildConfig.VERSION_NAME}")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                val statusCode = response.code
                val responseText = response.body?.string().orEmpty()

                if (statusCode == 200) {
                    val json = JSONObject(responseText)
                    val status = json.optString("status", "")
                    val unitId = if (json.has("unitId") && !json.isNull("unitId")) json.optInt("unitId") else null

                    if (unitId != null && unitId > 0 && (status == "claimed" || status == "approved")) {
                        // Guardar unitId de forma síncrona en disco
                        preferencesHelper.setConfiguredUnitId(unitId)

                        // Verificar que el CookieJar persistió la cookie elboom_tv_device en disco
                        val hasCookie = persistentCookieJar.hasValidSessionCookie()
                        if (!hasCookie) {
                            Log.w(TAG, "Claim respondido 200 pero elboom_tv_device no está en el CookieJar.")
                            return@withContext Result.failure(Exception("No se recibió la cookie de sesión del servidor."))
                        }

                        Log.i(TAG, "¡Televisor emparejado y sesión reclamada con éxito para Cabaña N°$unitId!")
                        return@withContext Result.success(
                            PairingStatusResponse(
                                success = true,
                                status = status,
                                unitId = unitId
                            )
                        )
                    } else {
                        val err = json.optString("error", "Respuesta inválida al reclamar sesión")
                        return@withContext Result.failure(Exception(err))
                    }
                } else {
                    val errorMsg = try {
                        JSONObject(responseText).optString("error", "Error en claim (HTTP $statusCode)")
                    } catch (_: Exception) {
                        "Error en claim (HTTP $statusCode)"
                    }
                    return@withContext Result.failure(Exception(errorMsg))
                }
            }
        } catch (_: IOException) {
            return@withContext Result.failure(NetworkOfflineException("Sin conexión a internet al reclamar sesión"))
        } catch (e: Exception) {
            Log.e(TAG, "Error en claimPairing", e)
            return@withContext Result.failure(e)
        }
    }

    /**
     * Desvincula este televisor y limpia la sesión local y el CookieJar.
     */
    fun unpair() {
        persistentCookieJar.clearHotelTvCookies()
        preferencesHelper.clearCabinConfiguration()
        Log.i(TAG, "Televisor desvinculado.")
    }
}
