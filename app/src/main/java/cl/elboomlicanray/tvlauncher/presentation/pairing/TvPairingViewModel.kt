package cl.elboomlicanray.tvlauncher.presentation.pairing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cl.elboomlicanray.tvlauncher.data.helper.HotelPreferencesHelper
import cl.elboomlicanray.tvlauncher.data.repository.TvPairingRepository
import cl.elboomlicanray.tvlauncher.data.security.TvDeviceSecurityManager
import cl.elboomlicanray.tvlauncher.domain.model.NetworkOfflineException
import cl.elboomlicanray.tvlauncher.domain.model.OFFICIAL_ACCOMMODATION_UNITS
import cl.elboomlicanray.tvlauncher.domain.model.TvPairingUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TvPairingViewModel @Inject constructor(
    private val pairingRepository: TvPairingRepository,
    private val preferencesHelper: HotelPreferencesHelper,
    private val securityManager: TvDeviceSecurityManager
) : ViewModel() {

    private val _uiState = MutableStateFlow<TvPairingUiState>(TvPairingUiState.Loading())
    val uiState: StateFlow<TvPairingUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null
    private var countdownJob: Job? = null
    private var currentCode: String? = null

    fun startPairing() {
        stopJobs()
        _uiState.value = TvPairingUiState.Loading("Generando código de vinculación...")

        viewModelScope.launch {
            val result = pairingRepository.startPairing()
            result.onSuccess { response ->
                currentCode = response.code
                val totalSeconds = ((response.expiresAt - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)

                _uiState.value = TvPairingUiState.WaitingForApproval(
                    code = response.code,
                    approvalUrl = response.approvalUrl,
                    expiresAt = response.expiresAt,
                    secondsRemaining = totalSeconds,
                    qrDataUrl = response.qrDataUrl
                )

                startCountdown(response.expiresAt)
                startPolling(response.code)
            }.onFailure { error ->
                if (error is NetworkOfflineException) {
                    _uiState.value = TvPairingUiState.NetworkError(error.message ?: "Sin conexión a internet")
                } else {
                    _uiState.value = TvPairingUiState.ServerError(error.message ?: "Error al contactar con el servidor")
                }
            }
        }
    }

    private fun startCountdown(expiresAt: Long) {
        countdownJob?.cancel()
        countdownJob = viewModelScope.launch {
            while (isActive) {
                val remainingMs = expiresAt - System.currentTimeMillis()
                val remainingSec = (remainingMs / 1000).toInt()

                if (remainingSec <= 0) {
                    stopJobs()
                    _uiState.value = TvPairingUiState.Expired
                    break
                }

                val current = _uiState.value
                if (current is TvPairingUiState.WaitingForApproval) {
                    _uiState.value = current.copy(secondsRemaining = remainingSec)
                }

                delay(1000L)
            }
        }
    }

    private fun startPolling(code: String) {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            // Espera 2.5s antes del primer sondeo
            delay(2500L)
            while (isActive) {
                val result = pairingRepository.pollPairingStatus(code)
                result.onSuccess { response ->
                    when (response.status) {
                        "expired" -> {
                            pollingJob = null
                            countdownJob?.cancel()
                            countdownJob = null
                            startPairing()
                            return@launch
                        }
                        "approved" -> {
                            if (response.unitId != null) {
                                // Detener polling y countdown sin cancelar la corrutina que ejecuta el claim
                                pollingJob = null
                                countdownJob?.cancel()
                                countdownJob = null
                                val approvedUnitId = response.unitId
                                viewModelScope.launch {
                                    val claimResult = pairingRepository.claimPairing(code)
                                    claimResult.onSuccess { claimed ->
                                        val finalUnitId = claimed.unitId ?: approvedUnitId
                                        val unit = OFFICIAL_ACCOMMODATION_UNITS.firstOrNull { it.id == finalUnitId }
                                        val unitName = unit?.name ?: "Cabaña N°$finalUnitId"
                                        _uiState.value = TvPairingUiState.Approved(finalUnitId, unitName)
                                    }.onFailure { err ->
                                        if (err is NetworkOfflineException) {
                                            _uiState.value = TvPairingUiState.NetworkError(err.message ?: "Sin conexión al reclamar sesión")
                                        } else {
                                            _uiState.value = TvPairingUiState.ServerError(err.message ?: "Error al reclamar la sesión")
                                        }
                                    }
                                }
                                return@launch
                            }
                        }
                    }
                }.onFailure {
                    // Silently continue polling on transient network hiccup
                }

                delay(3000L) // Polling cada 3 segundos
            }
        }
    }

    fun generateNewCode() {
        startPairing()
    }

    fun resetAndStartPairing() {
        stopJobs()
        currentCode = null
        startPairing()
    }

    fun retry() {
        startPairing()
    }

    private fun stopJobs() {
        pollingJob?.cancel()
        pollingJob = null
        countdownJob?.cancel()
        countdownJob = null
    }

    override fun onCleared() {
        super.onCleared()
        stopJobs()
    }
}
