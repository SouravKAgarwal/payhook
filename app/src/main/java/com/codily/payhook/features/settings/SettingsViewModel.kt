package com.codily.payhook.features.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.model.EcosystemSnapshot
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val isLocalLoaded: Boolean = false,
    val canListen: Boolean = true,
    val notifGranted: Boolean = false,
    val smsGranted: Boolean = false,
    val batteryIgnored: Boolean = false,
    val isListenerEnabled: Boolean = false,
    val smsAntiSpoof: Boolean = true,
    val bankSmsEnabled: Boolean = true,
    val paymentAlertsEnabled: Boolean = true,
    val soundboxEnabled: Boolean = false,
    val biometricLock: Boolean = false,
    val themeMode: String = ThemeHelper.MODE_SYSTEM,
    val isOwner: Boolean = false,
    val ownerEmail: String? = null,
    val isPairedUser: Boolean = false,
    val isViewer: Boolean = false,
    val deviceCount: Int = 1,
    val appVersionLabel: String = "",
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val coordinator: EcosystemCoordinator,
    private val transactionRepository: TransactionRepository,
    private val preferencesRepository: PreferencesRepository,
) : ViewModel() {

    private val cachedVersionLabel: String by lazy { resolveVersionLabel() }

    val uiState: StateFlow<SettingsUiState> = combine(
        coordinator.snapshot,
        preferencesRepository.preferencesChangedFlow.onStart { emit(Unit) },
    ) { snap, _ ->
        buildUiState(snap)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = buildUiState(coordinator.snapshot.value),
    )

    private fun buildUiState(snap: EcosystemSnapshot): SettingsUiState {
        return SettingsUiState(
            isLocalLoaded = snap.isLocalLoaded,
            canListen = snap.capabilities.canListen,
            notifGranted = snap.permissions.notifGranted,
            smsGranted = snap.permissions.smsGranted,
            batteryIgnored = snap.permissions.batteryIgnored,
            isListenerEnabled = !preferencesRepository.isListenerPaused(),
            smsAntiSpoof = preferencesRepository.isSmsAntiSpoofEnabled(),
            bankSmsEnabled = preferencesRepository.isBankSmsEnabled(),
            paymentAlertsEnabled = preferencesRepository.isPaymentAlertsEnabled(),
            soundboxEnabled = preferencesRepository.isSoundboxEnabled(),
            biometricLock = preferencesRepository.isBiometricLockEnabled(),
            themeMode = ThemeHelper.normalizeMode(preferencesRepository.getThemeMode()),
            isOwner = snap.isOwner,
            ownerEmail = snap.ownerEmail,
            isPairedUser = snap.isPairedUser,
            isViewer = snap.isViewer,
            deviceCount = snap.deviceCount,
            appVersionLabel = cachedVersionLabel,
        )
    }

    private fun resolveVersionLabel(): String {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.versionName.orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    fun clearLocalLogs(onCleared: () -> Unit = {}) {
        viewModelScope.launch {
            transactionRepository.clearAll()
            coordinator.reloadLocalAndConfig()
            onCleared()
        }
    }

    fun setSmsAntiSpoofEnabled(enabled: Boolean) {
        preferencesRepository.setSmsAntiSpoofEnabled(enabled)
    }

    fun setBankSmsEnabled(enabled: Boolean) {
        preferencesRepository.setBankSmsEnabled(enabled)
    }

    fun setPaymentAlertsEnabled(enabled: Boolean) {
        preferencesRepository.setPaymentAlertsEnabled(enabled)
    }

    fun setSoundboxEnabled(enabled: Boolean) {
        preferencesRepository.setSoundboxEnabled(enabled)
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        preferencesRepository.setBiometricLockEnabled(enabled)
    }

    fun setThemeMode(mode: String) {
        preferencesRepository.setThemeMode(mode)
    }

    fun setListenerPaused(paused: Boolean) {
        preferencesRepository.setListenerPaused(paused)
    }
}
