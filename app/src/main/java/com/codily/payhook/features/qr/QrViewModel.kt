package com.codily.payhook.features.qr

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codily.payhook.MerchantProfileRecord
import com.codily.payhook.data.qr.UpiQrImageDecoder
import com.codily.payhook.data.repository.EcosystemSnapshot
import com.codily.payhook.data.repository.SharedEcosystemCoordinator
import com.codily.payhook.domain.qr.EmptySharedQrRepository
import com.codily.payhook.domain.qr.ParsedUpiUri
import com.codily.payhook.domain.qr.QrGenerationRepository
import com.codily.payhook.domain.qr.QrSourceType
import com.codily.payhook.domain.qr.QrValidationErrors
import com.codily.payhook.domain.qr.SharedQrRecord
import com.codily.payhook.domain.qr.SharedQrRepository
import com.codily.payhook.domain.qr.UpiUriBuilder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

private data class QrCombinedInputs(
    val profile: MerchantProfileRecord?,
    val loaded: Boolean,
    val amountInput: String,
    val noteInput: String,
    val localTeamAmountOverride: String?,
    val snapshot: QrEcosystemInputs,
    val sharedQr: SharedQrRecord?,
)

private data class QrEcosystemInputs(
    val isOwner: Boolean,
    val ownerUid: String?,
    val isPairedUser: Boolean,
    val deviceCount: Int,
    val myDeviceId: String,
    val myDeviceName: String,
) {
    val isPairedDevice: Boolean
        get() = isPairedUser && !isOwner
}

private data class QrSyncState(
    val isSyncing: Boolean = false,
    val lastSyncedAt: Long = 0L,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class QrViewModel private constructor(
    private val repository: QrGenerationRepository,
    private val sharedQrRepository: SharedQrRepository,
    private val coordinator: SharedEcosystemCoordinator?,
    testOwnerUid: String? = null,
) : ViewModel() {

    @Inject
    constructor(
        repository: QrGenerationRepository,
        sharedQrRepository: SharedQrRepository,
        coordinator: SharedEcosystemCoordinator,
    ) : this(
        repository = repository,
        sharedQrRepository = sharedQrRepository,
        coordinator = coordinator,
        testOwnerUid = null,
    )

    constructor(repository: QrGenerationRepository) : this(
        repository = repository,
        sharedQrRepository = EmptySharedQrRepository,
        coordinator = null,
        testOwnerUid = null,
    )

    internal constructor(
        repository: QrGenerationRepository,
        sharedQrRepository: SharedQrRepository,
        ownerUid: String? = null,
        isOwner: Boolean = ownerUid != null,
        isPairedUser: Boolean = false,
    ) : this(
        repository = repository,
        sharedQrRepository = sharedQrRepository,
        coordinator = null,
        testOwnerUid = ownerUid,
    ) {
        if (ownerUid != null || isPairedUser) {
            fallbackSnapshotFlow.value = EcosystemSnapshot(
                isLocalLoaded = true,
                isOwner = isOwner,
                ownerUid = ownerUid,
                isPairedUser = isPairedUser,
            )
        }
    }

    private val fallbackSnapshotFlow = MutableStateFlow(
        EcosystemSnapshot(
            isLocalLoaded = true,
            isOwner = testOwnerUid != null,
            ownerUid = testOwnerUid,
        ),
    )

    private val isLoadedFlow = MutableStateFlow(false)
    private val amountInputFlow = MutableStateFlow("")
    private val noteInputFlow = MutableStateFlow("")
    private val localTeamAmountOverrideFlow = MutableStateFlow<String?>(null)
    private val syncStateFlow = MutableStateFlow(QrSyncState())
    private var initializedNoteFromProfile = false
    private var lastPublishedSignature: String? = null
    private var lastRemoteSharedUri: String? = null

    private val _uiState = MutableStateFlow(QrUiState())
    val uiState: StateFlow<QrUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val loaded = repository.loadMerchantProfile()
            if (!initializedNoteFromProfile && !loaded?.defaultNote.isNullOrBlank()) {
                initializedNoteFromProfile = true
                noteInputFlow.value = loaded?.defaultNote.orEmpty()
            }
            isLoadedFlow.value = true
        }

        val snapshotSource = coordinator?.snapshot ?: fallbackSnapshotFlow
        val sharedQrFlow = snapshotSource
            .map { snap -> snap.ownerUid }
            .distinctUntilChanged()
            .flatMapLatest { ownerUid ->
                if (ownerUid.isNullOrBlank()) flowOf(null)
                else sharedQrRepository.observeSharedQr(ownerUid)
            }
        val qrSnapshotFlow = snapshotSource
            .map { snap ->
                QrEcosystemInputs(
                    isOwner = snap.isOwner,
                    ownerUid = snap.ownerUid,
                    isPairedUser = snap.isPairedUser,
                    deviceCount = snap.deviceCount,
                    myDeviceId = snap.myDeviceId,
                    myDeviceName = snap.myDeviceName,
                )
            }
            .distinctUntilChanged()

        viewModelScope.launch {
            val inputsFlow = combine(
                combine(
                    repository.merchantProfile,
                    isLoadedFlow,
                    amountInputFlow,
                    noteInputFlow,
                    localTeamAmountOverrideFlow,
                ) { profile, loaded, amountInput, noteInput, teamAmount ->
                    arrayOf(profile, loaded, amountInput, noteInput, teamAmount)
                },
                qrSnapshotFlow,
                sharedQrFlow,
            ) { localArr, snapshot, sharedQr ->
                QrCombinedInputs(
                    profile = localArr[0] as MerchantProfileRecord?,
                    loaded = localArr[1] as Boolean,
                    amountInput = localArr[2] as String,
                    noteInput = localArr[3] as String,
                    localTeamAmountOverride = localArr[4] as String?,
                    snapshot = snapshot,
                    sharedQr = sharedQr,
                )
            }.distinctUntilChanged { previous, current ->
                if (previous.snapshot.isPairedDevice || current.snapshot.isPairedDevice) {
                    previous == current
                } else {
                    previous.copy(sharedQr = null) == current.copy(sharedQr = null)
                }
            }

            inputsFlow.distinctUntilChanged().collectLatest { inputs ->
                val snap = inputs.snapshot
                if (snap.isPairedDevice) {
                    renderSharedDeviceQr(
                        sharedQr = inputs.sharedQr,
                        snap = snap,
                        localAmountOverride = inputs.localTeamAmountOverride,
                    )
                    return@collectLatest
                }

                renderOwnerOrStandaloneQr(inputs)
            }
        }
    }

    private suspend fun renderSharedDeviceQr(
        sharedQr: SharedQrRecord?,
        snap: QrEcosystemInputs,
        localAmountOverride: String?,
    ) {
        if (sharedQr == null) {
            lastRemoteSharedUri = null
            if (localTeamAmountOverrideFlow.value != null) {
                localTeamAmountOverrideFlow.value = null
            }
            _uiState.update {
                QrUiState(
                    isProfileLoaded = true,
                    isOwner = false,
                    isPairedDevice = true,
                    connectedDeviceCount = snap.deviceCount,
                    isGenerating = false,
                )
            }
            return
        }

        val effectiveOverride = if (lastRemoteSharedUri != null && lastRemoteSharedUri != sharedQr.upiUri) {
            if (localTeamAmountOverrideFlow.value != null) {
                localTeamAmountOverrideFlow.value = null
            }
            null
        } else {
            localAmountOverride
        }
        lastRemoteSharedUri = sharedQr.upiUri

        val openAmountQr = UpiUriBuilder.validateAndBuild(
            rawUpiId = sharedQr.upiId,
            rawPayeeName = sharedQr.payeeName,
            rawAmount = "",
            rawNote = sharedQr.note,
            baseUpiUri = sharedQr.baseUpiUri ?: sharedQr.upiUri,
        )
        val openAmountRequest = openAmountQr.request
        val openAmountUri = openAmountQr.uri
        if (!openAmountQr.isValid || openAmountRequest == null || openAmountUri == null) {
            _uiState.update {
                QrUiState(
                    isProfileLoaded = true,
                    isPairedDevice = true,
                    connectedDeviceCount = snap.deviceCount,
                    validationErrors = openAmountQr.errors,
                )
            }
            return
        }

        val localQr = effectiveOverride?.let { amount ->
            UpiUriBuilder.validateAndBuild(
                rawUpiId = sharedQr.upiId,
                rawPayeeName = sharedQr.payeeName,
                rawAmount = amount,
                rawNote = sharedQr.note,
                baseUpiUri = openAmountUri,
            ).takeIf { it.isValid && it.uri != null && it.request != null }
        }
        val resolvedUri = localQr?.uri ?: openAmountUri
        val resolvedFormattedAmount = localQr?.formattedAmount
        val resolvedAmountInput = localQr?.formattedAmount ?: effectiveOverride.orEmpty()
        val resolvedIsSigned = localQr?.request?.isSignedQr ?: openAmountRequest.isSignedQr

        _uiState.update {
            QrUiState(
                isProfileLoaded = true,
                upiId = sharedQr.upiId,
                payeeName = sharedQr.payeeName,
                defaultNote = sharedQr.note.orEmpty(),
                baseUpiUri = openAmountUri,
                sourceType = sharedQr.sourceType,
                isSignedQr = resolvedIsSigned,
                amountInput = resolvedAmountInput,
                noteInput = sharedQr.note.orEmpty(),
                upiUri = resolvedUri,
                formattedAmount = resolvedFormattedAmount,
                qrBitmap = it.qrBitmap?.takeIf { _ -> it.upiUri == resolvedUri },
                isGenerating = it.upiUri != resolvedUri,
                isOwner = false,
                isPairedDevice = true,
                connectedDeviceCount = snap.deviceCount,
                sharedToDevicesAt = sharedQr.updatedAt,
            )
        }

        val bitmap = repository.generateQrBitmap(resolvedUri, sizePx = 720)
        _uiState.update { current ->
            if (current.upiUri == resolvedUri && current.isPairedDevice) {
                current.copy(qrBitmap = bitmap, isGenerating = false)
            } else {
                current
            }
        }
    }

    private suspend fun renderOwnerOrStandaloneQr(inputs: QrCombinedInputs) {
        val snap = inputs.snapshot
        val profile = inputs.profile
        if (profile == null || profile.upiId.isBlank() || profile.payeeName.isBlank()) {
            _uiState.update {
                QrUiState(
                    isProfileLoaded = inputs.loaded,
                    upiId = profile?.upiId.orEmpty(),
                    payeeName = profile?.payeeName.orEmpty(),
                    defaultNote = profile?.defaultNote.orEmpty(),
                    baseUpiUri = profile?.baseUpiUri,
                    amountInput = inputs.amountInput,
                    noteInput = inputs.noteInput,
                    isOwner = snap.isOwner,
                    isPairedDevice = false,
                    connectedDeviceCount = snap.deviceCount,
                    validationErrors = QrValidationErrors(),
                )
            }
            return
        }

        val built = UpiUriBuilder.validateAndBuild(
            rawUpiId = profile.upiId,
            rawPayeeName = profile.payeeName,
            rawAmount = inputs.amountInput,
            rawNote = inputs.noteInput,
            baseUpiUri = profile.baseUpiUri,
        )

        if (!built.isValid || built.uri == null || built.request == null) {
            _uiState.update {
                it.copy(
                    isProfileLoaded = inputs.loaded,
                    upiId = profile.upiId,
                    payeeName = profile.payeeName,
                    defaultNote = profile.defaultNote.orEmpty(),
                    baseUpiUri = profile.baseUpiUri,
                    sourceType = if (profile.baseUpiUri != null) QrSourceType.UPLOADED else QrSourceType.GENERATED,
                    amountInput = inputs.amountInput,
                    noteInput = inputs.noteInput,
                    upiUri = null,
                    formattedAmount = null,
                    qrBitmap = null,
                    isGenerating = false,
                    isOwner = snap.isOwner,
                    isPairedDevice = false,
                    connectedDeviceCount = snap.deviceCount,
                    validationErrors = built.errors,
                )
            }
            return
        }

        val syncState = syncStateFlow.value
        _uiState.update {
            it.copy(
                isProfileLoaded = inputs.loaded,
                upiId = profile.upiId,
                payeeName = profile.payeeName,
                defaultNote = profile.defaultNote.orEmpty(),
                baseUpiUri = built.request.baseUpiUri,
                sourceType = built.request.sourceType,
                isSignedQr = built.request.isSignedQr,
                amountInput = inputs.amountInput,
                noteInput = inputs.noteInput,
                upiUri = built.uri,
                formattedAmount = built.formattedAmount,
                isGenerating = it.upiUri != built.uri,
                isOwner = snap.isOwner,
                isPairedDevice = false,
                connectedDeviceCount = snap.deviceCount,
                isSyncingToDevices = syncState.isSyncing,
                sharedToDevicesAt = syncState.lastSyncedAt,
                validationErrors = QrValidationErrors(),
            )
        }

        val bitmap = repository.generateQrBitmap(built.uri, sizePx = 720)
        _uiState.update { current ->
            if (current.upiUri == built.uri) {
                current.copy(qrBitmap = bitmap, isGenerating = false)
            } else {
                current
            }
        }

        val ownerUid = snap.ownerUid
        if (snap.isOwner && !snap.isPairedUser && !ownerUid.isNullOrBlank()) {
            val sharedBuild = UpiUriBuilder.validateAndBuild(
                rawUpiId = profile.upiId,
                rawPayeeName = profile.payeeName,
                rawAmount = "",
                rawNote = inputs.noteInput,
                baseUpiUri = profile.baseUpiUri,
            )
            val sharedRequest = sharedBuild.request
            val sharedUri = sharedBuild.uri
            if (!sharedBuild.isValid || sharedRequest == null || sharedUri == null) return

            val sig = "${ownerUid}|$sharedUri|${sharedRequest.sourceType.name}"
            if (sig != lastPublishedSignature) {
                // Brief debounce prevents redundant Firebase writes while merchant QR details change
                delay(300L)
                _uiState.update { it.copy(isSyncingToDevices = true) }
                syncStateFlow.value = syncStateFlow.value.copy(isSyncing = true)

                val record = SharedQrRecord(
                    ownerUid = ownerUid,
                    upiId = sharedRequest.upiId,
                    payeeName = sharedRequest.payeeName,
                    upiUri = sharedUri,
                    baseUpiUri = sharedRequest.baseUpiUri,
                    note = sharedRequest.note,
                    sourceType = sharedRequest.sourceType,
                    isSignedQr = sharedRequest.isSignedQr,
                    updatedByDeviceId = snap.myDeviceId,
                    updatedByDeviceName = snap.myDeviceName,
                    updatedAt = System.currentTimeMillis(),
                )
                val pubResult = sharedQrRepository.publishSharedQr(record)
                val nowSynced = if (pubResult.isSuccess) {
                    lastPublishedSignature = sig
                    record.updatedAt
                } else {
                    syncStateFlow.value.lastSyncedAt
                }
                syncStateFlow.value = QrSyncState(isSyncing = false, lastSyncedAt = nowSynced)
                _uiState.update { current ->
                    if (current.upiUri == built.uri) {
                        current.copy(isSyncingToDevices = false, sharedToDevicesAt = nowSynced)
                    } else {
                        current
                    }
                }
            }
        }
    }

    private fun isPairedNonOwner(): Boolean {
        val snap = (coordinator?.snapshot ?: fallbackSnapshotFlow).value
        return snap.isPairedUser && !snap.isOwner
    }

    fun onAmountInputChanged(raw: String) {
        if (isPairedNonOwner()) {
            if (localTeamAmountOverrideFlow.value == raw) return
            localTeamAmountOverrideFlow.value = raw
        } else {
            if (amountInputFlow.value == raw) return
            amountInputFlow.value = raw
        }
    }

    fun onPresetAmountClicked(amountText: String) {
        if (isPairedNonOwner()) {
            localTeamAmountOverrideFlow.value = amountText
        } else {
            amountInputFlow.value = amountText
        }
    }

    fun onNoteChanged(raw: String) {
        if (noteInputFlow.value == raw) return
        noteInputFlow.value = raw
    }

    fun resetAmount() {
        if (isPairedNonOwner()) {
            localTeamAmountOverrideFlow.value = ""
        } else {
            amountInputFlow.value = ""
        }
    }

    fun saveMerchantProfile(
        upiId: String,
        payeeName: String,
        defaultNote: String? = null,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        val cleanedInput = UpiUriBuilder.sanitizeInput(upiId)
        if (cleanedInput.startsWith("upi://pay", ignoreCase = true)) {
            val parsed = UpiUriBuilder.parseUpiUri(cleanedInput)
            if (parsed == null) {
                onResult(Result.failure(IllegalArgumentException("Invalid UPI link. Expected upi://pay?pa=...")))
                return
            }
            val effectivePayee = UpiUriBuilder.sanitizeInput(payeeName).ifEmpty {
                parsed.payeeName ?: parsed.upiId.substringBefore('@')
            }
            val effectiveNote = UpiUriBuilder.sanitizeInput(defaultNote).ifEmpty {
                parsed.note.orEmpty()
            }.takeIf { it.isNotEmpty() }
            saveParsedMerchantProfile(parsed, effectivePayee, effectiveNote, onResult)
            return
        }

        val errors = UpiUriBuilder.validateMerchantProfile(cleanedInput, payeeName, defaultNote)
        val firstError = errors.upiIdError ?: errors.payeeNameError ?: errors.noteError
        if (firstError != null) {
            onResult(Result.failure(IllegalArgumentException(firstError)))
            return
        }
        viewModelScope.launch {
            runCatching {
                repository.saveMerchantProfile(cleanedInput, payeeName, defaultNote, baseUpiUri = null)
            }.onSuccess {
                if (!defaultNote.isNullOrBlank()) {
                    noteInputFlow.value = defaultNote.trim()
                }
                lastPublishedSignature = null
                onResult(Result.success(Unit))
            }.onFailure { err ->
                onResult(Result.failure(err))
            }
        }
    }

    fun importScannedQrPayload(
        rawPayload: String,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        val parsed = UpiUriBuilder.parseUpiUri(rawPayload)
        if (parsed == null) {
            onResult(Result.failure(IllegalArgumentException("Scanned QR is not a valid UPI payment code")))
            return
        }
        val payee = parsed.payeeName?.takeIf { it.isNotBlank() } ?: parsed.upiId.substringBefore('@')
        saveParsedMerchantProfile(parsed, payee, parsed.note, onResult)
    }

    fun importQrFromUri(
        context: Context,
        uri: Uri,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val decoded = withContext(Dispatchers.Default) {
                UpiQrImageDecoder.decodeFromUri(appContext, uri)
            }
            decoded.fold(
                onSuccess = { parsed ->
                    val payee = parsed.payeeName?.takeIf { it.isNotBlank() } ?: parsed.upiId.substringBefore('@')
                    saveParsedMerchantProfile(parsed, payee, parsed.note, onResult)
                },
                onFailure = { err ->
                    onResult(Result.failure(err))
                },
            )
        }
    }

    private fun saveParsedMerchantProfile(
        parsed: ParsedUpiUri,
        payeeName: String,
        defaultNote: String?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val errors = UpiUriBuilder.validateMerchantProfile(parsed.upiId, payeeName, defaultNote)
        val firstError = errors.upiIdError ?: errors.payeeNameError ?: errors.noteError
        if (firstError != null) {
            onResult(Result.failure(IllegalArgumentException(firstError)))
            return
        }
        viewModelScope.launch {
            runCatching {
                repository.saveMerchantProfile(
                    upiId = parsed.upiId,
                    payeeName = payeeName,
                    defaultNote = defaultNote,
                    baseUpiUri = parsed.rawUri,
                )
            }.onSuccess {
                amountInputFlow.value = parsed.formattedAmount.orEmpty()
                noteInputFlow.value = defaultNote.orEmpty()
                lastPublishedSignature = null
                onResult(Result.success(Unit))
            }.onFailure { err ->
                onResult(Result.failure(err))
            }
        }
    }
}
