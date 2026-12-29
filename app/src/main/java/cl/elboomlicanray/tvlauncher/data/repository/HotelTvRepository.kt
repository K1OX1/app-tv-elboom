package cl.elboomlicanray.tvlauncher.data.repository

import android.util.Log
import cl.elboomlicanray.tvlauncher.BuildConfig
import cl.elboomlicanray.tvlauncher.data.helper.HotelPreferencesHelper
import cl.elboomlicanray.tvlauncher.data.security.PersistentCookieJar
import cl.elboomlicanray.tvlauncher.data.security.TvDeviceSecurityManager
import cl.elboomlicanray.tvlauncher.domain.model.AccommodationUnit
import cl.elboomlicanray.tvlauncher.domain.model.AuthTokenException
import cl.elboomlicanray.tvlauncher.domain.model.CleaningInfo
import cl.elboomlicanray.tvlauncher.domain.model.DynamicBedroom
import cl.elboomlicanray.tvlauncher.domain.model.DynamicCabinDetails
import cl.elboomlicanray.tvlauncher.domain.model.DynamicFaq
import cl.elboomlicanray.tvlauncher.domain.model.DynamicPropertyInfo
import cl.elboomlicanray.tvlauncher.domain.model.DynamicTinajaOption
import cl.elboomlicanray.tvlauncher.domain.model.DynamicTouristAttraction
import cl.elboomlicanray.tvlauncher.domain.model.GuestStayInfo
import cl.elboomlicanray.tvlauncher.domain.model.NetworkOfflineException
import cl.elboomlicanray.tvlauncher.domain.model.NextGuestInfo
import cl.elboomlicanray.tvlauncher.domain.model.OFFICIAL_ACCOMMODATION_UNITS
import cl.elboomlicanray.tvlauncher.domain.model.ScreenStayState
import cl.elboomlicanray.tvlauncher.domain.model.WeatherInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HotelTvRepository @Inject constructor(
    private val preferencesHelper: HotelPreferencesHelper,
    private val securityManager: TvDeviceSecurityManager,
    private val okHttpClient: OkHttpClient,
    private val persistentCookieJar: PersistentCookieJar
) {
    companion object {
        private const val TAG = "HotelTvRepository"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val OPEN_METEO_URL =
            "https://api.open-meteo.com/v1/forecast?latitude=-39.4897&longitude=-72.1554&models=gfs_seamless&current=temperature_2m,apparent_temperature,relative_humidity_2m,is_day,weather_code,wind_speed_10m&hourly=temperature_2m,weather_code,precipitation,precipitation_probability,cloud_cover,relative_humidity_2m&daily=weather_code,temperature_2m_max,temperature_2m_min,apparent_temperature_max,wind_speed_10m_max,precipitation_sum,precipitation_probability_max,uv_index_max,sunrise,sunset&timezone=America%2FSantiago&forecast_days=7"
        private const val ACCOMMODATIONS_URL = "https://elboom.cl/api/accommodations"
        private const val TOURIST_GUIDE_URL = "https://elboom.cl/api/tourist-guide"
        private const val PROPERTY_URL = "https://elboom.cl/api/property"

        /**
         * Protege privacidad offline: si una snapshot cifrada quedó de un huésped cuyo checkout
         * ya pasó antes de hoy (todayIso = "YYYY-MM-DD"), limpia los datos personales y deja el
         * estado operativo en Standby preservando Wi-Fi y configuración de cabaña.
         */
        internal fun sanitizeCachedStayIfPastCheckout(stay: GuestStayInfo, todayIso: String): GuestStayInfo {
            if (!stay.isOccupied) return stay
            val checkoutIso = stay.checkoutDate.trim().take(10)
            val isValidIso = Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(checkoutIso)
            if (isValidIso && checkoutIso < todayIso) {
                return stay.copy(
                    isOccupied = false,
                    screenState = ScreenStayState.STANDBY,
                    orderId = "",
                    guestFullName = "",
                    guestFirstName = "Estimado Huésped",
                    guestPhone = "",
                    guestEmail = "",
                    guestOriginCity = "Chile",
                    specialRequests = "",
                    balance = 0L,
                    totalAmount = 0L,
                    prepaidAmount = 0L,
                    isPaid = true,
                    balanceMessage = ""
                )
            }
            return stay
        }
    }

    fun evictStaleConnections() {
        try {
            okHttpClient.connectionPool.evictAll()
        } catch (_: Throwable) {}
    }

    fun loadCachedAccommodations(): List<DynamicCabinDetails>? {
        return preferencesHelper.getCachedAccommodationsJson()
            ?.let { runCatching { parseAccommodationsJson(it) }.getOrNull() }
            ?.takeIf { it.isNotEmpty() }
    }

    fun loadCachedTouristGuide(): List<DynamicTouristAttraction>? {
        return preferencesHelper.getCachedTouristGuideJson()
            ?.let { runCatching { parseTouristGuideJson(it) }.getOrNull() }
            ?.takeIf { it.isNotEmpty() }
    }

    fun loadCachedProperty(): DynamicPropertyInfo? {
        return preferencesHelper.getCachedPropertyJson()
            ?.let { runCatching { parsePropertyJson(it) }.getOrNull() }
    }

    fun loadCachedWeather(): WeatherInfo? {
        return preferencesHelper.getCachedWeatherJson()
            ?.let { runCatching { parseOpenMeteoWeather(it) }.getOrNull() }
    }

    fun loadCachedStaySnapshot(): GuestStayInfo? {
        if (preferencesHelper.isStandaloneModeEnabled() ||
            !preferencesHelper.isUnitConfigured() ||
            !persistentCookieJar.hasValidSessionCookie()
        ) {
            return null
        }
        val unit = preferencesHelper.getConfiguredUnitOrNull() ?: return null
        val raw = preferencesHelper.loadEncryptedStaySnapshot(unit.id, securityManager) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val parsed = parseHotelTvJson(json, unit)
            val todayIso = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(java.util.Date())
            sanitizeCachedStayIfPastCheckout(parsed, todayIso)
        }.getOrNull()
    }

    /**
     * Valida de forma reactiva un PIN / Token contra el backend oficial https://elboom.cl/api/hotel-tv.
     * Retorna Result.success(GuestStayInfo) si responde HTTP 200 OK.
     * Lanza AuthTokenException si responde HTTP 401 Unauthorized o 403.
     * Lanza NetworkOfflineException si hay error de conectividad o timeout.
     */
    suspend fun validateCabinToken(unitId: Int, token: String): Result<GuestStayInfo> = withContext(Dispatchers.IO) {
        val trimmedToken = token.trim()
        if (trimmedToken.isBlank()) {
            return@withContext Result.failure(AuthTokenException("El PIN / Token no puede estar vacío."))
        }
        val unit = OFFICIAL_ACCOMMODATION_UNITS.firstOrNull { it.id == unitId }
            ?: AccommodationUnit(unitId, "", "Cabaña N°$unitId", 6, "Cabaña")
        val endpoint = "${preferencesHelper.getApiBaseUrl()}?unit=$unitId&token=$trimmedToken"

        var connection: HttpURLConnection? = null
        try {
            val url = URL(endpoint)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Authorization", "Bearer $trimmedToken")
                setRequestProperty("User-Agent", "ElBoom-SmartTV/${cl.elboomlicanray.tvlauncher.BuildConfig.VERSION_NAME}")
                useCaches = false
            }

            val statusCode = connection.responseCode
            if (statusCode == 200) {
                val responseText = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(responseText)
                val isSuccess = json.optBoolean("success", true) || json.has("screen") || json.has("unit") || json.has("guest")
                if (isSuccess && !json.has("error")) {
                    val stayInfo = parseHotelTvJson(json, unit)
                    return@withContext Result.success(stayInfo)
                } else {
                    val errorMsg = json.optString("error", "Error en validación de cabaña")
                    return@withContext Result.failure(AuthTokenException(errorMsg))
                }
            } else if (statusCode == 401 || statusCode == 403) {
                return@withContext Result.failure(AuthTokenException("PIN / Token incorrecto para ${unit.name} (HTTP $statusCode). Verifica en elboom.cl/admin"))
            } else {
                return@withContext Result.failure(Exception("Error en servidor al validar (HTTP $statusCode)"))
            }
        } catch (e: Exception) {
            if (e is AuthTokenException) {
                return@withContext Result.failure(e)
            }
            if (e is java.io.IOException) {
                return@withContext Result.failure(NetworkOfflineException("Sin conexión a internet o tiempo de espera agotado"))
            }
            return@withContext Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    suspend fun fetchHotelStayData(): Result<GuestStayInfo> = withContext(Dispatchers.IO) {
        if (preferencesHelper.isStandaloneModeEnabled() ||
            !preferencesHelper.isUnitConfigured() ||
            !persistentCookieJar.hasValidSessionCookie()
        ) {
            return@withContext Result.failure(AuthTokenException("Televisor no emparejado. Se requiere vincular el dispositivo."))
        }

        val unit = preferencesHelper.getConfiguredUnitOrNull()
            ?: return@withContext Result.failure(AuthTokenException("No hay cabaña asignada a este televisor."))
        val endpoint = "${preferencesHelper.getApiBaseUrl()}?unit=${unit.id}"
        val deviceId = runCatching { securityManager.getDeviceId() }.getOrNull().orEmpty()

        var lastNetworkError: Exception? = null

        // Hasta 2 intentos rápidos: si el TV recién despertó de suspensión con un socket TCP viejo,
        // purgamos el pool de OkHttp y reintentamos tras 350ms antes de dar por caída la red.
        for (attempt in 0..1) {
            try {
                val reqBuilder = Request.Builder()
                    .url(endpoint)
                    .get()
                    .header("Accept", "application/json")
                    .header("Cache-Control", "no-cache")
                    .header("User-Agent", "ElBoom-SmartTV/${BuildConfig.VERSION_NAME}")
                if (deviceId.isNotBlank()) {
                    reqBuilder.header("x-tv-device-id", deviceId)
                }

                okHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                    val statusCode = response.code
                    val responseText = response.body?.string().orEmpty()

                    if (statusCode == 200) {
                        val json = JSONObject(responseText)
                        val isSuccess = json.optBoolean("success", true) || json.has("screen") || json.has("unit") || json.has("guest")
                        if (isSuccess && !json.has("error")) {
                            val parsedUnitId = json.optJSONObject("unit")?.optInt("id") ?: 0
                            val activeUnit = if (parsedUnitId > 0) {
                                if (parsedUnitId != preferencesHelper.getConfiguredUnitId()) {
                                    preferencesHelper.setConfiguredUnitId(parsedUnitId)
                                    Log.i(TAG, "Cabaña reasignada dinámicamente desde el panel a ID: $parsedUnitId")
                                }
                                preferencesHelper.getConfiguredUnit()
                            } else {
                                unit
                            }
                            preferencesHelper.saveEncryptedStaySnapshot(activeUnit.id, responseText, securityManager)
                            val stayInfo = parseHotelTvJson(json, activeUnit)
                            return@withContext Result.success(stayInfo)
                        }
                        lastNetworkError = NetworkOfflineException("Respuesta inválida del servidor")
                    } else if (statusCode == 401) {
                        // ÚNICAMENTE en HTTP 401 real: revocación o dispositivo no autorizado -> Zero Leak
                        persistentCookieJar.clearHotelTvCookies()
                        preferencesHelper.clearCabinConfiguration()
                        preferencesHelper.clearEncryptedStaySnapshot()
                        return@withContext Result.failure(AuthTokenException("Sesión revocada o cambiada por el administrador (HTTP 401)."))
                    } else {
                        // 429, 500, 502, 503, 504: NO borrar ni unitId, ni cookie, ni snapshot cifrada
                        lastNetworkError = NetworkOfflineException("Error temporal del servidor (HTTP $statusCode)")
                    }
                }
            } catch (e: IOException) {
                lastNetworkError = NetworkOfflineException("Sin conexión a internet: ${e.message}")
            } catch (e: Exception) {
                if (e is AuthTokenException) {
                    return@withContext Result.failure(e)
                }
                lastNetworkError = NetworkOfflineException("Error de comunicación con el servidor: ${e.message}")
            }

            if (attempt == 0) {
                evictStaleConnections()
                try {
                    kotlinx.coroutines.delay(350L)
                } catch (_: InterruptedException) {}
            }
        }

        Log.w(TAG, "Error temporal al sincronizar Hotel TV tras reintento: ${lastNetworkError?.message}")
        return@withContext Result.failure(lastNetworkError ?: NetworkOfflineException("Error temporal de conexión"))
    }

    suspend fun markCleaningReady(unitId: Int, taskToken: String): Result<Boolean> = withContext(Dispatchers.IO) {
        if (preferencesHelper.isStandaloneModeEnabled() ||
            !preferencesHelper.isUnitConfigured() ||
            !persistentCookieJar.hasValidSessionCookie()
        ) {
            return@withContext Result.success(false)
        }
        val activeUnit = preferencesHelper.getConfiguredUnitOrNull()
        if (taskToken.isBlank() || activeUnit == null || activeUnit.id != unitId) {
            return@withContext Result.success(false)
        }
        val endpoint = preferencesHelper.getApiBaseUrl().trimEnd('/') + "/cleaning/ready"
        try {
            val bodyJson = JSONObject().apply {
                put("unitId", unitId)
                put("taskToken", taskToken)
            }
            val request = Request.Builder()
                .url(endpoint)
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("User-Agent", "ElBoom-SmartTV/${BuildConfig.VERSION_NAME}")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                val statusCode = response.code
                if (statusCode == 401) {
                    persistentCookieJar.clearHotelTvCookies()
                    preferencesHelper.clearCabinConfiguration()
                    return@withContext Result.failure(AuthTokenException("Sesión revocada (HTTP 401)."))
                }
                val responseText = response.body?.string().orEmpty()
                val ok = statusCode in 200..299 &&
                    responseText.isNotBlank() &&
                    JSONObject(responseText).optBoolean("success", false)
                Result.success(ok)
            }
        } catch (_: IOException) {
            Result.success(false)
        } catch (_: org.json.JSONException) {
            Result.success(false)
        }
    }

    private fun parseHotelTvJson(json: JSONObject, unit: AccommodationUnit): GuestStayInfo {
        val screenStr = json.optString("screen", "")
        val isOccupied = if (screenStr.isNotBlank()) {
            screenStr.equals("IN_STAY", ignoreCase = true)
        } else {
            json.optBoolean("isOccupied", false)
        }

        val wifiObj = json.optJSONObject("wifi")
        val rawWifiNet = wifiObj?.optString("wifiNetwork", "") ?: ""
        val wifiNetwork = if (rawWifiNet.isNotBlank()) rawWifiNet else (wifiObj?.optString("network", "El Boom Starlink") ?: "El Boom Starlink")
        val rawWifiPass = wifiObj?.optString("wifiPassword", "") ?: ""
        val wifiPass = if (rawWifiPass.isNotBlank()) rawWifiPass else (wifiObj?.optString("password", "licanray_paraiso") ?: "licanray_paraiso")
        val wifiSpeedText = wifiObj?.optString("speedText", "Starlink Satelital Alta Velocidad") ?: "Starlink Satelital Alta Velocidad"

        val servicesObj = json.optJSONObject("services")
        val hostWhatsapp = servicesObj?.optString("hostWhatsapp", "+56972694597") ?: "+56972694597"
        val hostWhatsappFormatted = servicesObj?.optString("hostWhatsappFormatted", "+56 9 7269 4597") ?: "+56 9 7269 4597"

        val cleaningObj = json.optJSONObject("cleaning")
        val reportedStatus = cleaningObj?.optString("status")?.trim().orEmpty()
        val dirtyFlag = cleaningObj?.optString("isDirty")?.toBooleanStrictOrNull()
        val isDirty = screenStr.equals("CLEANING", true) || dirtyFlag == true ||
            reportedStatus.equals("SUCIA", true)
        val cleaningStatus = if (isDirty) "SUCIA" else reportedStatus.ifBlank {
            if (dirtyFlag == false || screenStr.equals("PREPARED", true)) "LIMPIA" else "SIN CONFIRMAR"
        }
        val cleaningSheets = cleaningObj?.optInt("sheetsCount", 0) ?: 0
        val cleaningNotes = cleaningObj?.optString("notes", "") ?: ""
        val cleaningInfo = CleaningInfo(
            sheetTotal = cleaningObj?.optInt("sheetsCount", -1)?.takeIf { it >= 0 },
            sheetDetails = cleaningObj?.optJSONArray("sheetsByType")?.let { rows ->
                (0 until rows.length()).mapNotNull { i ->
                    val row = rows.optJSONObject(i) ?: return@mapNotNull null
                    val type = row.optString("type").trim()
                    val count = row.optInt("count", -1)
                    if (type.isNotBlank() && count >= 0) "$count × $type" else null
                }.joinToString(" · ")
            }.orEmpty(),
            readyToken = cleaningObj?.optString("taskToken").orEmpty(),
            isDirty = isDirty,
            status = cleaningStatus,
            sheetsCount = cleaningSheets,
            notes = cleaningNotes
        )

        val nextGuestObj = json.optJSONObject("nextGuest")
        val ngOrderId = nextGuestObj?.optString("orderId", "") ?: ""
        val ngFullName = nextGuestObj?.optString("fullName", "")?.takeIf { it.isNotBlank() }
            ?: nextGuestObj?.optString("firstName", "")
            ?: ""
        val ngFirstName = nextGuestObj?.optString("firstName", "")?.takeIf { it.isNotBlank() }
            ?: ngFullName.trim().split("\\s+".toRegex()).firstOrNull().orEmpty()
        val ngCheckin = nextGuestObj?.optString("checkin", "") ?: ""
        val ngCheckout = nextGuestObj?.optString("checkout", "") ?: ""
        val ngNights = nextGuestObj?.optInt("nights", 1) ?: 1
        val ngBookingSource = nextGuestObj?.optString("bookingSource", "Directo Web El Boom")?.takeIf { it.isNotBlank() }
            ?: "Directo Web El Boom"
        val ngTotal = nextGuestObj?.optLong("total", 0L) ?: 0L
        val ngPrepay = nextGuestObj?.optLong("prepay", 0L) ?: 0L
        val ngBalance = nextGuestObj?.optLong("balance", 0L) ?: 0L
        val ngIsPaid = if (nextGuestObj != null && nextGuestObj.has("isPaid")) {
            nextGuestObj.optBoolean("isPaid", false)
        } else {
            ngBalance <= 0L && (ngPrepay > 0L || ngTotal > 0L)
        }
        val ngBalanceMsg = nextGuestObj?.optString("balanceMessage", "")?.takeIf { it.isNotBlank() }
            ?: if (ngIsPaid) "Cuenta al día" else if (ngBalance > 0L) "Saldo pendiente" else "Sin abono registrado"

        val nextGuestInfo = if (nextGuestObj != null) {
            val ngGuests = nextGuestObj.optJSONObject("guestsCount")
            val ngAdults = ngGuests?.optInt("adults", 2) ?: 2
            val ngChildren = ngGuests?.optInt("children", 0) ?: 0
            val ngTotalGuests = ngGuests?.optInt("total", ngAdults + ngChildren) ?: (ngAdults + ngChildren)
            NextGuestInfo(
                peopleLabel = listOfNotNull(
                    ngGuests?.optInt("adults", -1)?.takeIf { it >= 0 }?.let { "$it adultos" },
                    ngGuests?.optInt("children", -1)?.takeIf { it >= 0 }?.let { "$it niños" }
                ).joinToString(" · "),
                phone = nextGuestObj.optString("phone").takeUnless { it == "null" }.orEmpty(),
                pets = nextGuestObj.optString("hasPets").toBooleanStrictOrNull(),
                fullName = ngFullName,
                checkinTime = nextGuestObj.optString("checkinTime", "15:00 hrs"),
                adultsCount = ngAdults,
                childrenCount = ngChildren,
                totalGuests = ngTotalGuests,
                sheetsCount = nextGuestObj.optInt("sheetsCount", cleaningSheets),
                specialRequests = nextGuestObj.optString("specialRequests", "")
            )
        } else null

        val isLocallyCheckedIn = if (nextGuestInfo != null && nextGuestInfo.fullName.isNotBlank()) {
            preferencesHelper.isUnitGuestCheckedIn(unit.id, nextGuestInfo.fullName)
        } else false
        val isLocallyClean = preferencesHelper.isUnitForceClean(unit.id)

        val isAlojamientoLimpio = !isDirty && (dirtyFlag == false ||
            cleaningStatus.equals("LIMPIA", true) || screenStr.equals("PREPARED", true) ||
            isLocallyClean || isLocallyCheckedIn)

        // Si hay un próximo huésped asignado para hoy y el alojamiento está limpio o el huésped ya está en cabaña:
        // ¡Mostrar directamente la pantalla de Bienvenida del Huésped con TODOS los datos reales de su reserva!
        if (nextGuestInfo != null && nextGuestInfo.fullName.isNotBlank() && isAlojamientoLimpio && !isOccupied) {
            val firstName = ngFirstName.ifBlank { "Estimado Huésped" }
            return GuestStayInfo(
                isOccupied = true,
                screenState = ScreenStayState.IN_STAY,
                title = "¡Bienvenido, ${nextGuestInfo.fullName}!",
                subtitle = "Alojamientos El Boom · ${nextGuestInfo.fullName}",
                orderId = ngOrderId,
                guestFullName = nextGuestInfo.fullName,
                guestFirstName = firstName,
                guestPhone = "",
                guestEmail = "",
                guestOriginCity = "Chile",
                adultsCount = nextGuestInfo.adultsCount,
                childrenCount = nextGuestInfo.childrenCount,
                totalGuests = nextGuestInfo.totalGuests,
                bookingSource = ngBookingSource,
                vehiclePlate = "Estacionamiento techado Cabaña N°${unit.id}",
                selectedBedsSummary = unit.bedsDescription,
                specialRequests = nextGuestInfo.specialRequests,
                checkinDate = ngCheckin.ifBlank { "Hoy" },
                checkoutDate = ngCheckout,
                nights = ngNights,
                stayProgress = "Llegada hoy · $ngNights noche${if (ngNights > 1) "s" else ""}",
                totalAmount = ngTotal,
                prepaidAmount = ngPrepay,
                balance = ngBalance,
                isPaid = ngIsPaid,
                balanceMessage = ngBalanceMsg,
                isCheckoutDay = false,
                checkinOfficialTime = nextGuestInfo.checkinTime,
                checkoutOfficialTime = "11:00 hrs",
                rotationTime = "12:00 hrs",
                checkoutAlert = null,
                wifiNetwork = wifiNetwork,
                wifiPassword = wifiPass,
                wifiSpeedText = wifiSpeedText,
                cleaningInfo = cleaningInfo.copy(isDirty = false, status = "LIMPIA"),
                nextGuestInfo = nextGuestInfo,
                hostWhatsapp = hostWhatsapp,
                hostWhatsappFormatted = hostWhatsappFormatted
            )
        }

        val isCleaning = !isOccupied && isDirty
        val isPrepared = screenStr.equals("PREPARED", ignoreCase = true) && !isDirty

        if (isCleaning) {
            return GuestStayInfo(
                isOccupied = false,
                screenState = ScreenStayState.CLEANING,
                title = "Preparación de alojamiento",
                subtitle = "Preparación y Aseo · ${unit.name}",
                orderId = ngOrderId,
                guestFullName = ngFullName,
                guestFirstName = ngFirstName,
                adultsCount = nextGuestInfo?.adultsCount ?: 2,
                childrenCount = nextGuestInfo?.childrenCount ?: 0,
                totalGuests = nextGuestInfo?.totalGuests ?: 2,
                bookingSource = ngBookingSource,
                checkinDate = ngCheckin,
                checkoutDate = ngCheckout,
                nights = ngNights,
                stayProgress = if (ngFullName.isNotBlank()) "Llegada hoy · $ngNights noche${if (ngNights > 1) "s" else ""}" else "En preparación",
                totalAmount = ngTotal,
                prepaidAmount = ngPrepay,
                balance = ngBalance,
                isPaid = ngIsPaid,
                balanceMessage = ngBalanceMsg,
                selectedBedsSummary = unit.bedsDescription,
                wifiNetwork = wifiNetwork,
                wifiPassword = wifiPass,
                wifiSpeedText = wifiSpeedText,
                cleaningInfo = cleaningInfo,
                nextGuestInfo = nextGuestInfo,
                hostWhatsapp = hostWhatsapp,
                hostWhatsappFormatted = hostWhatsappFormatted
            )
        }

        if (isPrepared) {
            return GuestStayInfo(
                isOccupied = false,
                screenState = ScreenStayState.PREPARED,
                title = "Alojamiento preparado",
                subtitle = "Listo para recibir a ${nextGuestInfo?.fullName ?: "nuevo huésped"}",
                orderId = ngOrderId,
                guestFullName = ngFullName,
                guestFirstName = ngFirstName,
                adultsCount = nextGuestInfo?.adultsCount ?: 2,
                childrenCount = nextGuestInfo?.childrenCount ?: 0,
                totalGuests = nextGuestInfo?.totalGuests ?: 2,
                bookingSource = ngBookingSource,
                checkinDate = ngCheckin,
                checkoutDate = ngCheckout,
                nights = ngNights,
                stayProgress = if (ngFullName.isNotBlank()) "Llegada hoy · $ngNights noche${if (ngNights > 1) "s" else ""}" else "Preparado",
                totalAmount = ngTotal,
                prepaidAmount = ngPrepay,
                balance = ngBalance,
                isPaid = ngIsPaid,
                balanceMessage = ngBalanceMsg,
                wifiNetwork = wifiNetwork,
                wifiPassword = wifiPass,
                wifiSpeedText = wifiSpeedText,
                cleaningInfo = cleaningInfo,
                nextGuestInfo = nextGuestInfo,
                hostWhatsapp = hostWhatsapp,
                hostWhatsappFormatted = hostWhatsappFormatted
            )
        }

        if (!isOccupied) {
            return GuestStayInfo(
                isOccupied = false,
                screenState = ScreenStayState.STANDBY,
                title = json.optString("title", "Alojamiento disponible"),
                subtitle = json.optString("subtitle", "Alojamientos El Boom · Lican Ray"),
                wifiNetwork = wifiNetwork,
                wifiPassword = wifiPass,
                wifiSpeedText = wifiSpeedText,
                cleaningInfo = cleaningInfo,
                nextGuestInfo = nextGuestInfo,
                hostWhatsapp = hostWhatsapp,
                hostWhatsappFormatted = hostWhatsappFormatted
            )
        }

        val guestObj = json.optJSONObject("guest")
        val checkoutObj = json.optJSONObject("checkoutInfo")
        val isCheckoutDay = checkoutObj?.optBoolean("isCheckoutDay", false) ?: false

        val fullName = guestObj?.optString("fullName", "") ?: ""
        val firstName = guestObj?.optString("firstName", "Estimado Huésped") ?: "Estimado Huésped"
        val guestTitle = guestObj?.optString("title", "¡Bienvenido, $firstName!") ?: "¡Bienvenido, $firstName!"
        val orderId = guestObj?.optString("orderId", "") ?: ""
        val phone = guestObj?.optString("phone", "") ?: ""
        val email = guestObj?.optString("email", "") ?: ""
        val originCity = guestObj?.optString("originCity", "Chile") ?: "Chile"

        val guestsCountObj = guestObj?.optJSONObject("guestsCount")
        val adults = guestsCountObj?.optInt("adults", unit.capacity) ?: unit.capacity
        val children = guestsCountObj?.optInt("children", 0) ?: 0
        val totalGuests = guestsCountObj?.optInt("total", adults + children) ?: (adults + children)

        val bookingSource = guestObj?.optString("bookingSource", "Directo Web El Boom") ?: "Directo Web El Boom"
        val vehiclePlate = guestObj?.optString("vehiclePlate", "Estacionamiento techado Cabaña N°${unit.id}") ?: "Estacionamiento techado Cabaña N°${unit.id}"
        val selectedBeds = guestObj?.optString("selectedBedsSummary", unit.bedsDescription) ?: unit.bedsDescription
        val specialRequests = guestObj?.optString("specialRequests", "") ?: ""

        val checkin = guestObj?.optString("checkin", "") ?: ""
        val checkout = guestObj?.optString("checkout", "") ?: ""
        val nights = guestObj?.optInt("nights", 1) ?: 1
        val stayProgress = guestObj?.optString("stayProgress", "Estadía en curso") ?: "Estadía en curso"
        val total = guestObj?.optLong("total", 0L) ?: 0L
        val prepay = guestObj?.optLong("prepay", 0L) ?: 0L
        val balance = guestObj?.optLong("balance", 0L) ?: 0L
        val isPaid = if (guestObj != null && guestObj.has("isPaid")) {
            guestObj.optBoolean("isPaid", false)
        } else {
            balance <= 0L && (prepay > 0L || total > 0L)
        }
        val balanceMessage = guestObj?.optString("balanceMessage", "")?.takeIf { it.isNotBlank() }
            ?: if (isPaid) "Cuenta al día" else if (balance > 0L) "Saldo pendiente" else "Sin abono registrado"
        val checkoutAlert = if (checkoutObj?.has("checkoutAlert") == true && !checkoutObj.isNull("checkoutAlert")) checkoutObj.optString("checkoutAlert") else null

        val screenState = if (isCheckoutDay) ScreenStayState.CHECKOUT_DAY else ScreenStayState.IN_STAY

        return GuestStayInfo(
            isOccupied = true,
            screenState = screenState,
            title = guestTitle,
            subtitle = "Alojamientos El Boom · $fullName",
            orderId = orderId,
            guestFullName = fullName,
            guestFirstName = firstName,
            guestPhone = phone,
            guestEmail = email,
            guestOriginCity = originCity,
            adultsCount = adults,
            childrenCount = children,
            totalGuests = totalGuests,
            bookingSource = bookingSource,
            vehiclePlate = vehiclePlate,
            selectedBedsSummary = selectedBeds,
            specialRequests = specialRequests,
            checkinDate = checkin,
            checkoutDate = checkout,
            nights = nights,
            stayProgress = stayProgress,
            totalAmount = total,
            prepaidAmount = prepay,
            balance = balance,
            isPaid = isPaid,
            balanceMessage = balanceMessage,
            isCheckoutDay = isCheckoutDay,
            checkinOfficialTime = checkoutObj?.optString("checkinOfficialTime", "15:00 hrs") ?: "15:00 hrs",
            checkoutOfficialTime = checkoutObj?.optString("checkoutOfficialTime", "11:00 hrs") ?: "11:00 hrs",
            rotationTime = checkoutObj?.optString("rotationTime", "12:00 hrs") ?: "12:00 hrs",
            checkoutAlert = checkoutAlert,
            wifiNetwork = wifiNetwork,
            wifiPassword = wifiPass,
            wifiSpeedText = wifiSpeedText,
            cleaningInfo = cleaningInfo,
            nextGuestInfo = nextGuestInfo,
            hostWhatsapp = hostWhatsapp,
            hostWhatsappFormatted = hostWhatsappFormatted
        )
    }

    suspend fun fetchLicanRayWeather(allowNetwork: Boolean = true): Result<WeatherInfo> = withContext(Dispatchers.IO) {
        if (allowNetwork) {
            try {
                val request = Request.Builder()
                    .url(OPEN_METEO_URL)
                    .get()
                    .header("Accept", "application/json")
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (response.code == 200) {
                        val responseText = response.body?.string().orEmpty()
                        val parsed = parseOpenMeteoWeather(responseText)
                        if (parsed != null) {
                            preferencesHelper.setCachedWeatherJson(responseText)
                            return@withContext Result.success(parsed)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error consultando clima en vivo, usando caché local: ${e.message}")
            }
        }

        loadCachedWeather()?.let { return@withContext Result.success(it) }

        Result.success(
            WeatherInfo(
                temperatureC = 19.0,
                conditionDescription = "Lican Ray",
                conditionIcon = "🌤️",
                isDay = true,
                weeklyForecast = getDefaultWeeklyForecast()
            )
        )
    }

    private fun parseOpenMeteoWeather(responseText: String): WeatherInfo? {
        val root = JSONObject(responseText)
        val current = root.optJSONObject("current") ?: return null

        val temp = current.optDouble("temperature_2m", 18.0)
        val feelsLike = current.optDouble("apparent_temperature", temp)
        val humidity = current.optInt("relative_humidity_2m", 55)
        val currentWind = current.optDouble("wind_speed_10m", 8.0).toInt()
        val code = current.optInt("weather_code", 0)
        val isDay = current.optInt("is_day", 1) == 1
        val (icon, desc) = mapWmoWeatherCode(code, isDay)

        val hourly = root.optJSONObject("hourly")
        val hourlyTimes = hourly?.optJSONArray("time")
        val hourlyTemps = hourly?.optJSONArray("temperature_2m")
        val hourlyCodes = hourly?.optJSONArray("weather_code")
        val hourlyPrecip = hourly?.optJSONArray("precipitation")
        val hourlyProbs = hourly?.optJSONArray("precipitation_probability")
        val hourlyClouds = hourly?.optJSONArray("cloud_cover")
        val hourlyHumidities = hourly?.optJSONArray("relative_humidity_2m")

        // Extraer próximas 6 franjas cada 2 horas desde la hora actual de Licán Ray
        val currentTimeStr = current.optString("time", "")
        val currentHourPrefix = if (currentTimeStr.length >= 13) currentTimeStr.substring(0, 13) else ""
        val hourlyList = mutableListOf<cl.elboomlicanray.tvlauncher.domain.model.HourlyForecast>()
        var currentRainProb = 0
        if (hourlyTimes != null && hourlyTemps != null) {
            var startIdx = 0
            if (currentHourPrefix.isNotBlank()) {
                for (h in 0 until hourlyTimes.length()) {
                    if (hourlyTimes.optString(h).startsWith(currentHourPrefix)) {
                        startIdx = h
                        break
                    }
                }
            }
            currentRainProb = hourlyProbs?.optInt(startIdx, 0) ?: 0
            var idx = startIdx + 1
            while (idx < hourlyTimes.length() && hourlyList.size < 6) {
                val tStr = hourlyTimes.optString(idx, "")
                val hh = if (tStr.length >= 16) tStr.substring(11, 16) else "${idx % 24}:00"
                val hTemp = kotlin.math.round(hourlyTemps.optDouble(idx, temp)).toInt()
                val hRain = hourlyPrecip?.optDouble(idx, 0.0) ?: 0.0
                val hCloud = hourlyClouds?.optInt(idx, 50) ?: 50
                val rawHCode = hourlyCodes?.optInt(idx, 2) ?: 2
                // Evitar falsos iconos de lluvia cuando precipitación horaria es prácticamente nula (< 0.25mm)
                val refinedHCode = if (rawHCode in 51..82 && hRain < 0.25) {
                    when {
                        hCloud < 25 -> 0
                        hCloud < 70 -> 2
                        else -> 3
                    }
                } else rawHCode
                hourlyList.add(
                    cl.elboomlicanray.tvlauncher.domain.model.HourlyForecast(
                        hourLabel = hh,
                        tempC = hTemp,
                        weatherCode = refinedHCode,
                        rainProbPercent = hourlyProbs?.optInt(idx, 0) ?: 0
                    )
                )
                idx += 2
            }
        }

        // Procesar Pronóstico de 7 Días usando análisis DIURNO (09:00-20:00)
        // para evitar que una llovizna nocturna de 0.2mm marque todo el día como lluvioso
        val daily = root.optJSONObject("daily")
        val weeklyList = mutableListOf<cl.elboomlicanray.tvlauncher.domain.model.DayForecast>()

        if (daily != null) {
            val times = daily.optJSONArray("time")
            val weatherCodes = daily.optJSONArray("weather_code")
            val maxTemps = daily.optJSONArray("temperature_2m_max")
            val minTemps = daily.optJSONArray("temperature_2m_min")
            val feelsMaxTemps = daily.optJSONArray("apparent_temperature_max")
            val windSpeeds = daily.optJSONArray("wind_speed_10m_max")
            val precipSums = daily.optJSONArray("precipitation_sum")
            val precipProbs = daily.optJSONArray("precipitation_probability_max")
            val uvMaxs = daily.optJSONArray("uv_index_max")
            val sunrises = daily.optJSONArray("sunrise")
            val sunsets = daily.optJSONArray("sunset")

            val count = times?.length() ?: 0
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            val dayFormat = java.text.SimpleDateFormat("EEE", java.util.Locale("es", "CL"))
            val dayNumFormat = java.text.SimpleDateFormat("d", java.util.Locale("es", "CL"))
            val fullDateFormat = java.text.SimpleDateFormat("EEEE d 'de' MMMM", java.util.Locale("es", "CL"))
            val slotHours = listOf(8, 11, 14, 17, 20, 23)

            for (i in 0 until minOf(count, 7)) {
                val dateStr = times?.optString(i) ?: ""
                var dayOfWeek = "DÍA"
                var dayNumber = "${i + 1}"
                var fullDayLabel = dateStr
                try {
                    val parsedDate = sdf.parse(dateStr)
                    if (parsedDate != null) {
                        dayOfWeek = dayFormat.format(parsedDate).uppercase().replace(".", "")
                        dayNumber = dayNumFormat.format(parsedDate)
                        fullDayLabel = fullDateFormat.format(parsedDate).replaceFirstChar { it.uppercase() }
                    }
                } catch (_: Exception) {}

                val rawDailyCode = weatherCodes?.optInt(i, 2) ?: 2
                val maxT = kotlin.math.round(maxTemps?.optDouble(i, 18.0) ?: 18.0).toInt()
                val minT = kotlin.math.round(minTemps?.optDouble(i, 8.0) ?: 8.0).toInt()
                val feelsMaxT = kotlin.math.round(feelsMaxTemps?.optDouble(i, maxT.toDouble()) ?: maxT.toDouble()).toInt()
                val windKmh = kotlin.math.round(windSpeeds?.optDouble(i, 8.0) ?: 8.0).toInt()
                val dailyRainMm = precipSums?.optDouble(i, 0.0) ?: 0.0
                val dailyRainProb = precipProbs?.optInt(i, 0) ?: 0
                val uvMax = uvMaxs?.optDouble(i, 5.0) ?: 5.0
                val sunriseStr = sunrises?.optString(i, "")?.takeIf { it.length >= 16 }?.substring(11, 16) ?: "06:15"
                val sunsetStr = sunsets?.optString(i, "")?.takeIf { it.length >= 16 }?.substring(11, 16) ?: "21:00"

                // Extraer 6 franjas horarias reales (08:00, 11:00, 14:00, 17:00, 20:00, 23:00) y humedad media del día
                val daySlots = mutableListOf<cl.elboomlicanray.tvlauncher.domain.model.HourlyForecast>()
                var humSum = 0
                var humCount = 0
                if (hourlyTemps != null && hourlyCodes != null) {
                    for (targetHour in slotHours) {
                        val hIdx = i * 24 + targetHour
                        if (hIdx < hourlyTemps.length()) {
                            val hTemp = kotlin.math.round(hourlyTemps.optDouble(hIdx, maxT.toDouble())).toInt()
                            val hRain = hourlyPrecip?.optDouble(hIdx, 0.0) ?: 0.0
                            val hCloud = hourlyClouds?.optInt(hIdx, 50) ?: 50
                            val rawHCode = hourlyCodes.optInt(hIdx, 2)
                            val refinedHCode = if (rawHCode in 51..82 && hRain < 0.25) {
                                when {
                                    hCloud < 25 -> 0
                                    hCloud < 70 -> 2
                                    else -> 3
                                }
                            } else rawHCode
                            daySlots.add(
                                cl.elboomlicanray.tvlauncher.domain.model.HourlyForecast(
                                    hourLabel = String.format(java.util.Locale.US, "%02d:00", targetHour),
                                    tempC = hTemp,
                                    weatherCode = refinedHCode,
                                    rainProbPercent = hourlyProbs?.optInt(hIdx, 0) ?: 0
                                )
                            )
                            val hHum = hourlyHumidities?.optInt(hIdx, -1) ?: -1
                            if (hHum in 1..100) {
                                humSum += hHum
                                humCount++
                            }
                        }
                    }
                }
                val dayHumidity = if (humCount > 0) humSum / humCount else humidity

                // Analizar franja diurna 09:00 a 20:00 (12 horas) para el icono representativo real del día
                val wCode = computeAccurateDaytimeWmoCode(
                    dayIndex = i,
                    fallbackDailyCode = rawDailyCode,
                    hourlyCodes = hourlyCodes,
                    hourlyPrecip = hourlyPrecip,
                    hourlyClouds = hourlyClouds
                )
                val (wIcon, wDesc) = mapWmoWeatherCode(wCode, isDay = true)

                weeklyList.add(
                    cl.elboomlicanray.tvlauncher.domain.model.DayForecast(
                        dateString = dateStr,
                        dayOfWeek = if (i == 0) "HOY" else dayOfWeek,
                        dayNumber = dayNumber,
                        fullDayLabel = fullDayLabel,
                        weatherCode = wCode,
                        conditionDescription = wDesc,
                        conditionIcon = wIcon,
                        maxTempC = maxT,
                        minTempC = minT,
                        feelsLikeMaxC = feelsMaxT,
                        humidityPercent = dayHumidity,
                        windKmH = windKmh,
                        rainProbPercent = dailyRainProb,
                        precipitationMm = dailyRainMm,
                        uvIndexMax = uvMax,
                        sunrise = sunriseStr,
                        sunset = sunsetStr,
                        hourlySlots = daySlots
                    )
                )
            }
        }

        val finalWeekly = if (weeklyList.isNotEmpty()) weeklyList else getDefaultWeeklyForecast()

        return WeatherInfo(
            temperatureC = temp,
            feelsLikeC = feelsLike,
            humidityPercent = humidity,
            windKmH = currentWind,
            rainProbPercent = currentRainProb,
            conditionDescription = desc,
            conditionIcon = icon,
            isDay = isDay,
            weatherCode = code,
            hourlyForecast = hourlyList,
            weeklyForecast = finalWeekly
        )
    }

    /**
     * Determina el código WMO real de la jornada analizando las horas diurnas (09:00 a 20:00).
     * Evita el sesgo de Open-Meteo `daily.weather_code` donde 0.1 mm de rocío a las 04:00 AM
     * marca un día completamente soleado/parcialmente nublado como lluvioso.
     */
    private fun computeAccurateDaytimeWmoCode(
        dayIndex: Int,
        fallbackDailyCode: Int,
        hourlyCodes: org.json.JSONArray?,
        hourlyPrecip: org.json.JSONArray?,
        hourlyClouds: org.json.JSONArray?
    ): Int {
        if (hourlyCodes == null || hourlyPrecip == null || hourlyClouds == null) {
            return fallbackDailyCode
        }
        val dayStart = dayIndex * 24 + 9
        val dayEnd = dayIndex * 24 + 21
        if (dayEnd > hourlyCodes.length()) return fallbackDailyCode

        var daytimeRainMm = 0.0
        var stormHours = 0
        var rainyHours = 0
        var clearOrPartlyHours = 0
        var cloudSum = 0
        val sampleCount = dayEnd - dayStart

        for (h in dayStart until dayEnd) {
            val c = hourlyCodes.optInt(h, 2)
            val p = hourlyPrecip.optDouble(h, 0.0)
            val cl = hourlyClouds.optInt(h, 50)
            daytimeRainMm += p
            cloudSum += cl
            if (c >= 95) stormHours++
            if (p >= 0.4 || c in 61..86) rainyHours++
            if (c <= 2) clearOrPartlyHours++
        }

        val avgCloud = cloudSum / sampleCount.coerceAtLeast(1)
        return when {
            stormHours > 0 && daytimeRainMm >= 2.0 -> 95
            daytimeRainMm >= 5.0 || rainyHours >= 5 -> 63
            daytimeRainMm >= 1.5 || (rainyHours >= 3 && daytimeRainMm >= 0.8) -> 61
            avgCloud < 24 -> 0
            avgCloud < 68 || clearOrPartlyHours >= 3 -> 2
            else -> 3
        }
    }

    private fun getDefaultWeeklyForecast(): List<cl.elboomlicanray.tvlauncher.domain.model.DayForecast> {
        val cal = java.util.Calendar.getInstance()
        val dayFormat = java.text.SimpleDateFormat("EEE", java.util.Locale("es", "CL"))
        val dayNumFormat = java.text.SimpleDateFormat("d", java.util.Locale("es", "CL"))
        val list = mutableListOf<cl.elboomlicanray.tvlauncher.domain.model.DayForecast>()
        val defaultCodes = listOf(1, 80, 2, 0, 3, 61, 80)
        val defaultMax = listOf(19, 17, 19, 21, 18, 16, 17)
        val defaultMin = listOf(7, 7, 8, 9, 9, 8, 8)
        val defaultWind = listOf(8, 10, 10, 6, 11, 12, 8)

        for (i in 0 until 7) {
            val dName = dayFormat.format(cal.time).uppercase().replace(".", "")
            val dNum = dayNumFormat.format(cal.time)
            val code = defaultCodes[i % defaultCodes.size]
            val (icon, desc) = mapWmoWeatherCode(code, isDay = true)
            list.add(
                cl.elboomlicanray.tvlauncher.domain.model.DayForecast(
                    dateString = "",
                    dayOfWeek = dName,
                    dayNumber = dNum,
                    weatherCode = code,
                    conditionDescription = desc,
                    conditionIcon = icon,
                    maxTempC = defaultMax[i],
                    minTempC = defaultMin[i],
                    windKmH = defaultWind[i]
                )
            )
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return list
    }

    private fun mapWmoWeatherCode(code: Int, isDay: Boolean): Pair<String, String> {
        return when (code) {
            0 -> if (isDay) Pair("☀️", "Despejado") else Pair("🌙", "Noche despejada")
            1, 2 -> if (isDay) Pair("🌤️", "Parcialmente nublado") else Pair("☁️", "Nubosidad parcial")
            3 -> Pair("☁️", "Nublado")
            45, 48 -> Pair("🌫️", "Niebla matinal")
            51, 53, 55 -> Pair("🌦️", "Llovizna")
            61, 63 -> Pair("🌧️", "Lluvia suave")
            65 -> Pair("🌧️", "Lluvia intensa")
            71, 73, 75 -> Pair("❄️", "Nieve")
            80, 81, 82 -> Pair("🌧️", "Chubascos")
            95, 96, 99 -> Pair("⛈️", "Tormenta eléctrica")
            else -> Pair("⛅", "Lican Ray")
        }
    }

    // =============================================================================================
    // CMS DINÁMICO 1: CABAÑAS (FOTOS HD, VIDEO TOUR Y CAMAS)
    // =============================================================================================
    suspend fun fetchDynamicAccommodations(allowNetwork: Boolean = true): Result<List<DynamicCabinDetails>> = withContext(Dispatchers.IO) {
        val cachedData = preferencesHelper.getCachedAccommodationsJson()?.let { runCatching { parseAccommodationsJson(it) }.getOrNull() }?.takeIf { it.isNotEmpty() }
        val cachedEtag = preferencesHelper.getHttpHeader("etag_accommodations")
        val cachedLastMod = preferencesHelper.getHttpHeader("lastmod_accommodations")

        if (allowNetwork) {
            try {
                val reqBuilder = Request.Builder()
                    .url(ACCOMMODATIONS_URL)
                    .get()
                    .header("Accept", "application/json")
                if (cachedData != null && !cachedEtag.isNullOrBlank()) reqBuilder.header("If-None-Match", cachedEtag)
                if (cachedData != null && !cachedLastMod.isNullOrBlank()) reqBuilder.header("If-Modified-Since", cachedLastMod)

                okHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                    val responseCode = response.code
                    if (responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
                        Log.d(TAG, "Accommodations HTTP 304 (Not Modified): Reutilizando caché de disco sin transferencia de red.")
                        cachedData?.let { return@withContext Result.success(it) }
                    } else if (responseCode == 200) {
                        val etag = response.header("ETag")
                        val lastMod = response.header("Last-Modified")
                        val responseText = response.body?.string().orEmpty()
                        val cabins = parseAccommodationsJson(responseText)
                        if (cabins.isNotEmpty()) {
                            val cacheWritten = preferencesHelper.setCachedAccommodationsJson(responseText)
                            preferencesHelper.setHttpHeader("etag_accommodations", if (cacheWritten) etag else null)
                            preferencesHelper.setHttpHeader("lastmod_accommodations", if (cacheWritten) lastMod else null)
                            return@withContext Result.success(cabins)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Fallo al consultar accommodations en vivo, revisando cache: ${e.message}")
            }
        }

        // Fallback a Cache Offline
        cachedData?.let { return@withContext Result.success(it) }

        Result.failure(Exception("No se pudieron cargar cabañas dinámicas"))
    }

    private fun parseAccommodationsJson(jsonString: String): List<DynamicCabinDetails> {
        val root = JSONObject(jsonString)
        val array = root.optJSONArray("accommodations") ?: return emptyList()
        val list = mutableListOf<DynamicCabinDetails>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optInt("id", 0)
            if (id <= 0) continue

            val imagesList = mutableListOf<String>()
            val imgArr = obj.optJSONArray("images")
            if (imgArr != null) {
                for (j in 0 until imgArr.length()) {
                    val img = imgArr.optString(j, "")
                    if (img.isNotBlank()) imagesList.add(img)
                }
            }

            val amenitiesList = mutableListOf<String>()
            val amenArr = obj.optJSONArray("amenities")
            if (amenArr != null) {
                for (j in 0 until amenArr.length()) {
                    val amen = amenArr.optString(j, "")
                    if (amen.isNotBlank()) amenitiesList.add(amen)
                }
            }

            val bedroomsList = mutableListOf<DynamicBedroom>()
            val bedArr = obj.optJSONArray("bedrooms")
            if (bedArr != null) {
                for (j in 0 until bedArr.length()) {
                    val bObj = bedArr.optJSONObject(j) ?: continue
                    val bId = bObj.optString("id", "")
                    val bName = bObj.optString("name", "Dormitorio")
                    val bedsSummary = StringBuilder()
                    val subBeds = bObj.optJSONArray("beds")
                    if (subBeds != null) {
                        for (k in 0 until subBeds.length()) {
                            val bedItem = subBeds.optJSONObject(k)
                            val bType = bedItem?.optString("type", "") ?: ""
                            val bCount = bedItem?.optInt("count", 1) ?: 1
                            val bedFormatted = formatBedType(bType)
                            val label = if (bCount > 1) "$bCount $bedFormatted" else "1 $bedFormatted"
                            if (bedsSummary.isNotEmpty()) bedsSummary.append(" · ")
                            bedsSummary.append(label)
                        }
                    }
                    bedroomsList.add(DynamicBedroom(bId, bName, bedsSummary.toString()))
                }
            }

            list.add(
                DynamicCabinDetails(
                    id = id,
                    nobedsId = obj.optString("nobedsId", ""),
                    name = obj.optString("name", "Cabaña N°$id"),
                    type = obj.optString("type", "Cabaña"),
                    area = obj.optInt("area", 80),
                    capacity = obj.optInt("capacity", 8),
                    bathrooms = obj.optInt("bathrooms", 2),
                    bedsSummary = obj.optString("beds", ""),
                    view = obj.optString("view", "Bosque Nativo y Jardines"),
                    description = obj.optString("description", ""),
                    youtubeVideoId = obj.optString("youtubeVideoId", ""),
                    videoUrl = obj.optString("videoUrl", "").takeIf { it.startsWith("https://") || it.startsWith("http://") }.orEmpty(),
                    images = imagesList,
                    amenities = amenitiesList,
                    tinajaDetails = obj.optString("tinajaDetails", ""),
                    bedrooms = bedroomsList
                )
            )
        }
        return list
    }

    private fun formatBedType(type: String): String {
        return when (type.trim().lowercase()) {
            "2p" -> "Cama 2 plazas"
            "1.5p" -> "Cama 1.5 plazas"
            "1p" -> "Cama 1 plaza"
            "litera_1.5p" -> "Litera de 1.5 plazas"
            "litera_1p" -> "Litera de 1 plaza"
            "sofa_cama" -> "Sofá cama"
            "king" -> "Cama King"
            "queen" -> "Cama Queen"
            else -> type.replace("_", " ").replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale.getDefault()) else it.toString() }
        }
    }

    // =============================================================================================
    // CMS DINÁMICO 2: GUÍA TURÍSTICA & ATRACTIVOS (TERMAS, PARQUES, PLAYAS)
    // =============================================================================================
    suspend fun fetchDynamicTouristGuide(allowNetwork: Boolean = true): Result<List<DynamicTouristAttraction>> = withContext(Dispatchers.IO) {
        val cachedData = preferencesHelper.getCachedTouristGuideJson()?.let { runCatching { parseTouristGuideJson(it) }.getOrNull() }?.takeIf { it.isNotEmpty() }
        val cachedEtag = preferencesHelper.getHttpHeader("etag_tourist_guide")
        val cachedLastMod = preferencesHelper.getHttpHeader("lastmod_tourist_guide")

        if (allowNetwork) {
            try {
                val reqBuilder = Request.Builder()
                    .url(TOURIST_GUIDE_URL)
                    .get()
                    .header("Accept", "application/json")
                if (cachedData != null && !cachedEtag.isNullOrBlank()) reqBuilder.header("If-None-Match", cachedEtag)
                if (cachedData != null && !cachedLastMod.isNullOrBlank()) reqBuilder.header("If-Modified-Since", cachedLastMod)

                okHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                    val responseCode = response.code
                    if (responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
                        Log.d(TAG, "TouristGuide HTTP 304 (Not Modified): Reutilizando atractivos desde caché de disco.")
                        cachedData?.let { return@withContext Result.success(it) }
                    } else if (responseCode == 200) {
                        val etag = response.header("ETag")
                        val lastMod = response.header("Last-Modified")
                        val responseText = response.body?.string().orEmpty()
                        val items = parseTouristGuideJson(responseText)
                        if (items.isNotEmpty()) {
                            val cacheWritten = preferencesHelper.setCachedTouristGuideJson(responseText)
                            preferencesHelper.setHttpHeader("etag_tourist_guide", if (cacheWritten) etag else null)
                            preferencesHelper.setHttpHeader("lastmod_tourist_guide", if (cacheWritten) lastMod else null)
                            return@withContext Result.success(items)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Fallo al consultar tourist guide en vivo, revisando cache: ${e.message}")
            }
        }

        cachedData?.let { return@withContext Result.success(it) }

        Result.success(cl.elboomlicanray.tvlauncher.domain.model.DEFAULT_OFFICIAL_ATTRACTIONS)
    }

    private fun parseTouristGuideJson(jsonString: String): List<DynamicTouristAttraction> {
        val root = JSONObject(jsonString)
        val array = root.optJSONArray("data") ?: return emptyList()
        val list = mutableListOf<DynamicTouristAttraction>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val tagsList = mutableListOf<String>()
            val tagArr = obj.optJSONArray("tags")
            if (tagArr != null) {
                for (j in 0 until tagArr.length()) {
                    val t = tagArr.optString(j, "")
                    if (t.isNotBlank()) tagsList.add(t)
                }
            }

            val galleryList = mutableListOf<String>()
            val galArr = obj.optJSONArray("gallery")
            if (galArr != null) {
                for (j in 0 until galArr.length()) {
                    val g = galArr.optString(j, "")
                    if (g.isNotBlank()) galleryList.add(g)
                }
            }

            val rec = obj.optBoolean("recommended_by_el_boom", false) || obj.optInt("recommended_by_el_boom", 0) > 0
            val video = obj.optString("youtube_url").ifBlank { obj.optString("video_url", "") }
            val ratingStr = when {
                obj.has("rating") -> obj.optString("rating")
                obj.has("score") -> obj.optString("score")
                obj.optString("name").contains("Licán Ray", ignoreCase = true) -> "4.7"
                rec -> "4.9"
                else -> "4.8"
            }

            val mainImg = listOf(
                "main_image_url",
                "image_url",
                "image",
                "imageUrl",
                "foto",
                "photo",
                "cover",
                "thumbnail",
                "url_imagen",
                "img"
            ).firstNotNullOfOrNull { key ->
                obj.optString(key).takeIf { it.isNotBlank() }
            } ?: ""

            val descLong = listOf(
                "description_long",
                "long_description",
                "descripcion_larga",
                "description",
                "descripcion",
                "details",
                "detalles",
                "info",
                "body"
            ).firstNotNullOfOrNull { key ->
                obj.optString(key).takeIf { it.isNotBlank() }
            } ?: ""

            val descShort = listOf(
                "description_short",
                "short_description",
                "descripcion_corta",
                "bajada",
                "resumen",
                "summary"
            ).firstNotNullOfOrNull { key ->
                obj.optString(key).takeIf { it.isNotBlank() }
            } ?: ""

            list.add(
                DynamicTouristAttraction(
                    id = obj.optString("id", "${i + 1}"),
                    name = obj.optString("name", "Atractivo"),
                    category = obj.optString("category", "ACTIVIDADES").uppercase(),
                    subcategory = obj.optString("subcategory", ""),
                    distanceKm = obj.optString("distance_km", ""),
                    drivingTime = obj.optString("driving_time", ""),
                    descriptionShort = descShort,
                    descriptionLong = descLong,
                    googleMapsUrl = obj.optString("google_maps_url", ""),
                    phone = obj.optString("phone", ""),
                    price = obj.optString("price", ""),
                    hours = obj.optString("hours", ""),
                    season = obj.optString("season", ""),
                    difficulty = obj.optString("difficulty", ""),
                    recommendedByElBoom = rec,
                    tags = tagsList,
                    mainImageUrl = mainImg,
                    gallery = galleryList,
                    youtubeUrl = video,
                    videoUrl = video,
                    rating = ratingStr
                )
            )
        }
        return list
    }

    // =============================================================================================
    // CMS DINÁMICO 3: NORMAS, REGLAS, HORARIOS Y RECREACIÓN (PROPERTY)
    // =============================================================================================
    suspend fun fetchDynamicProperty(allowNetwork: Boolean = true): Result<DynamicPropertyInfo> = withContext(Dispatchers.IO) {
        val cachedData = preferencesHelper.getCachedPropertyJson()?.let { runCatching { parsePropertyJson(it) }.getOrNull() }
        val cachedEtag = preferencesHelper.getHttpHeader("etag_property")
        val cachedLastMod = preferencesHelper.getHttpHeader("lastmod_property")

        if (allowNetwork) {
            try {
                val reqBuilder = Request.Builder()
                    .url(PROPERTY_URL)
                    .get()
                    .header("Accept", "application/json")
                if (cachedData != null && !cachedEtag.isNullOrBlank()) reqBuilder.header("If-None-Match", cachedEtag)
                if (cachedData != null && !cachedLastMod.isNullOrBlank()) reqBuilder.header("If-Modified-Since", cachedLastMod)

                okHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                    val responseCode = response.code
                    if (responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
                        Log.d(TAG, "Property HTTP 304 (Not Modified): Reutilizando normas y horarios desde caché de disco.")
                        cachedData?.let { return@withContext Result.success(it) }
                    } else if (responseCode == 200) {
                        val etag = response.header("ETag")
                        val lastMod = response.header("Last-Modified")
                        val responseText = response.body?.string().orEmpty()
                        require(JSONObject(responseText).optJSONObject("property") != null) { "Respuesta property inválida" }
                        val property = parsePropertyJson(responseText)
                        val cacheWritten = preferencesHelper.setCachedPropertyJson(responseText)
                        preferencesHelper.setHttpHeader("etag_property", if (cacheWritten) etag else null)
                        preferencesHelper.setHttpHeader("lastmod_property", if (cacheWritten) lastMod else null)
                        return@withContext Result.success(property)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Fallo al consultar property en vivo, revisando cache: ${e.message}")
            }
        }

        cachedData?.let { return@withContext Result.success(it) }

        Result.success(DynamicPropertyInfo())
    }

    private fun parsePropertyJson(jsonString: String): DynamicPropertyInfo {
        val root = JSONObject(jsonString)
        val prop = root.getJSONObject("property")

        val schedules = prop.optJSONObject("schedules")
        val checkIn = schedules?.optString("checkIn", "15:00 a 22:00 hrs") ?: "15:00 a 22:00 hrs"
        val checkOut = schedules?.optString("checkOut", "09:00 a 11:00 hrs") ?: "09:00 a 11:00 hrs"
        val quietHours = schedules?.optString("quietHours", "23:00 a 11:00 hrs (estrictamente prohibida música alta)")
            ?: "23:00 a 11:00 hrs (estrictamente prohibida música alta)"

        val tinajasSec = prop.optJSONObject("tinajasSection")
        val tinajasTitle = tinajasSec?.optString("title", "Tinajas de Agua Caliente a Leña") ?: "Tinajas de Agua Caliente a Leña"
        val tinajasNotice = tinajasSec?.optString("noticeText", "Llenar y calentar una tinaja toma 7 horas de fuego continuo para asegurar la temperatura perfecta.")
            ?: "Llenar y calentar una tinaja toma 7 horas de fuego continuo para asegurar la temperatura perfecta."

        val tinajaOptsList = mutableListOf<DynamicTinajaOption>()
        val tinajaOptsArr = prop.optJSONArray("tinajaOptions")
        if (tinajaOptsArr != null) {
            for (i in 0 until tinajaOptsArr.length()) {
                val to = tinajaOptsArr.optJSONObject(i) ?: continue
                tinajaOptsList.add(
                    DynamicTinajaOption(
                        id = to.optString("id", ""),
                        name = to.optString("name", "Tinaja"),
                        capacity = to.optInt("capacity", 4),
                        photoUrl = to.optString("photoUrl", ""),
                        priceClp = to.optLong("priceCLP", 35000L),
                        description = to.optString("description", ""),
                        durationHours = to.optInt("durationHours", 3)
                    )
                )
            }
        }

        val recreation = prop.optJSONObject("recreation")
        val indoor = recreation?.optString("indoorGames", "Mesa de Pool reglamentaria, Máquina Arcade multijuegos retro ($100), Mesa de Ping Pong profesional y Taca-Taca.")
            ?: "Mesa de Pool reglamentaria, Máquina Arcade multijuegos retro ($100), Mesa de Ping Pong profesional y Taca-Taca."
        val kayaks = recreation?.optString("kayaks", "Disponibles en los meses de Enero y Febrero en Playa Ensenada.")
            ?: "Disponibles en los meses de Enero y Febrero en Playa Ensenada."
        val outdoor = recreation?.optString("outdoorPark", "Columpios, Sube y baja, Cama elástica protegida perimetralmente y Casa de juegos de madera.")
            ?: "Columpios, Sube y baja, Cama elástica protegida perimetralmente y Casa de juegos de madera."

        val pet = prop.optJSONObject("petPolicy")
        val petFee = pet?.optLong("feePerNightCLP", 4000L) ?: 4000L
        val petMax = pet?.optInt("maxPets", 1) ?: 1
        val petAllowed = pet?.optString("allowedTypes", "Razas dóciles pequeñas a medianas") ?: "Razas dóciles pequeñas a medianas"
        val petReq = pet?.optString("requirement", "Enviar fotografía de la mascota por WhatsApp antes de la llegada para autorización previa.")
            ?: "Enviar fotografía de la mascota por WhatsApp antes de la llegada para autorización previa."

        val connectivity = prop.optJSONObject("connectivity")
        val wifiNet = connectivity?.optString("wifiNetwork", "El Boom Starlink") ?: "El Boom Starlink"
        val wifiPass = connectivity?.optString("wifiPassword", "licanray_paraiso") ?: "licanray_paraiso"

        val faqsList = mutableListOf<DynamicFaq>()
        val faqsArr = prop.optJSONArray("faqs")
        if (faqsArr != null) {
            for (i in 0 until faqsArr.length()) {
                val f = faqsArr.optJSONObject(i) ?: continue
                faqsList.add(
                    DynamicFaq(
                        question = f.optString("question", ""),
                        answer = f.optString("answer", "")
                    )
                )
            }
        }

        val heroObj = prop.optJSONObject("hero")
        val heroBg = heroObj?.optString("bgImage", "https://i.postimg.cc/KvkXjb86/1.jpg") ?: "https://i.postimg.cc/KvkXjb86/1.jpg"
        val waUrl = prop.optString("whatsappUrl", "https://wa.me/56972694597")

        return DynamicPropertyInfo(
            checkIn = checkIn,
            checkOut = checkOut,
            quietHours = quietHours,
            tinajasTitle = tinajasTitle,
            tinajasNotice = tinajasNotice,
            tinajaOptions = tinajaOptsList,
            indoorGames = indoor,
            kayaks = kayaks,
            outdoorPark = outdoor,
            petFeePerNight = petFee,
            petMaxAllowed = petMax,
            petAllowedTypes = petAllowed,
            petRequirement = petReq,
            wifiNetwork = wifiNet,
            wifiPassword = wifiPass,
            hostWhatsapp = prop.optString("phoneRaw", "+56972694597"),
            whatsappUrl = waUrl,
            heroBgImage = heroBg,
            faqs = faqsList
        )
    }

    /**
     * Envía la ficha resumida del atractivo turístico al WhatsApp del huésped que se encuentra
     * actualmente alojado en esta unidad física (considerando las 11:00 hrs de check-out).
     */
    suspend fun sendAttractionToGuestWhatsApp(
        attractionName: String,
        category: String,
        hours: String,
        price: String,
        drivingTime: String,
        googleMapsUrl: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (preferencesHelper.isStandaloneModeEnabled() ||
            !preferencesHelper.isUnitConfigured() ||
            !persistentCookieJar.hasValidSessionCookie()
        ) {
            return@withContext Result.failure(Exception("Vincula el televisor con QR para enviar información al WhatsApp del huésped."))
        }
        val unit = preferencesHelper.getConfiguredUnitOrNull()
            ?: return@withContext Result.failure(Exception("No hay cabaña vinculada a este televisor."))
        val baseUrl = preferencesHelper.getApiBaseUrl()
        val endpoint = if (baseUrl.endsWith("/hotel-tv")) {
            baseUrl.replace("/hotel-tv", "/hotel-tv/send-attraction")
        } else {
            "https://elboom.cl/api/hotel-tv/send-attraction"
        }

        try {
            val jsonBody = JSONObject().apply {
                put("unitId", unit.id)
                put("attractionName", attractionName)
                put("category", category)
                put("hours", hours)
                put("price", price)
                put("drivingTime", drivingTime)
                put("googleMapsUrl", googleMapsUrl)
            }

            val request = Request.Builder()
                .url(endpoint)
                .post(jsonBody.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("User-Agent", "ElBoom-SmartTV/${BuildConfig.VERSION_NAME}")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                val statusCode = response.code
                if (statusCode == 401) {
                    persistentCookieJar.clearHotelTvCookies()
                    preferencesHelper.clearCabinConfiguration()
                    return@withContext Result.failure(AuthTokenException("Sesión revocada o expirada (HTTP 401)."))
                }

                val responseText = response.body?.string().orEmpty()
                if (responseText.isNotBlank()) {
                    val contentType = response.header("Content-Type") ?: ""
                    val isJson = contentType.contains("application/json") || responseText.trim().startsWith("{")

                    if (isJson) {
                        val json = JSONObject(responseText)
                        if (json.optBoolean("success", false)) {
                            val guestName = json.optString("guestFirstName", "")
                            val msg = json.optString("message", "Información enviada exitosamente a tu WhatsApp")
                            val resultMsg = if (guestName.isNotBlank()) "¡Listo $guestName! Te enviamos los detalles a tu WhatsApp" else msg
                            Result.success(resultMsg)
                        } else {
                            val err = json.optString("error", "No se pudo enviar el mensaje")
                            Result.failure(Exception(err))
                        }
                    } else {
                        if (statusCode == 404) {
                            Result.failure(Exception("Servicio temporalmente no disponible (404). El servidor se está actualizando."))
                        } else {
                            Result.failure(Exception("Respuesta inesperada del servidor ($statusCode). Intenta de nuevo."))
                        }
                    }
                } else {
                    Result.failure(Exception("Error en servidor ($statusCode)"))
                }
            }
        } catch (e: IOException) {
            Log.e(TAG, "Sin conexión al enviar atractivo a WhatsApp: ${e.message}")
            Result.failure(NetworkOfflineException("Sin conexión a internet al enviar mensaje"))
        } catch (e: Exception) {
            Log.e(TAG, "Error enviando atractivo a WhatsApp: ${e.message}", e)
            if (e is AuthTokenException) {
                Result.failure(e)
            } else {
                Result.failure(Exception(e.message ?: "Error de conexión con el servidor"))
            }
        }
    }
}
