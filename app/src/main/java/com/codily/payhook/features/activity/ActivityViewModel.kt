package com.codily.payhook.features.activity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.di.DefaultDispatcher
import com.codily.payhook.domain.capture.TransactionMerger
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.EcosystemSnapshot
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStats
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

enum class DateRangeFilter {
    ALL,
    TODAY,
    LAST_7_DAYS,
    LAST_30_DAYS;

    fun cutoffMillis(
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        return when (this) {
            ALL -> null
            TODAY -> today.atStartOfDay(zone).toInstant().toEpochMilli()
            LAST_7_DAYS -> today.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli()
            LAST_30_DAYS -> today.minusDays(29).atStartOfDay(zone).toInstant().toEpochMilli()
        }
    }
}

data class DeviceFilterOption(
    val deviceId: String?,
    val deviceName: String,
)

data class ActivityUiState(
    val isLoading: Boolean = true,
    val isSyncDelayed: Boolean = false,
    val mergedTransactions: List<DisplayTransaction> = emptyList(),
    val filteredTransactions: List<DisplayTransaction> = emptyList(),
    val groupedListItems: List<UnifiedListItem> = emptyList(),
    val availableDevices: List<DeviceFilterOption> = emptyList(),
    val filteredAmountMinor: Long = 0L,
    val todayMatchedCount: Int = 0,
    val todayMatchedAmountMinor: Long = 0L,
    val stats: TransactionStats = TransactionStats(total = 0),
    val statusFilter: String? = null,
    val dateRangeFilter: DateRangeFilter = DateRangeFilter.ALL,
    val deviceFilter: DeviceFilterOption? = null,
    val searchQuery: String = "",
    val isOwner: Boolean = false,
    val isPairedUser: Boolean = false,
    val isViewer: Boolean = false,
    val canListen: Boolean = true,
    val notifGranted: Boolean = true,
    val isListenerPaused: Boolean = false,
    val deviceCount: Int = 1,
    val myDeviceId: String = "",
    val isOnline: Boolean = true,
    val hasMoreTransactions: Boolean = false,
    val isLoadingMoreTransactions: Boolean = false,
) {
    val hasActiveFilters: Boolean
        get() = (dateRangeFilter != DateRangeFilter.ALL) ||
            (deviceFilter != null) ||
            searchQuery.isNotBlank() ||
            (statusFilter != null)

    val hasDialogFilters: Boolean
        get() = (dateRangeFilter != DateRangeFilter.ALL) || (deviceFilter != null)
}

private data class ActivityFiltersState(
    val statusFilter: String?,
    val dateRangeFilter: DateRangeFilter,
    val deviceFilter: DeviceFilterOption?,
    val query: String,
)

@OptIn(FlowPreview::class)
@HiltViewModel
class ActivityViewModel @Inject constructor(
    private val coordinator: EcosystemCoordinator,
    private val sharedTransactionRepository: SharedTransactionRepository,
    @DefaultDispatcher defaultDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val statusFilterFlow = MutableStateFlow<String?>(null)
    private val dateRangeFilterFlow = MutableStateFlow(DateRangeFilter.ALL)
    private val deviceFilterFlow = MutableStateFlow<DeviceFilterOption?>(null)
    private val searchQueryFlow = MutableStateFlow("")
    val searchQuery: StateFlow<String> = searchQueryFlow.asStateFlow()

    private val debouncedSearchFlow: Flow<String> = searchQueryFlow.debounce(250.milliseconds)

    private val filtersFlow: Flow<ActivityFiltersState> = combine(
        statusFilterFlow,
        dateRangeFilterFlow,
        deviceFilterFlow,
        debouncedSearchFlow,
    ) { status, dateRange, device, query ->
        ActivityFiltersState(
            statusFilter = status,
            dateRangeFilter = dateRange,
            deviceFilter = device,
            query = query,
        )
    }

    val uiState: StateFlow<ActivityUiState> = combine(
        coordinator.snapshot,
        filtersFlow,
    ) { snap, filters ->
        val (deviceNamesById, availableDevices) = resolveAvailableDevices(snap)
        val effectiveDeviceFilter = filters.deviceFilter?.let { selected ->
            val updatedName = selected.deviceId?.let { deviceNamesById[it] } ?: selected.deviceName
            selected.copy(deviceName = updatedName)
        }
        val cutoff = filters.dateRangeFilter.cutoffMillis()
        val filtered = TransactionMerger.filter(
            items = snap.mergedTransactions,
            thisDeviceOnly = false,
            query = filters.query,
            currentDeviceId = snap.myDeviceId,
            statusFilter = filters.statusFilter,
            deviceIdFilter = effectiveDeviceFilter?.deviceId,
            deviceNameFilter = effectiveDeviceFilter?.deviceName,
            currentDeviceName = snap.myDeviceName,
            deviceNamesById = deviceNamesById,
            minTimestampMillis = cutoff,
        )
        val zone = ZoneId.systemDefault()
        val todayDate = LocalDate.now(zone)
        val todayStart = Formatters.startOfTodayMillis(zone = zone)
        val grouped = TransactionListGrouper.groupByDate(
            transactions = filtered,
            zone = zone,
            today = todayDate,
        )

        val filteredAmountMinor = filtered
            .asSequence()
            .filter { it.captureStatus != TransactionStatus.CAPTURE_UNMATCHED }
            .sumOf { it.amountMinor }

        var todayCount = 0
        var todayAmountMinor = 0L
        for (tx in snap.mergedTransactions) {
            if ((tx.createdAt >= todayStart) && (tx.captureStatus != TransactionStatus.CAPTURE_UNMATCHED)) {
                todayCount++
                todayAmountMinor += tx.amountMinor
            }
        }

        ActivityUiState(
            isLoading = snap.isLoadingTransactions,
            isSyncDelayed = snap.waitingForSharedPayments && snap.isSharedLoadDelayed,
            mergedTransactions = snap.mergedTransactions,
            filteredTransactions = filtered,
            groupedListItems = grouped,
            availableDevices = availableDevices,
            filteredAmountMinor = filteredAmountMinor,
            todayMatchedCount = todayCount,
            todayMatchedAmountMinor = todayAmountMinor,
            stats = snap.stats,
            statusFilter = filters.statusFilter,
            dateRangeFilter = filters.dateRangeFilter,
            deviceFilter = effectiveDeviceFilter,
            searchQuery = filters.query,
            isOwner = snap.isOwner,
            isPairedUser = snap.isPairedUser,
            isViewer = snap.isViewer,
            canListen = snap.capabilities.canListen,
            notifGranted = snap.permissions.notifGranted,
            isListenerPaused = snap.isListenerPaused,
            deviceCount = snap.deviceCount,
            myDeviceId = snap.myDeviceId,
            isOnline = snap.permissions.isOnline,
            hasMoreTransactions = snap.hasMoreTransactions,
            isLoadingMoreTransactions = snap.isLoadingMoreTransactions,
        )
    }.flowOn(defaultDispatcher).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ActivityUiState(),
    )

    private fun resolveAvailableDevices(
        snap: EcosystemSnapshot,
    ): Pair<Map<String, String>, List<DeviceFilterOption>> {
        val namesById = LinkedHashMap<String, String>()
        val byId = LinkedHashMap<String, DeviceFilterOption>()
        val namelessIds = LinkedHashSet<String>()

        fun registerDevice(rawId: String?, rawName: String?) {
            val cleanId = rawId?.trim()?.takeIf { it.isNotEmpty() }
            val cleanName = rawName?.trim()?.takeIf { it.isNotEmpty() } ?: return
            if (cleanId != null) {
                namesById[cleanId] = cleanName
                byId[cleanId] = DeviceFilterOption(deviceId = cleanId, deviceName = cleanName)
            } else if (byId.values.none { it.deviceName.equals(cleanName, ignoreCase = true) }) {
                val key = cleanName.lowercase(Locale.ROOT)
                if (namelessIds.add(key)) {
                    byId["name:$key"] = DeviceFilterOption(deviceId = null, deviceName = cleanName)
                }
            }
        }

        for (device in snap.connectedDevices) {
            registerDevice(device.deviceId, device.deviceName)
        }
        registerDevice(snap.myDeviceId, snap.myDeviceName)
        for (tx in snap.mergedTransactions) {
            val txId = tx.deviceId?.trim()?.takeIf { it.isNotEmpty() }
            val resolvedName = (txId?.let { namesById[it] })
                ?: tx.deviceName?.trim()?.takeIf { it.isNotEmpty() }
                ?: if (tx.isLocal || (txId == snap.myDeviceId)) {
                    snap.myDeviceName.trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            registerDevice(txId, resolvedName)
        }

        val sorted = byId.values.sortedBy { it.deviceName.lowercase(Locale.ROOT) }
        return namesById to sorted
    }

    fun clearFilters() {
        statusFilterFlow.value = null
        dateRangeFilterFlow.value = DateRangeFilter.ALL
        deviceFilterFlow.value = null
        searchQueryFlow.value = ""
    }

    fun applyFilters(dateRange: DateRangeFilter, device: DeviceFilterOption?) {
        dateRangeFilterFlow.value = dateRange
        deviceFilterFlow.value = device
    }

    fun setDateRangeFilter(filter: DateRangeFilter) {
        dateRangeFilterFlow.value = filter
    }

    fun setDeviceFilter(device: DeviceFilterOption?) {
        deviceFilterFlow.value = device
    }

    fun setSearchQuery(query: String) {
        searchQueryFlow.value = query
    }

    fun loadMoreTransactions() {
        coordinator.loadMoreTransactions()
    }

    fun findMatchingRemoteKeys(tx: DisplayTransaction): List<String> {
        val keys = LinkedHashSet<String>()
        tx.sharedItem?.key?.takeIf { it.isNotBlank() }?.let { keys.add(it) }
        tx.localRecord?.let { local ->
            local.firebaseKey?.takeIf { it.isNotBlank() }?.let { keys.add(it) }
            keys.add(sharedTransactionRepository.buildTransactionKey(local))
            val localUtr = local.upiRefNumber?.trim()
            if (!localUtr.isNullOrBlank()) {
                for (item in coordinator.snapshot.value.sharedTransactions) {
                    if (item.upiRefNumber.orEmpty().trim().equals(localUtr, ignoreCase = true)) {
                        keys.add(item.key)
                    }
                }
            }
        }
        val utr = tx.upiRefNumber?.trim()
        if (!utr.isNullOrBlank()) {
            for (item in coordinator.snapshot.value.sharedTransactions) {
                if (item.upiRefNumber.orEmpty().trim().equals(utr, ignoreCase = true)) {
                    keys.add(item.key)
                }
            }
        }
        return keys.toList()
    }

    fun canDeleteTransaction(tx: DisplayTransaction): Boolean {
        val snap = coordinator.snapshot.value
        if (snap.isOwner) return true
        val local = tx.localRecord ?: return false
        if (tx.sharedItem != null) return false
        val localKey = local.firebaseKey?.trim().orEmpty()
        val derivedKey = sharedTransactionRepository.buildTransactionKey(local)
        val localUtr = (local.upiRefNumber ?: tx.upiRefNumber)?.trim().orEmpty()
        val existsRemotely = snap.sharedTransactions.any { remote ->
            (localKey.isNotEmpty() && remote.key == localKey) ||
                remote.key == derivedKey ||
                (localUtr.isNotEmpty() && remote.upiRefNumber.orEmpty().trim().equals(localUtr, ignoreCase = true))
        }
        return !existsRemotely
    }

    suspend fun buildExportRecords(): List<TransactionRecord> =
        coordinator.exportHistory().mapNotNull { item ->
            item.localRecord ?: item.sharedItem?.let { shared ->
                TransactionRecord(
                    id = shared.key,
                    amountMinor = shared.amountMinor,
                    currency = "INR",
                    senderName = shared.senderName,
                    sourceApp = shared.sourceApp,
                    upiReference = shared.upiReference,
                    utr = shared.upiRefNumber,
                    transactionTimestamp = shared.createdAt,
                    captureStatus = shared.captureStatus,
                    syncStatus = shared.syncStatus,
                    deviceName = shared.deviceName,
                    deviceId = shared.deviceId,
                    capturedByUid = shared.capturedByUid,
                    capturedByEmail = shared.capturedByEmail,
                    firebaseKey = shared.key,
                )
            }
        }
}
