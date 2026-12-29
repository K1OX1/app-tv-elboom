package cl.elboomlicanray.tvlauncher.presentation.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cl.elboomlicanray.tvlauncher.data.helper.AppLauncherHelper
import cl.elboomlicanray.tvlauncher.data.helper.HotelPreferencesHelper
import cl.elboomlicanray.tvlauncher.data.repository.AppRepository
import cl.elboomlicanray.tvlauncher.data.repository.HotelTvRepository
import cl.elboomlicanray.tvlauncher.domain.model.AppItem
import cl.elboomlicanray.tvlauncher.domain.model.AuthTokenException
import cl.elboomlicanray.tvlauncher.domain.model.ConnectionStatusInfo
import cl.elboomlicanray.tvlauncher.domain.model.NetworkOfflineException
import cl.elboomlicanray.tvlauncher.domain.model.QuickServiceItem
import cl.elboomlicanray.tvlauncher.domain.model.ScreenStayState
import cl.elboomlicanray.tvlauncher.domain.model.ServiceActionType
import cl.elboomlicanray.tvlauncher.domain.model.TvConnectionState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import android.content.Context
import cl.elboomlicanray.tvlauncher.data.helper.NetworkMonitor
import cl.elboomlicanray.tvlauncher.data.helper.SmartDnsManager
import cl.elboomlicanray.tvlauncher.data.security.PersistentCookieJar
import cl.elboomlicanray.tvlauncher.data.security.TvDeviceSecurityManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appRepository: AppRepository,
    private val appLauncherHelper: AppLauncherHelper,
    private val preferencesHelper: HotelPreferencesHelper,
    private val hotelTvRepository: HotelTvRepository,
    private val smartDnsManager: SmartDnsManager,
    private val securityManager: TvDeviceSecurityManager,
    private val persistentCookieJar: PersistentCookieJar
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _allInstalledApps = MutableStateFlow<List<AppItem>>(emptyList())
    val allInstalledApps: StateFlow<List<AppItem>> = _allInstalledApps.asStateFlow()

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    private fun getLocaleForLanguage(langCode: String): Locale {
        return when (langCode.uppercase()) {
            "EN" -> Locale.US
            "PT" -> Locale("pt", "BR")
            "FR" -> Locale.FRANCE
            "DE" -> Locale.GERMANY
            else -> Locale("es", "CL")
        }
    }

    private fun getDateFormatForLanguage(langCode: String): SimpleDateFormat {
        val pattern = when (langCode.uppercase()) {
            "EN" -> "EEEE, MMMM d"
            "DE" -> "EEEE, d. MMMM"
            else -> "EEEE, d 'de' MMMM"
        }
        return SimpleDateFormat(pattern, getLocaleForLanguage(langCode))
    }

    private var screensaverJob: Job? = null
    private var refreshJob: Job? = null
    private var reconnectRetryJob: Job? = null
    private val SCREENSAVER_TIMEOUT_MS = 180_000L // 3 minutos de inactividad

    @Volatile
    private var wakeGraceUntilMs: Long = System.currentTimeMillis() + 18_000L

    @Volatile
    private var consecutiveSyncFailures: Int = 0

    private fun resolveSessionMode(): cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode {
        return HotelPreferencesHelper.resolveTvSessionMode(
            isUnitConfigured = preferencesHelper.isUnitConfigured(),
            hasValidCookie = persistentCookieJar.hasValidSessionCookie(),
            isStandaloneMode = preferencesHelper.isStandaloneModeEnabled()
        )
    }

    private fun hasValidLocalSession(): Boolean {
        return resolveSessionMode() == cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.PAIRED
    }

    private fun canEnterLauncher(): Boolean {
        return resolveSessionMode() != cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.UNPAIRED
    }

    init {
        appLauncherHelper.onBeforeAppLaunch = {
            MainActivityEvents.triggerReleaseDecoders()
        }
        loadInitialData()
        startClockUpdates()
        startPeriodicSync()
        scheduleKeyHourTransitions()
        resetScreensaverTimer()
    }

    private fun loadInitialData() {
        val mode = resolveSessionMode()
        val configuredUnit = if (mode == cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.PAIRED) {
            preferencesHelper.getConfiguredUnitOrNull() ?: cl.elboomlicanray.tvlauncher.domain.model.UNLINKED_BRAND_UNIT
        } else {
            cl.elboomlicanray.tvlauncher.domain.model.UNLINKED_BRAND_UNIT
        }
        val initialNetwork = NetworkMonitor.readCurrentStatus(context)
        val savedLang = preferencesHelper.getSelectedLanguage()
        val now = Date()
        val dateFmt = getDateFormatForLanguage(savedLang)

        val isDnsActive = smartDnsManager.isEnabled()
        val dnsIp = smartDnsManager.getTargetDnsIp()

        _uiState.update {
            it.copy(
                sessionMode = mode,
                configuredUnit = configuredUnit,
                selectedLanguage = savedLang,
                networkStatus = initialNetwork,
                currentTimeString = timeFormat.format(now),
                currentDateString = dateFmt.format(now).replaceFirstChar { c -> c.uppercase() },
                isSmartDnsEnabled = isDnsActive,
                smartDnsIp = dnsIp
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            val selectedPkgs = preferencesHelper.getSelectedAppPackages()
            val installed = appLauncherHelper.getInstalledTvApps(selectedPkgs)
            val customOrder = preferencesHelper.getCustomAppOrder()
            val orderedInstalled = applyCustomAppOrder(installed, customOrder)
            _allInstalledApps.value = orderedInstalled

            val appsToShow = if (selectedPkgs.isNotEmpty()) {
                val filtered = orderedInstalled.filter { selectedPkgs.contains(it.packageName) }
                if (filtered.isNotEmpty()) filtered else orderedInstalled
            } else {
                orderedInstalled
            }

            _uiState.update { it.copy(streamingApps = appsToShow) }
        }


        viewModelScope.launch {
            appRepository.getCabinServices().collect { services ->
                _uiState.update { it.copy(cabinServices = services) }
            }
        }

        viewModelScope.launch {
            MainActivityEvents.dismissScreensaverEvents.collect {
                dismissScreensaver()
            }
        }

        viewModelScope.launch {
            NetworkMonitor.observeNetwork(context).collect { netStatus ->
                val prevNet = _uiState.value.networkStatus
                val wasOffline = !prevNet.isConnected || _uiState.value.connectionStatus.state == TvConnectionState.NO_INTERNET
                val becameValidated = netStatus.hasValidatedInternet && !prevNet.hasValidatedInternet
                _uiState.update { it.copy(networkStatus = netStatus) }
                if (netStatus.isConnected && (wasOffline || becameValidated || consecutiveSyncFailures > 0) && !_uiState.value.isPairingScreenVisible && canEnterLauncher()) {
                    consecutiveSyncFailures = 0
                    hotelTvRepository.evictStaleConnections()
                    refreshHotelAndWeatherData(periodic = false)
                } else if (!netStatus.isConnected) {
                    reconnectRetryJob?.cancel()
                    if (_uiState.value.connectionStatus.state != TvConnectionState.AUTH_ERROR && !_uiState.value.isPairingScreenVisible) {
                        _uiState.update {
                            it.copy(
                                connectionStatus = it.connectionStatus.copy(
                                    state = TvConnectionState.NO_INTERNET,
                                    message = "Sin Internet",
                                    detail = "Sin conexión de red · Trabajando con caché local"
                                )
                            )
                        }
                    }
                }
            }
        }

        viewModelScope.launch {
            cl.elboomlicanray.tvlauncher.data.helper.TvInputSourceHelper.observeConnectedInputs(context).collect { inputs ->
                _uiState.update { it.copy(connectedInputs = inputs) }
            }
        }

        viewModelScope.launch {
            cl.elboomlicanray.tvlauncher.data.helper.RemoteBatteryMonitor.observeRemoteBattery(context).collect { battery ->
                _uiState.update { it.copy(remoteBattery = battery) }
            }
        }

        if (mode == cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.UNPAIRED) {
            _uiState.update {
                it.copy(
                    sessionMode = mode,
                    configuredUnit = configuredUnit,
                    currentCabinDetails = null,
                    isPairingScreenVisible = true,
                    connectionStatus = ConnectionStatusInfo(
                        state = TvConnectionState.UNCONFIGURED,
                        unitId = 0,
                        unitName = configuredUnit.name,
                        message = "Sin Vincular",
                        detail = "Escanea el código QR o entra sin vincular para usar el TV"
                    )
                )
            }
        } else {
            // Hidratación instantánea desde caché cifrada / disco local (0ms, funciona aunque la TV parta sin red)
            hydrateUiFromLocalSnapshots(configuredUnit, mode)
            refreshHotelAndWeatherData()
        }
    }

    private fun hydrateUiFromLocalSnapshots(
        unit: cl.elboomlicanray.tvlauncher.domain.model.AccommodationUnit,
        mode: cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val isPaired = mode == cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.PAIRED && unit.id > 0
            val cachedStay = if (isPaired) hotelTvRepository.loadCachedStaySnapshot() else null
            val cachedCabins = hotelTvRepository.loadCachedAccommodations()
            val cachedCabin = if (isPaired) cachedCabins?.firstOrNull { it.id == unit.id } else null
            val cachedGuide = hotelTvRepository.loadCachedTouristGuide()
            val cachedProp = hotelTvRepository.loadCachedProperty()
            val cachedWeather = hotelTvRepository.loadCachedWeather()

            _uiState.update { state ->
                val cleanGuest = if (isPaired) {
                    cachedStay?.let { sanitizeStayIfUnoccupied(it, unit.id) } ?: state.guestStay
                } else {
                    cl.elboomlicanray.tvlauncher.domain.model.GuestStayInfo(
                        isOccupied = false,
                        title = "Alojamientos El Boom",
                        guestFirstName = "Bienvenido"
                    )
                }
                state.copy(
                    sessionMode = mode,
                    configuredUnit = unit,
                    guestStay = cleanGuest,
                    allCabins = cachedCabins ?: state.allCabins,
                    currentCabinDetails = if (isPaired) (cachedCabin ?: state.currentCabinDetails) else null,
                    touristAttractions = cachedGuide ?: state.touristAttractions,
                    propertyInfo = cachedProp ?: state.propertyInfo,
                    weather = cachedWeather ?: state.weather,
                    connectionStatus = if (state.connectionStatus.state == TvConnectionState.UNCONFIGURED) {
                        ConnectionStatusInfo(
                            state = TvConnectionState.CONNECTED,
                            unitId = unit.id,
                            unitName = unit.name,
                            message = if (isPaired) "elboom.cl" else "Modo Público",
                            detail = if (isPaired) "${unit.name} · Caché local verificada" else "Televisor sin cabaña vinculada",
                            httpCode = 200,
                            lastVerifiedTimestamp = System.currentTimeMillis()
                        )
                    } else state.connectionStatus
                )
            }

            if (isPaired && cachedCabin != null && NetworkMonitor.readCurrentStatus(context).isConnected) {
                val ytUrl = cachedCabin.videoUrl.takeIf { it.isNotBlank() }
                    ?: cachedCabin.youtubeVideoId.takeIf { it.isNotBlank() }?.let { "https://www.youtube.com/watch?v=$it" }
                cl.elboomlicanray.tvlauncher.presentation.modals.stay.CabinMediaPrefetcher.prefetchCabinToDisk(
                    context = context,
                    allImages = cachedCabin.images,
                    youtubeUrl = ytUrl
                )
            }
        }
    }

    private fun sanitizeStayIfUnoccupied(
        stayInfo: cl.elboomlicanray.tvlauncher.domain.model.GuestStayInfo,
        unitId: Int
    ): cl.elboomlicanray.tvlauncher.domain.model.GuestStayInfo {
        return if (!stayInfo.isOccupied) {
            stayInfo.copy(
                orderId = "",
                guestFullName = "",
                guestFirstName = "Estimado Huésped",
                guestPhone = "",
                guestEmail = "",
                guestOriginCity = "Chile",
                specialRequests = "",
                vehiclePlate = "Estacionamiento techado Cabaña N°$unitId"
            )
        } else {
            stayInfo
        }
    }

    fun saveSelectedApps(selectedPackages: Set<String>) {
        preferencesHelper.setSelectedAppPackages(selectedPackages)
        viewModelScope.launch(Dispatchers.IO) {
            val refreshed = appLauncherHelper.getInstalledTvApps(selectedPackages)
            val ordered = applyCustomAppOrder(refreshed, preferencesHelper.getCustomAppOrder())
            _allInstalledApps.value = ordered
            val appsToShow = if (selectedPackages.isNotEmpty()) {
                ordered.filter { selectedPackages.contains(it.packageName) }
            } else {
                ordered
            }
            _uiState.update { it.copy(streamingApps = appsToShow) }
        }
    }

    fun reorderApps(newOrder: List<AppItem>) {
        val orderedPackages = newOrder.map { it.packageName }
        preferencesHelper.setCustomAppOrder(orderedPackages)
        _uiState.update { state -> state.copy(streamingApps = applyCustomAppOrder(state.streamingApps, orderedPackages)) }

        val currentAll = _allInstalledApps.value
        if (currentAll.isNotEmpty()) {
            _allInstalledApps.value = applyCustomAppOrder(currentAll, orderedPackages)
        }
    }

    private fun applyCustomAppOrder(apps: List<AppItem>, customOrder: List<String>): List<AppItem> {
        if (customOrder.isEmpty()) return apps
        val orderMap = customOrder.withIndex().associate { it.value to it.index }
        return apps.sortedWith(
            compareBy<AppItem> { orderMap[it.packageName] ?: (1000 + apps.indexOf(it)) }
        )
    }

    fun verifyConnectionAndRefresh() {
        refreshHotelAndWeatherData()
    }

    /**
     * Invocado al despertar la TV de reposo o volver al launcher (ON_RESUME).
     * Activa ventana de gracia de 18s para evitar parpadeos rojos mientras reconecta el Wi-Fi,
     * purga sockets TCP viejos y sincroniza en paralelo de forma inmediata.
     */
    fun onAppResumed() {
        wakeGraceUntilMs = System.currentTimeMillis() + 18_000L
        consecutiveSyncFailures = 0
        if (!_uiState.value.isPairingScreenVisible && canEnterLauncher()) {
            viewModelScope.launch(Dispatchers.IO) {
                hotelTvRepository.evictStaleConnections()
                refreshHotelAndWeatherData(periodic = false)
                delay(1_200L)
                if (consecutiveSyncFailures > 0) {
                    hotelTvRepository.evictStaleConnections()
                    refreshHotelAndWeatherData(periodic = false)
                }
            }
        }
    }

    private var nextCatalogRefresh = 0L
    private var nextWeatherRefresh = 0L

    fun refreshHotelAndWeatherData(periodic: Boolean = false) {
        refreshJob?.cancel()
        val mode = resolveSessionMode()
        val isPairedSession = mode == cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.PAIRED
        val unit = if (isPairedSession) {
            preferencesHelper.getConfiguredUnitOrNull() ?: cl.elboomlicanray.tvlauncher.domain.model.UNLINKED_BRAND_UNIT
        } else {
            cl.elboomlicanray.tvlauncher.domain.model.UNLINKED_BRAND_UNIT
        }

        if (mode == cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.UNPAIRED) {
            reconnectRetryJob?.cancel()
            _uiState.update {
                it.copy(
                    sessionMode = mode,
                    configuredUnit = unit,
                    currentCabinDetails = null,
                    isPairingScreenVisible = true,
                    connectionStatus = ConnectionStatusInfo(
                        state = TvConnectionState.UNCONFIGURED,
                        unitId = 0,
                        unitName = unit.name,
                        message = "Sin Vincular",
                        detail = "Escanea el código QR o entra sin vincular."
                    )
                )
            }
            return
        }

        val netStatus = NetworkMonitor.readCurrentStatus(context)
        val hasNetwork = netStatus.isConnected

        if (!hasNetwork) {
            reconnectRetryJob?.cancel()
            _uiState.update { state ->
                state.copy(
                    sessionMode = mode,
                    configuredUnit = unit,
                    networkStatus = netStatus,
                    connectionStatus = ConnectionStatusInfo(
                        state = TvConnectionState.NO_INTERNET,
                        unitId = unit.id,
                        unitName = unit.name,
                        message = "Sin Internet",
                        detail = "Trabajando sin conexión con caché local",
                        httpCode = 0,
                        lastVerifiedTimestamp = state.connectionStatus.lastVerifiedTimestamp
                    )
                )
            }
            return
        }

        refreshJob = viewModelScope.launch {
            coroutineScope {
                val now = android.os.SystemClock.elapsedRealtime()
                val shouldFetchWeather = !periodic || now >= nextWeatherRefresh
                val shouldFetchCatalog = !periodic || now >= nextCatalogRefresh

                val stayDeferred = if (isPairedSession) async { hotelTvRepository.fetchHotelStayData() } else null
                val weatherDeferred = if (shouldFetchWeather) async { hotelTvRepository.fetchLicanRayWeather(allowNetwork = hasNetwork) } else null
                val accommodationsDeferred = if (shouldFetchCatalog) async { hotelTvRepository.fetchDynamicAccommodations(allowNetwork = hasNetwork) } else null
                val guideDeferred = if (shouldFetchCatalog) async { hotelTvRepository.fetchDynamicTouristGuide(allowNetwork = hasNetwork) } else null
                val propertyDeferred = if (shouldFetchCatalog) async { hotelTvRepository.fetchDynamicProperty(allowNetwork = hasNetwork) } else null

                if (stayDeferred != null) {
                    val stayResult = stayDeferred.await()
                    stayResult.fold(
                        onSuccess = { stayInfo ->
                            consecutiveSyncFailures = 0
                            reconnectRetryJob?.cancel()
                            val activeUnit = preferencesHelper.getConfiguredUnitOrNull() ?: unit
                            val sanitizedStay = sanitizeStayIfUnoccupied(stayInfo, activeUnit.id)
                            _uiState.update {
                                it.copy(
                                    sessionMode = cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.PAIRED,
                                    configuredUnit = activeUnit,
                                    guestStay = sanitizedStay,
                                    connectionStatus = ConnectionStatusInfo(
                                        state = TvConnectionState.CONNECTED,
                                        unitId = activeUnit.id,
                                        unitName = activeUnit.name,
                                        message = "Conectado a elboom.cl",
                                        detail = "${activeUnit.name} · Sesión Segura · Sincronización en vivo",
                                        httpCode = 200,
                                        lastVerifiedTimestamp = System.currentTimeMillis()
                                    )
                                )
                            }
                        },
                        onFailure = { error ->
                            val nowMs = System.currentTimeMillis()
                            if (error is AuthTokenException) {
                                reconnectRetryJob?.cancel()
                                handleUnauthorizedSession(error.message)
                            } else {
                                consecutiveSyncFailures++
                                val inWakeGrace = nowMs < wakeGraceUntilMs
                                // Blindaje anti-parpadeo rojo al despertar TV o ante microcortes:
                                // solo mostrar NO_INTERNET tras >= 3 fallos consecutivos fuera de la ventana de gracia.
                                val nextState = if (!inWakeGrace && consecutiveSyncFailures >= 3) {
                                    TvConnectionState.NO_INTERNET
                                } else {
                                    TvConnectionState.CONNECTED
                                }
                                _uiState.update { state ->
                                    state.copy(
                                        connectionStatus = ConnectionStatusInfo(
                                            state = nextState,
                                            unitId = unit.id,
                                            unitName = unit.name,
                                            message = if (nextState == TvConnectionState.NO_INTERNET) "Reconectando..." else "elboom.cl",
                                            detail = error.message ?: "Esperando conexión con elboom.cl. Reintentando automáticamente...",
                                            httpCode = 0,
                                            lastVerifiedTimestamp = nowMs
                                        )
                                    )
                                }
                                scheduleReconnectRetry()
                            }
                        }
                    )
                }

                weatherDeferred?.await()?.onSuccess { weatherInfo ->
                    nextWeatherRefresh = now + 15 * 60_000L
                    if (!isPairedSession) consecutiveSyncFailures = 0
                    _uiState.update { state ->
                        val updatedConn = if (!isPairedSession) {
                            ConnectionStatusInfo(
                                state = TvConnectionState.CONNECTED,
                                unitId = 0,
                                unitName = unit.name,
                                message = "Modo Público · Conectado",
                                detail = "Catálogo público y clima al día (sin código de cabaña)",
                                httpCode = 200,
                                lastVerifiedTimestamp = System.currentTimeMillis()
                            )
                        } else state.connectionStatus
                        state.copy(weather = weatherInfo, connectionStatus = updatedConn)
                    }
                }

                val accommodationsResult = accommodationsDeferred?.await()
                accommodationsResult?.onSuccess { cabins ->
                    val currentCabin = if (isPairedSession && unit.id > 0) cabins.firstOrNull { it.id == unit.id } else null
                    _uiState.update {
                        it.copy(
                            allCabins = cabins,
                            currentCabinDetails = currentCabin
                        )
                    }
                    if (isPairedSession && currentCabin != null) {
                        val ytUrl = currentCabin.videoUrl.takeIf { it.isNotBlank() }
                            ?: currentCabin.youtubeVideoId.takeIf { it.isNotBlank() }?.let { "https://www.youtube.com/watch?v=$it" }
                        viewModelScope.launch(Dispatchers.IO) {
                            cl.elboomlicanray.tvlauncher.presentation.modals.stay.CabinMediaPrefetcher.prefetchCabinToDisk(
                                context = context,
                                allImages = currentCabin.images,
                                youtubeUrl = ytUrl
                            )
                        }
                    }
                }

                val guideResult = guideDeferred?.await()
                guideResult?.onSuccess { attractions ->
                    _uiState.update { it.copy(touristAttractions = attractions) }
                }

                val propertyResult = propertyDeferred?.await()
                if (accommodationsResult?.isSuccess == true && guideResult?.isSuccess == true && propertyResult?.isSuccess == true) {
                    nextCatalogRefresh = now + 30 * 60_000L
                }
                propertyResult?.onSuccess { propInfo ->
                    _uiState.update { it.copy(propertyInfo = propInfo) }
                }
            }
        }
    }

    /**
     * Sincronización periódica silenciosa y adaptativa:
     * - Franja operativa de aseo y rotación (10:45 AM a 15:15 PM): cada 45 segundos,
     *   para que cuando la camarera marque limpia la cabaña o llegue el nuevo huésped,
     *   la TV cambie de estado casi en tiempo real.
     * - Resto del día y noche: cada 3 minutos (180s) ahorrando 100% de CPU y red.
     */
    private fun startPeriodicSync() {
        viewModelScope.launch {
            while (isActive) {
                val cal = Calendar.getInstance()
                val hour = cal.get(Calendar.HOUR_OF_DAY)
                val min = cal.get(Calendar.MINUTE)
                val isTurnaround = (hour in 11..14) || (hour == 10 && min >= 45) || (hour == 15 && min <= 15)
                val intervalMs = if (isTurnaround) 20_000L else 30_000L
                delay(intervalMs)
                refreshHotelAndWeatherData(periodic = true)
            }
        }
    }

    /**
     * Transiciones matemáticas exactas en las horas clave de la operación hotelera:
     * - 11:00:00 AM (Check-out oficial: pasa inmediatamente a modo aseo/preparación)
     * - 12:00:00 PM (Rotación administrativa de medio día)
     * - 15:00:00 PM (Check-in oficial: bienvenida automática al nuevo huésped)
     * - 00:00:00 AM (Medianoche: transición de fechas y verificación de llegadas del día)
     */
    private fun scheduleKeyHourTransitions() {
        viewModelScope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                val targets = listOf(
                    Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 11); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) },
                    Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) },
                    Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 15); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) },
                    Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.DAY_OF_YEAR, 1) }
                )
                val nextTarget = targets
                    .map { if (it.timeInMillis <= now) it.apply { add(Calendar.DAY_OF_YEAR, 1) } else it }
                    .minByOrNull { it.timeInMillis }

                val waitMs = (nextTarget?.timeInMillis ?: (now + 3600_000L)) - now
                if (waitMs in 100L..86400_000L) {
                    delay(waitMs)
                    refreshHotelAndWeatherData()
                } else {
                    delay(60_000L)
                }
            }
        }
    }

    private fun startClockUpdates() {
        viewModelScope.launch {
            while (isActive) {
                val now = Date()
                val currentLang = _uiState.value.selectedLanguage
                val formattedTime = timeFormat.format(now)
                val formattedDate = getDateFormatForLanguage(currentLang).format(now).replaceFirstChar { it.uppercase() }

                if (formattedTime != _uiState.value.currentTimeString || formattedDate != _uiState.value.currentDateString) {
                    _uiState.update {
                        it.copy(currentTimeString = formattedTime, currentDateString = formattedDate)
                    }
                }
                delay(15_000L) // Ahorro de batería y CPU
            }
        }
    }

    /**
     * Monitoreo de inactividad para Salvapantallas "Lican Ray Paraíso".
     */
    fun onUserInteraction() {
        if (_uiState.value.isScreensaverActive) {
            _uiState.update { it.copy(isScreensaverActive = false) }
            MainActivityEvents.isScreensaverShowing = false
        }
        resetScreensaverTimer()
    }

    private fun resetScreensaverTimer() {
        screensaverJob?.cancel()
        screensaverJob = viewModelScope.launch {
            delay(SCREENSAVER_TIMEOUT_MS)
            if (MainActivityEvents.videoOpen) return@launch
            _uiState.update { it.copy(isScreensaverActive = true) }
            MainActivityEvents.isScreensaverShowing = true
        }
    }

    fun dismissScreensaver() {
        _uiState.update { it.copy(isScreensaverActive = false) }
        MainActivityEvents.isScreensaverShowing = false
        resetScreensaverTimer()
    }

    fun openAdminDialog() {
        _uiState.update { it.copy(isAdminDialogOpen = true) }
    }

    fun closeAdminDialog() {
        _uiState.update { it.copy(isAdminDialogOpen = false) }
    }

    fun verifyAdminPin(pin: String): Boolean {
        return preferencesHelper.verifyPin(pin)
    }

    fun isPinLockedOut(): Boolean {
        return preferencesHelper.isPinLockedOut()
    }

    fun getPinLockoutRemainingSeconds(): Int {
        return preferencesHelper.getLockoutRemainingSeconds()
    }

    fun saveConfiguredUnit(unitId: Int) {
        if (resolveSessionMode() != cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.PAIRED) {
            android.widget.Toast.makeText(
                context,
                "Para asignar cabaña debes vincular este televisor con código QR.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return
        }
        preferencesHelper.setConfiguredUnitId(unitId)
        val unit = preferencesHelper.getConfiguredUnitOrNull() ?: return
        val currentCabin = _uiState.value.allCabins.firstOrNull { it.id == unit.id }
        _uiState.update {
            it.copy(
                configuredUnit = unit,
                currentCabinDetails = currentCabin ?: it.currentCabinDetails
            )
        }
        if (currentCabin != null && NetworkMonitor.readCurrentStatus(context).isConnected) {
            val ytUrl = currentCabin.videoUrl.takeIf { it.isNotBlank() }
                ?: currentCabin.youtubeVideoId.takeIf { it.isNotBlank() }?.let { "https://www.youtube.com/watch?v=$it" }
            viewModelScope.launch(Dispatchers.IO) {
                cl.elboomlicanray.tvlauncher.presentation.modals.stay.CabinMediaPrefetcher.prefetchCabinToDisk(
                    context = context,
                    allImages = currentCabin.images,
                    youtubeUrl = ytUrl
                )
            }
        }
        refreshHotelAndWeatherData()
    }

    fun onAppClicked(app: AppItem) {
        onUserInteraction()
        appLauncherHelper.launchApp(app.packageName, app.name)
    }

    /**
     * Lanzamiento inmediato y directo de Zapping TV (Requisito imperativo del cliente).
     */
    fun launchZappingDirectly() {
        onUserInteraction()
        appLauncherHelper.launchApp("com.eltelon.zapping", "Zapping")
    }

    fun onServiceClicked(service: QuickServiceItem) {
        onUserInteraction()
        when (service.actionType) {
            ServiceActionType.SHOW_WIFI_QR -> {
                _uiState.update { it.copy(isWifiDialogVisible = true) }
            }
            ServiceActionType.SHOW_RECEPTION_CONTACT,
            ServiceActionType.SHOW_BREAKFAST_MENU,
            ServiceActionType.SHOW_TOURIST_GUIDE,
            ServiceActionType.SHOW_HOT_SPRINGS_INFO -> {
                _uiState.update { it.copy(isGuideDialogVisible = true) }
            }
            ServiceActionType.OPEN_FIREPLACE_MODE -> {
                appLauncherHelper.launchApp("com.google.android.youtube.tv", "YouTube 4K Fireplace")
            }
        }
    }

    fun dismissWifiDialog() {
        _uiState.update { it.copy(isWifiDialogVisible = false) }
    }

    fun dismissGuideDialog() {
        _uiState.update { it.copy(isGuideDialogVisible = false) }
    }

    /**
     * Activa el modo Huésped / Limpio de inmediato si el huésped llega temprano a su cabaña.
     * Guarda la confirmación en SharedPreferences para que jamás vuelva a mostrar la ficha de aseo.
     */
    private var cleaningRequest: Job? = null

    fun activateGuestModeOrMarkClean() {
        if (resolveSessionMode() != cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.PAIRED) return
        if (cleaningRequest?.isActive == true) return
        val state = _uiState.value
        val task = state.guestStay.cleaningInfo.readyToken
        if (task.isBlank() || state.configuredUnit.id <= 0) return
        cleaningRequest = viewModelScope.launch {
            val result = hotelTvRepository.markCleaningReady(state.configuredUnit.id, task)
            result.onSuccess { ok ->
                android.widget.Toast.makeText(
                    context,
                    if (ok) "Aseo confirmado" else "No se pudo confirmar el aseo",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                refreshHotelAndWeatherData()
            }.onFailure { error ->
                if (error is AuthTokenException) {
                    handleUnauthorizedSession(error.message)
                }
            }
        }
    }

    fun isUnitForceClean(): Boolean {
        if (resolveSessionMode() != cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.PAIRED) return false
        val unit = preferencesHelper.getConfiguredUnitOrNull() ?: return false
        return preferencesHelper.isUnitForceClean(unit.id)
    }

    fun toggleUnitForceClean() {
        if (resolveSessionMode() != cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.PAIRED) return
        val unit = preferencesHelper.getConfiguredUnitOrNull() ?: return
        val current = preferencesHelper.isUnitForceClean(unit.id)
        preferencesHelper.setUnitForceClean(unit.id, !current)
        refreshHotelAndWeatherData()
    }

    fun isKioskPromptDismissed(): Boolean {
        return preferencesHelper.isKioskPromptDismissed()
    }

    fun setKioskPromptDismissed(dismissed: Boolean) {
        preferencesHelper.setKioskPromptDismissed(dismissed)
    }

    fun getSelectedLanguage(): String {
        return preferencesHelper.getSelectedLanguage()
    }

    fun setSelectedLanguage(languageCode: String) {
        val code = languageCode.uppercase()
        preferencesHelper.setSelectedLanguage(code)
        val now = Date()
        val dateFmt = getDateFormatForLanguage(code)
        _uiState.update {
            it.copy(
                selectedLanguage = code,
                currentDateString = dateFmt.format(now).replaceFirstChar { c -> c.uppercase() }
            )
        }
    }

    fun toggleSmartDns(enabled: Boolean) {
        _uiState.update { it.copy(isSmartDnsEnabled = enabled) }
        smartDnsManager.setDnsEnabled(enabled) { success ->
            _uiState.update { it.copy(isSmartDnsEnabled = enabled) }
        }
    }

    fun openTvNetworkSettings() {
        smartDnsManager.openNetworkSettings(context)
    }

    fun openSystemSettings() {
        if (!appLauncherHelper.openSystemSettings(context)) {
            openTvNetworkSettings()
        }
    }

    suspend fun sendAttractionToGuestWhatsApp(
        attractionName: String,
        category: String,
        hours: String,
        price: String,
        drivingTime: String,
        googleMapsUrl: String
    ): Result<String> {
        val result = hotelTvRepository.sendAttractionToGuestWhatsApp(
            attractionName = attractionName,
            category = category,
            hours = hours,
            price = price,
            drivingTime = drivingTime,
            googleMapsUrl = googleMapsUrl
        )
        result.onFailure { error ->
            if (error is AuthTokenException) {
                handleUnauthorizedSession(error.message)
            }
        }
        return result
    }

    /**
     * Valida contra el servidor el número de cabaña y PIN/Token ingresados por el usuario.
     * Si responde 200 OK, guarda en SharedPreferences, cierra el diálogo y entra al launcher conectado.
     * Si responde 401, actualiza el estado a error y devuelve la falla.
     */
    suspend fun validateAndConnectCabin(unitId: Int, token: String): Result<Boolean> {
        val trimmedToken = token.trim()
        val validationResult = hotelTvRepository.validateCabinToken(unitId, trimmedToken)
        return validationResult.fold(
            onSuccess = { stayInfo ->
                preferencesHelper.saveCabinConfiguration(unitId, trimmedToken)
                val unit = preferencesHelper.getConfiguredUnit()
                val sanitizedStay = if (!stayInfo.isOccupied) {
                    stayInfo.copy(
                        orderId = "",
                        guestFullName = "",
                        guestFirstName = "Estimado Huésped",
                        guestPhone = "",
                        guestEmail = "",
                        guestOriginCity = "Chile",
                        specialRequests = "",
                        vehiclePlate = "Estacionamiento techado Cabaña N°${unit.id}"
                    )
                } else stayInfo

                _uiState.update {
                    it.copy(
                        configuredUnit = unit,
                        guestStay = sanitizedStay,
                        isInitialSetupDialogOpen = false,
                        connectionStatus = ConnectionStatusInfo(
                            state = TvConnectionState.CONNECTED,
                            unitId = unit.id,
                            unitName = unit.name,
                            message = "Conectado a elboom.cl",
                            detail = "Token verificado con éxito · Cabaña vinculada",
                            httpCode = 200,
                            lastVerifiedTimestamp = System.currentTimeMillis()
                        )
                    )
                }
                refreshHotelAndWeatherData()
                Result.success(true)
            },
            onFailure = { error ->
                if (error is AuthTokenException) {
                    _uiState.update {
                        it.copy(
                            connectionStatus = it.connectionStatus.copy(
                                state = TvConnectionState.AUTH_ERROR,
                                message = "PIN Incorrecto",
                                detail = error.message ?: "El PIN ingresado no coincide con el registrado en el servidor.",
                                httpCode = 401
                            )
                        )
                    }
                }
                Result.failure(error)
            }
        )
    }

    fun openInitialSetupDialog() {
        _uiState.update { it.copy(isInitialSetupDialogOpen = true) }
    }

    fun closeInitialSetupDialog() {
        // Solo permite cerrar si ya hay una configuración válida previa
        if (hasValidLocalSession() || preferencesHelper.hasConfiguredUnitAndToken()) {
            _uiState.update { it.copy(isInitialSetupDialogOpen = false) }
        }
    }

    fun openConnectionStatusDialog() {
        _uiState.update { it.copy(isConnectionStatusDialogOpen = true) }
    }

    /**
     * Invocado cuando el emparejamiento por QR es aprobado en el backend por el administrador.
     * Actualiza la cabaña configurada, oculta la pantalla de vinculación y sincroniza los datos.
     */
    fun onPairingSuccess(unitId: Int) {
        preferencesHelper.setStandaloneModeEnabled(false)
        preferencesHelper.setConfiguredUnitId(unitId)
        val unit = preferencesHelper.getConfiguredUnitOrNull()
            ?: cl.elboomlicanray.tvlauncher.domain.model.UNLINKED_BRAND_UNIT
        consecutiveSyncFailures = 0
        wakeGraceUntilMs = System.currentTimeMillis() + 15_000L
        _uiState.update {
            it.copy(
                sessionMode = cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.PAIRED,
                configuredUnit = unit,
                isPairingScreenVisible = false,
                isInitialSetupDialogOpen = false,
                connectionStatus = ConnectionStatusInfo(
                    state = TvConnectionState.CONNECTED,
                    unitId = unit.id,
                    unitName = unit.name,
                    message = "Conectado a elboom.cl",
                    detail = "Televisor emparejado por QR · Sesión Segura",
                    httpCode = 200,
                    lastVerifiedTimestamp = System.currentTimeMillis()
                )
            )
        }
        refreshHotelAndWeatherData()
    }

    /**
     * Modo Público / Sin Vincular (Zero-Leak):
     * Borra cualquier sesión o cabaña residual para impedir filtrar reservas o botones de aseo
     * de Cabaña 1 cuando el televisor entra sin código QR.
     */
    fun enterStandaloneMode() {
        reconnectRetryJob?.cancel()
        persistentCookieJar.clearHotelTvCookies()
        preferencesHelper.clearCabinConfiguration()
        preferencesHelper.setStandaloneModeEnabled(true)
        val brandUnit = cl.elboomlicanray.tvlauncher.domain.model.UNLINKED_BRAND_UNIT
        consecutiveSyncFailures = 0
        wakeGraceUntilMs = System.currentTimeMillis() + 15_000L
        _uiState.update {
            it.copy(
                sessionMode = cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.STANDALONE_PUBLIC,
                configuredUnit = brandUnit,
                currentCabinDetails = null,
                isPairingScreenVisible = false,
                isInitialSetupDialogOpen = false,
                guestStay = cl.elboomlicanray.tvlauncher.domain.model.GuestStayInfo(
                    isOccupied = false,
                    screenState = ScreenStayState.STANDBY,
                    title = "Alojamientos El Boom",
                    guestFirstName = "Bienvenido"
                ),
                connectionStatus = ConnectionStatusInfo(
                    state = TvConnectionState.CONNECTED,
                    unitId = 0,
                    unitName = brandUnit.name,
                    message = "Modo Público · Sin vincular",
                    detail = "Sin cabaña vinculada · Datos de reservas y aseo bloqueados por seguridad",
                    httpCode = 200,
                    lastVerifiedTimestamp = System.currentTimeMillis()
                )
            )
        }
        hydrateUiFromLocalSnapshots(brandUnit, cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.STANDALONE_PUBLIC)
        refreshHotelAndWeatherData()
    }

    /**
     * Programa un reintento automático únicamente si existe enlace físico de red.
     * Si el router no tiene salida validada, espacia los reintentos a 20s para no frenar la app.
     */
    private fun scheduleReconnectRetry() {
        val net = NetworkMonitor.readCurrentStatus(context)
        if (!net.isConnected) return
        if (reconnectRetryJob?.isActive == true) return
        val delayMs = when {
            !net.hasValidatedInternet -> 20_000L
            System.currentTimeMillis() < wakeGraceUntilMs -> 3_000L
            else -> 8_000L
        }
        reconnectRetryJob = viewModelScope.launch {
            delay(delayMs)
            if (!_uiState.value.isPairingScreenVisible && canEnterLauncher() && NetworkMonitor.readCurrentStatus(context).isConnected) {
                refreshHotelAndWeatherData(periodic = false)
            }
        }
    }

    /**
     * Limpia unitId, la cookie y la snapshot cifrada ÚNICAMENTE tras HTTP 401 real o desvinculación manual.
     */
    private fun handleUnauthorizedSession(reason: String?) {
        reconnectRetryJob?.cancel()
        persistentCookieJar.clearHotelTvCookies()
        preferencesHelper.clearCabinConfiguration()
        preferencesHelper.setStandaloneModeEnabled(false)
        val brandUnit = cl.elboomlicanray.tvlauncher.domain.model.UNLINKED_BRAND_UNIT
        _uiState.update {
            it.copy(
                sessionMode = cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.UNPAIRED,
                configuredUnit = brandUnit,
                currentCabinDetails = null,
                isPairingScreenVisible = true,
                guestStay = cl.elboomlicanray.tvlauncher.domain.model.GuestStayInfo(),
                connectionStatus = ConnectionStatusInfo(
                    state = TvConnectionState.AUTH_ERROR,
                    unitId = 0,
                    unitName = brandUnit.name,
                    message = "Sesión Revocada o No Autorizada",
                    detail = reason ?: "El televisor no tiene una sesión autorizada.",
                    httpCode = 401,
                    lastVerifiedTimestamp = System.currentTimeMillis()
                )
            )
        }
    }

    /**
     * Desvincula el televisor, borra la sesión cifrada y muestra inmediatamente la pantalla de emparejamiento con QR.
     */
    fun unpairAndStartPairing() {
        reconnectRetryJob?.cancel()
        persistentCookieJar.clearHotelTvCookies()
        preferencesHelper.clearCabinConfiguration()
        preferencesHelper.setStandaloneModeEnabled(false)
        val brandUnit = cl.elboomlicanray.tvlauncher.domain.model.UNLINKED_BRAND_UNIT
        _uiState.update {
            it.copy(
                sessionMode = cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode.UNPAIRED,
                configuredUnit = brandUnit,
                currentCabinDetails = null,
                isPairingScreenVisible = true,
                isAdminDialogOpen = false,
                guestStay = cl.elboomlicanray.tvlauncher.domain.model.GuestStayInfo(),
                connectionStatus = ConnectionStatusInfo(
                    state = TvConnectionState.UNCONFIGURED,
                    unitId = 0,
                    unitName = brandUnit.name,
                    message = "Sin Vincular",
                    detail = "Escanea el código QR o entra en modo público"
                )
            )
        }
    }

    fun closeConnectionStatusDialog() {
        _uiState.update { it.copy(isConnectionStatusDialogOpen = false) }
    }

    fun refreshHardwareIndicators() {
        viewModelScope.launch(Dispatchers.IO) {
            val inputs = cl.elboomlicanray.tvlauncher.data.helper.TvInputSourceHelper.getConnectedExternalInputs(context)
            val battery = cl.elboomlicanray.tvlauncher.data.helper.RemoteBatteryMonitor.readConnectedRemotes(context)
            _uiState.update { it.copy(connectedInputs = inputs, remoteBattery = battery) }
        }
    }

    fun switchToTvInput(input: cl.elboomlicanray.tvlauncher.data.helper.ConnectedTvInput): Boolean {
        onUserInteraction()
        return cl.elboomlicanray.tvlauncher.data.helper.TvInputSourceHelper.switchToInput(context, input)
    }
}
