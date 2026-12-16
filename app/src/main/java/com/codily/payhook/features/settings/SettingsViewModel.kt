package com.codily.payhook.features.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codily.payhook.MerchantProfileRecord
import com.codily.payhook.data.repository.EcosystemSnapshot
import com.codily.payhook.data.repository.SharedEcosystemCoordinator
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.qr.EmptyQrGenerationRepository
import com.codily.payhook.domain.qr.EmptySharedQrRepository
import com.codily.payhook.domain.qr.QrGenerationRepository
import com.codily.payhook.domain.qr.QrSourceType
import com.codily.payhook.domain.qr.SharedQrRecord
import com.codily.payhook.domain.qr.SharedQrRepository
import com.codily.payhook.domain.qr.UpiUriBuilder
import com.codily.payhook.domain.transaction.TransactionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
    val themeMode: String = com.codily.payhook.core.designsystem.ThemeHelper.MODE_SYSTEM,
    val isOwner: Boolean = false,
    val ownerEmail: String? = null,
    val isPairedUser: Boolean = false,
    val deviceCount: Int = 1,
    val merchantPayeeName: String = "",
    val merchantUpiId: String = "",
    val merchantDefaultNote: String = "",
    val retentionDays: Int = 30,
) {
    val hasMerchantProfile: Boolean
        get() = merchantPayeeName.isNotBlank() && merchantUpiId.isNotBlank()
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val coordinator: SharedEcosystemCoordinator,
    private val transactionRepository: TransactionRepository,
    private val preferencesRepository: PreferencesRepository,
    private val qrRepository: QrGenerationRepository,
    private val sharedQrRepository: SharedQrRepository,
) : ViewModel() {

    constructor(
        coordinator: SharedEcosystemCoordinator,
        transactionRepository: TransactionRepository,
        preferencesRepository: PreferencesRepository,
    ) : this(
        coordinator = coordinator,
        transactionRepository = transactionRepository,
        preferencesRepository = preferencesRepository,
        qrRepository = EmptyQrGenerationRepository,
        sharedQrRepository = EmptySharedQrRepository,
    )

    constructor(
        coordinator: SharedEcosystemCoordinator,
        transactionRepository: TransactionRepository,
        preferencesRepository: PreferencesRepository,
        qrRepository: QrGenerationRepository,
    ) : this(
        coordinator = coordinator,
        transactionRepository = transactionRepository,
        preferencesRepository = preferencesRepository,
        qrRepository = qrRepository,
        sharedQrRepository = EmptySharedQrRepository,
    )

    init {
        viewModelScope.launch {
            qrRepository.loadMerchantProfile()
        }
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        coordinator.snapshot,
        qrRepository.merchantProfile,
    ) { snap, profile ->
        buildUiState(snap, profile)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = buildUiState(coordinator.snapshot.value, qrRepository.merchantProfile.value),
    )

    private fun buildUiState(
        snap: EcosystemSnapshot,
        profile: MerchantProfileRecord?,
    ): SettingsUiState {
        return SettingsUiState(
            isLocalLoaded = snap.isLocalLoaded,
            canListen = snap.capabilities.canListen,
            notifGranted = snap.permissions.notifGranted,
            smsGranted = snap.permissions.smsGranted,
            batteryIgnored = snap.permissions.batteryIgnored,
            isListenerEnabled = snap.capabilities.canListen &&
                snap.permissions.notifGranted &&
                !snap.isListenerPaused,
            smsAntiSpoof = preferencesRepository.isSmsAntiSpoofEnabled(),
            bankSmsEnabled = preferencesRepository.isBankSmsEnabled(),
            paymentAlertsEnabled = preferencesRepository.isPaymentAlertsEnabled(),
            soundboxEnabled = preferencesRepository.isSoundboxEnabled(),
            biometricLock = preferencesRepository.isBiometricLockEnabled(),
            themeMode = preferencesRepository.getThemeMode(),
            isOwner = snap.isOwner,
            ownerEmail = snap.ownerEmail,
            isPairedUser = snap.isPairedUser,
            deviceCount = snap.deviceCount,
            merchantPayeeName = profile?.payeeName.orEmpty(),
            merchantUpiId = profile?.upiId.orEmpty(),
            merchantDefaultNote = profile?.defaultNote.orEmpty(),
            retentionDays = preferencesRepository.getRetentionDays(),
        )
    }

    fun refresh() {
        coordinator.refreshAll()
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

    fun setRetentionDays(days: Int) {
        preferencesRepository.setRetentionDays(days)
    }

    fun saveMerchantProfile(
        upiId: String,
        payeeName: String,
        defaultNote: String?,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        val cleanedInput = UpiUriBuilder.sanitizeInput(upiId)
        val parsed = if (cleanedInput.startsWith("upi://pay", ignoreCase = true)) {
            UpiUriBuilder.parseUpiUri(cleanedInput)
                ?: run {
                    onResult(Result.failure(IllegalArgumentException("Invalid UPI link. Expected upi://pay?pa=...")))
                    return
                }
        } else {
            null
        }
        val finalVpa = parsed?.upiId ?: cleanedInput
        val finalName = UpiUriBuilder.sanitizeInput(payeeName).ifEmpty { parsed?.payeeName.orEmpty() }
        val finalNote = UpiUriBuilder.sanitizeInput(defaultNote).ifEmpty { parsed?.note.orEmpty() }
            .takeIf { it.isNotEmpty() }

        val errors = UpiUriBuilder.validateMerchantProfile(finalVpa, finalName, finalNote)
        val firstError = errors.upiIdError ?: errors.payeeNameError ?: errors.noteError
        if (firstError != null) {
            onResult(Result.failure(IllegalArgumentException(firstError)))
            return
        }
        viewModelScope.launch {
            runCatching {
                val saved = qrRepository.saveMerchantProfile(
                    upiId = finalVpa,
                    payeeName = finalName,
                    defaultNote = finalNote,
                    baseUpiUri = parsed?.rawUri,
                )
                val snap = coordinator.snapshot.value
                val ownerUid = snap.ownerUid
                if (snap.isOwner && !snap.isPairedUser && !ownerUid.isNullOrBlank()) {
                    val built = UpiUriBuilder.validateAndBuild(
                        rawUpiId = saved.upiId,
                        rawPayeeName = saved.payeeName,
                        rawAmount = parsed?.formattedAmount,
                        rawNote = saved.defaultNote,
                        baseUpiUri = saved.baseUpiUri,
                    )
                    if (built.isValid && built.uri != null && built.request != null) {
                        sharedQrRepository.publishSharedQr(
                            SharedQrRecord(
                                ownerUid = ownerUid,
                                upiId = built.request.upiId,
                                payeeName = built.request.payeeName,
                                upiUri = built.uri,
                                baseUpiUri = built.request.baseUpiUri,
                                note = built.request.note,
                                amountMinor = built.request.amountMinor,
                                sourceType = if (parsed != null) QrSourceType.UPLOADED else QrSourceType.GENERATED,
                                isSignedQr = built.request.isSignedQr,
                                updatedByDeviceId = snap.myDeviceId,
                                updatedByDeviceName = snap.myDeviceName,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                }
            }.onSuccess {
                onResult(Result.success(Unit))
            }.onFailure { err ->
                onResult(Result.failure(err))
            }
        }
    }
}
