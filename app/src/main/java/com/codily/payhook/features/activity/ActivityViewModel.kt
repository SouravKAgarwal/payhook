package com.codily.payhook.features.activity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codily.payhook.DisplayTransaction
import com.codily.payhook.TransactionMerger
import com.codily.payhook.TransactionRecord
import com.codily.payhook.TransactionStats
import com.codily.payhook.data.repository.SharedEcosystemCoordinator
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs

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

data class ActivityUiState(
    val isLoading: Boolean = true,
    val mergedTransactions: List<DisplayTransaction> = emptyList(),
    val filteredTransactions: List<DisplayTransaction> = emptyList(),
    val stats: TransactionStats = TransactionStats(total = 0),
    val thisDeviceOnly: Boolean = false,
    val statusFilter: String? = null,
    val dateRangeFilter: DateRangeFilter = DateRangeFilter.ALL,
    val sourceAppFilter: String? = null,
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
)

private data class ActivityFiltersState(
    val thisDeviceOnly: Boolean,
    val statusFilter: String?,
    val dateRangeFilter: DateRangeFilter,
    val sourceAppFilter: String?,
    val query: String,
)

@HiltViewModel
class ActivityViewModel @Inject constructor(
    private val coordinator: SharedEcosystemCoordinator,
    private val sharedTransactionRepository: SharedTransactionRepository,
    private val preferencesRepository: PreferencesRepository,
) : ViewModel() {

    private val thisDeviceOnlyFlow = MutableStateFlow(false)
    private val statusFilterFlow = MutableStateFlow<String?>(null)
    private val dateRangeFilterFlow = MutableStateFlow(DateRangeFilter.ALL)
    private val sourceAppFilterFlow = MutableStateFlow<String?>(null)
    private val searchQueryFlow = MutableStateFlow("")

    private val filtersFlow = combine(
        thisDeviceOnlyFlow,
        statusFilterFlow,
        dateRangeFilterFlow,
        sourceAppFilterFlow,
        searchQueryFlow,
    ) { thisDeviceOnly, statusFilter, dateFilter, sourceFilter, query ->
        ActivityFiltersState(
            thisDeviceOnly = thisDeviceOnly,
            statusFilter = statusFilter,
            dateRangeFilter = dateFilter,
            sourceAppFilter = sourceFilter,
            query = query,
        )
    }

    val uiState: StateFlow<ActivityUiState> = combine(
        coordinator.snapshot,
        filtersFlow,
    ) { snap, filters ->
        val effectiveThisDeviceOnly = if (snap.isViewer) false else filters.thisDeviceOnly
        val filtered = TransactionMerger.filter(
            items = snap.mergedTransactions,
            thisDeviceOnly = effectiveThisDeviceOnly,
            query = filters.query,
            currentDeviceId = snap.myDeviceId,
            statusFilter = filters.statusFilter,
            sourceAppFilter = filters.sourceAppFilter,
            minTimestampMillis = filters.dateRangeFilter.cutoffMillis(),
        )
        ActivityUiState(
            isLoading = !snap.isLocalLoaded,
            mergedTransactions = snap.mergedTransactions,
            filteredTransactions = filtered,
            stats = snap.stats,
            thisDeviceOnly = effectiveThisDeviceOnly,
            statusFilter = filters.statusFilter,
            dateRangeFilter = filters.dateRangeFilter,
            sourceAppFilter = filters.sourceAppFilter,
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
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ActivityUiState(),
    )

    fun setThisDeviceOnly(thisDeviceOnly: Boolean) {
        thisDeviceOnlyFlow.value = thisDeviceOnly
    }

    fun setStatusFilter(status: String?) {
        statusFilterFlow.value = status
    }

    fun setDateRangeFilter(filter: DateRangeFilter) {
        dateRangeFilterFlow.value = filter
    }

    fun setSourceAppFilter(sourceApp: String?) {
        sourceAppFilterFlow.value = sourceApp?.takeIf { it.isNotBlank() }
    }

    fun setSearchQuery(query: String) {
        searchQueryFlow.value = query
    }

    fun setListenerPaused(paused: Boolean) {
        preferencesRepository.setListenerPaused(paused)
    }

    fun refresh() {
        coordinator.refreshAll()
    }

    fun findMatchingRemoteKeys(tx: DisplayTransaction): List<String> {
        val snap = coordinator.snapshot.value
        val keys = linkedSetOf<String>()
        tx.sharedItem?.key?.takeIf { it.isNotBlank() }?.let { keys.add(it) }

        val local = tx.localRecord ?: return keys.toList()
        val expectedKey = sharedTransactionRepository.buildTransactionKey(local)
        val normUtr = local.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
        val localDeviceId = local.deviceId?.takeIf { it.isNotBlank() } ?: snap.myDeviceId

        for (item in snap.sharedTransactions) {
            val matchesKey = item.key == expectedKey || (!local.firebaseKey.isNullOrBlank() && item.key == local.firebaseKey)
            val matchesUtr = normUtr != null &&
                item.upiRefNumber?.trim()?.lowercase(Locale.ROOT) == normUtr
            val itemNormUtr = item.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }
            val utrCompatible = normUtr == null || itemNormUtr == null || normUtr.equals(itemNormUtr, ignoreCase = true)
            val matchesFingerprint = !item.deviceId.isNullOrBlank() &&
                item.deviceId == localDeviceId &&
                local.amountMinor > 0L &&
                local.amountMinor == item.amountMinor &&
                abs(local.transactionTimestamp - item.createdAt) <= 5_000L &&
                utrCompatible

            if (matchesKey || matchesUtr || matchesFingerprint) {
                keys.add(item.key)
            }
        }
        return keys.toList()
    }

    fun buildExportRecords(): List<TransactionRecord> {
        return uiState.value.filteredTransactions.map { tx ->
            tx.localRecord ?: TransactionRecord(
                id = tx.stableId,
                amountMinor = tx.amountMinor,
                senderName = tx.senderName,
                sourceApp = tx.sourceApp,
                upiReference = tx.upiReference,
                utr = tx.upiRefNumber,
                notificationText = tx.notificationText,
                transactionTimestamp = tx.createdAt,
                captureStatus = tx.captureStatus,
                syncStatus = tx.syncStatus,
                deviceName = tx.deviceName,
                deviceId = tx.deviceId,
                createdAt = tx.createdAt,
                updatedAt = tx.createdAt,
            )
        }
    }
}
