package com.codily.payhook.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.codily.payhook.DisplayTransaction
import com.codily.payhook.Formatters
import com.codily.payhook.R
import com.codily.payhook.TransactionMerger
import com.codily.payhook.TransactionQueueDb
import com.codily.payhook.UnifiedTransactionAdapter
import com.codily.payhook.databinding.IncludeTransactionsHeaderBinding
import com.codily.payhook.databinding.TabTransactionsBinding
import com.codily.payhook.features.activity.DateRangeFilter
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class TransactionsTabController(
    private val context: Context,
    private val binding: TabTransactionsBinding,
    private val onJumpToMissingSetup: () -> Unit,
    private val onToggleListener: (Boolean) -> Unit,
    private val onFilterChanged: (Boolean) -> Unit = {},
    private val onDateRangeChanged: (DateRangeFilter) -> Unit = {},
    private val onSourceAppFilterChanged: (String?) -> Unit = {},
    private val onSearchQueryChanged: (String) -> Unit = {},
    onTransactionClick: (DisplayTransaction) -> Unit,
) {

    private val headerAdapter = TransactionsHeaderAdapter()
    private val adapter = UnifiedTransactionAdapter(
        onClick = onTransactionClick,
    )
    private var isBindingSwitch = false
    private val searchDebounceHandler = Handler(Looper.getMainLooper())
    private var searchDebounceRunnable: Runnable? = null

    var isThisDeviceOnlySelected = false
        private set
    var activeDateRange: DateRangeFilter = DateRangeFilter.ALL
        private set
    var activeSourceAppFilter: String? = null
        private set
    var activeSearchQuery = ""
        private set

    private var lastMerged: List<DisplayTransaction> = emptyList()
    private var lastIsViewer = false
    private var lastDeviceId = ""

    fun bind() {
        binding.rvTransactions.layoutManager = LinearLayoutManager(context)
        (binding.rvTransactions.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.rvTransactions.adapter = ConcatAdapter(headerAdapter, adapter)

        binding.btnToggleTxSearch.setOnClickListener {
            if (binding.layoutTxSearch.isVisible) {
                binding.layoutTxSearch.isVisible = false
                binding.etSearchTransactions.setText("")
            } else {
                binding.layoutTxSearch.isVisible = true
                binding.etSearchTransactions.requestFocus()
            }
        }

        binding.etSearchTransactions.doAfterTextChanged { editable ->
            val query = editable?.toString().orEmpty()
            binding.btnClearSearch.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE

            searchDebounceRunnable?.let { searchDebounceHandler.removeCallbacks(it) }
            searchDebounceRunnable = Runnable {
                activeSearchQuery = query
                onSearchQueryChanged(query)
                renderListOnly()
            }
            searchDebounceHandler.postDelayed(searchDebounceRunnable!!, 300)
        }

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchTransactions.setText("")
        }

        binding.chipGroupFilters.setOnCheckedStateChangeListener { _, checkedIds ->
            when (checkedIds.firstOrNull() ?: R.id.chipAll) {
                R.id.chipThisDevice -> {
                    isThisDeviceOnlySelected = true
                }
                else -> {
                    isThisDeviceOnlySelected = false
                }
            }
            onFilterChanged(isThisDeviceOnlySelected)
            renderListOnly()
            binding.rvTransactions.scrollToPosition(0)
        }

        binding.chipFilterDate.setOnClickListener { showDateFilterDialog() }
        binding.chipFilterSourceApp.setOnClickListener { showSourceAppFilterDialog() }
        updateExtraFilterChips()
    }

    private fun showDateFilterDialog() {
        val options = arrayOf(
            context.getString(R.string.filter_date_all),
            context.getString(R.string.filter_date_today),
            context.getString(R.string.filter_date_7d),
            context.getString(R.string.filter_date_30d),
        )
        val values = DateRangeFilter.entries.toTypedArray()
        val selectedIdx = values.indexOf(activeDateRange).coerceAtLeast(0)
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.filter_date_dialog_title)
            .setSingleChoiceItems(options, selectedIdx) { dialog, which ->
                activeDateRange = values[which]
                updateExtraFilterChips()
                onDateRangeChanged(activeDateRange)
                renderListOnly()
                dialog.dismiss()
            }
            .show()
    }

    private fun showSourceAppFilterDialog() {
        val dynamicApps = lastMerged.map { it.sourceApp.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
        val apps = (listOf("Paytm", "Google Pay", "PhonePe", "BHIM", "SMS") + dynamicApps).distinct()
        val labels = (listOf(context.getString(R.string.filter_app_all)) + apps).toTypedArray()
        val currentIdx = activeSourceAppFilter?.let { active ->
            labels.indexOfFirst { it.equals(active, ignoreCase = true) }.takeIf { it > 0 }
        } ?: 0

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.filter_app_dialog_title)
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                activeSourceAppFilter = if (which == 0) null else labels[which]
                updateExtraFilterChips()
                onSourceAppFilterChanged(activeSourceAppFilter)
                renderListOnly()
                dialog.dismiss()
            }
            .show()
    }

    private fun updateExtraFilterChips() {
        binding.chipFilterDate.text = when (activeDateRange) {
            DateRangeFilter.ALL -> context.getString(R.string.filter_date_all)
            DateRangeFilter.TODAY -> context.getString(R.string.filter_date_today)
            DateRangeFilter.LAST_7_DAYS -> context.getString(R.string.filter_date_7d)
            DateRangeFilter.LAST_30_DAYS -> context.getString(R.string.filter_date_30d)
        }
        binding.chipFilterSourceApp.text = activeSourceAppFilter ?: context.getString(R.string.filter_app_all)
    }

    fun destroy() {
        searchDebounceHandler.removeCallbacksAndMessages(null)
    }

    fun showLoading() {
        adapter.submitSkeletons(5)
    }

    fun showOfflineBanner(show: Boolean) {
        headerAdapter.updateOffline(show)
    }

    private fun animateChipText(chip: com.google.android.material.chip.Chip, newText: CharSequence) {
        if (chip.text?.toString() == newText.toString()) return
        chip.animate().cancel()
        chip.animate()
            .alpha(0f)
            .setDuration(100)
            .withEndAction {
                chip.text = newText
                chip.animate()
                    .alpha(1f)
                    .setDuration(150)
                    .start()
            }
            .start()
    }

    fun syncListenerStatus(canListen: Boolean, notifGranted: Boolean, paused: Boolean) {
        headerAdapter.updateListenerState(canListen, notifGranted, paused)
    }

    fun render(
        mergedTransactions: List<DisplayTransaction>,
        isOwner: Boolean,
        isPairedUser: Boolean,
        isViewer: Boolean,
        deviceCount: Int,
        myDeviceId: String
    ) {
        lastMerged = mergedTransactions
        lastIsViewer = isViewer
        lastDeviceId = myDeviceId

        val todayStart = Formatters.startOfTodayMillis()
        val todayMerged = mergedTransactions.filter {
            it.createdAt >= todayStart &&
                it.captureStatus != TransactionQueueDb.CAPTURE_UNMATCHED
        }
        val heroAmountMinor = todayMerged.sumOf { it.amountMinor }
        val heroCount = todayMerged.size

        headerAdapter.updateSummary(
            heroAmountMinor = heroAmountMinor,
            heroCount = heroCount,
            isOwner = isOwner,
            isPairedUser = isPairedUser,
            deviceCount = deviceCount,
        )

        val thisDeviceCount = mergedTransactions.count {
            (it.deviceId.isNullOrBlank()) || (it.deviceId == myDeviceId)
        }
        animateChipText(binding.chipAll, context.getString(R.string.filter_all_count, mergedTransactions.size))
        animateChipText(binding.chipThisDevice, context.getString(R.string.filter_this_device_count, thisDeviceCount))

        if (isViewer) {
            binding.chipThisDevice.visibility = View.GONE
            if (isThisDeviceOnlySelected) {
                isThisDeviceOnlySelected = false
                binding.chipGroupFilters.check(R.id.chipAll)
            }
        } else {
            binding.chipThisDevice.visibility = View.VISIBLE
        }

        renderListOnly()
    }

    private fun renderListOnly() {
        if (lastMerged.isEmpty()) {
            adapter.submitEmpty(
                titleRes = R.string.empty_title,
                bodyRes = R.string.empty_logs,
            )
            return
        }

        val filtered = TransactionMerger.filter(
            items = lastMerged,
            thisDeviceOnly = isThisDeviceOnlySelected,
            query = activeSearchQuery,
            currentDeviceId = lastDeviceId,
            sourceAppFilter = activeSourceAppFilter,
            minTimestampMillis = activeDateRange.cutoffMillis(),
        )

        if (filtered.isEmpty()) {
            adapter.submitEmpty(
                titleRes = R.string.empty_filtered_title,
                bodyRes = R.string.empty_filtered_logs,
            )
            return
        }

        adapter.submitTransactions(filtered)
    }

    private inner class TransactionsHeaderAdapter :
        RecyclerView.Adapter<TransactionsHeaderAdapter.HeaderViewHolder>() {

        private var boundBinding: IncludeTransactionsHeaderBinding? = null
        private var isOffline = false
        private var canListen = true
        private var notifGranted = true
        private var isPaused = false

        private var hasSummary = false
        private var heroAmountMinor = 0L
        private var heroCount = 0
        private var isOwner = false
        private var isPairedUser = false
        private var deviceCount = 1

        override fun getItemCount(): Int = 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HeaderViewHolder {
            val headerBinding = IncludeTransactionsHeaderBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            )
            return HeaderViewHolder(headerBinding)
        }

        override fun onBindViewHolder(holder: HeaderViewHolder, position: Int) {
            boundBinding = holder.binding
            applyAll(holder.binding)
        }

        fun updateOffline(show: Boolean) {
            isOffline = show
            boundBinding?.let(::applyOffline)
        }

        fun updateListenerState(canListen: Boolean, notifGranted: Boolean, paused: Boolean) {
            this.canListen = canListen
            this.notifGranted = notifGranted
            this.isPaused = paused
            boundBinding?.let(::applyListener)
        }

        fun updateSummary(
            heroAmountMinor: Long,
            heroCount: Int,
            isOwner: Boolean,
            isPairedUser: Boolean,
            deviceCount: Int,
        ) {
            this.hasSummary = true
            this.heroAmountMinor = heroAmountMinor
            this.heroCount = heroCount
            this.isOwner = isOwner
            this.isPairedUser = isPairedUser
            this.deviceCount = deviceCount
            boundBinding?.let(::applySummary)
        }

        private fun applyAll(b: IncludeTransactionsHeaderBinding) {
            applyOffline(b)
            applyListener(b)
            if (hasSummary) {
                applySummary(b)
            }
        }

        private fun applyOffline(b: IncludeTransactionsHeaderBinding) {
            b.cardOfflineBanner.visibility = if (isOffline) View.VISIBLE else View.GONE
        }

        private fun applyListener(b: IncludeTransactionsHeaderBinding) {
            isBindingSwitch = true
            b.switchListener.isChecked = canListen && notifGranted && !isPaused
            isBindingSwitch = false

            if (!canListen) {
                val mutedColor = MaterialColors.getColor(
                    b.tvListenerStatus,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                )
                b.switchListener.visibility = View.GONE
                b.tvListenerStatus.setText(R.string.listener_view_only)
                b.tvListenerStatus.setTextColor(mutedColor)
                b.cardSetupBanner.visibility = View.GONE
                return
            }

            b.switchListener.visibility = View.VISIBLE
            when {
                !notifGranted -> {
                    b.tvListenerStatus.setText(R.string.listener_setup)
                    b.tvListenerStatus.setTextColor(ContextCompat.getColor(context, R.color.status_warn))
                    b.cardSetupBanner.visibility = View.VISIBLE
                    b.tvSetupBannerTitle.setText(R.string.setup_banner_title)
                }
                isPaused -> {
                    val mutedColor = MaterialColors.getColor(
                        b.tvListenerStatus,
                        com.google.android.material.R.attr.colorOnSurfaceVariant,
                    )
                    b.tvListenerStatus.setText(R.string.listener_paused)
                    b.tvListenerStatus.setTextColor(mutedColor)
                    b.cardSetupBanner.visibility = View.GONE
                }
                else -> {
                    b.tvListenerStatus.setText(R.string.listener_on)
                    b.tvListenerStatus.setTextColor(ContextCompat.getColor(context, R.color.status_ok))
                    b.cardSetupBanner.visibility = View.GONE
                }
            }
        }

        private fun applySummary(b: IncludeTransactionsHeaderBinding) {
            b.tvSummaryTotalAmount.text = context.getString(
                R.string.tx_amount_fmt,
                Formatters.formatAmountMinor(heroAmountMinor),
            )
            b.tvSummaryStat1.text = context.getString(R.string.summary_received_fmt, heroCount)

            val neutralColor = MaterialColors.getColor(
                b.tvSummaryStat2,
                com.google.android.material.R.attr.colorOnSurface,
            )

            b.tvSummaryStat2Label.setText(R.string.summary_live_device_sync_label)
            b.tvSummaryStat2.text = if (!isOwner && isPairedUser) {
                context.getString(R.string.devices_paired_store)
            } else {
                val count = maxOf(1, deviceCount)
                context.resources.getQuantityString(R.plurals.summary_synced_devices, count, count)
            }
            b.tvSummaryStat2.setTextColor(neutralColor)
        }

        inner class HeaderViewHolder(
            val binding: IncludeTransactionsHeaderBinding,
        ) : RecyclerView.ViewHolder(binding.root) {
            init {
                binding.cardSetupBanner.setOnClickListener { onJumpToMissingSetup() }
                binding.switchListener.setOnCheckedChangeListener { _, isChecked ->
                    if (!isBindingSwitch) {
                        onToggleListener(isChecked)
                    }
                }
            }
        }
    }
}
