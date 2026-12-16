package com.codily.payhook.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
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
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class TransactionsTabController(
    private val context: Context,
    private val binding: TabTransactionsBinding,
    private val onJumpToMissingSetup: () -> Unit,
    private val onDateRangeChanged: (DateRangeFilter) -> Unit = {},
    private val onSourceAppFilterChanged: (String?) -> Unit = {},
    private val onSearchQueryChanged: (String) -> Unit = {},
    private val onClearFilters: () -> Unit = {},
    private val onSearchVisibilityChanged: (Boolean) -> Unit = {},
    onTransactionClick: (DisplayTransaction) -> Unit,
) {

    private val headerAdapter = TransactionsHeaderAdapter()
    private val adapter = UnifiedTransactionAdapter(
        onClick = onTransactionClick,
    )
    private val searchDebounceHandler = Handler(Looper.getMainLooper())
    private var searchDebounceRunnable: Runnable? = null

    var activeDateRange: DateRangeFilter = DateRangeFilter.ALL
        private set
    var activeSourceAppFilter: String? = null
        private set
    var activeSearchQuery = ""
        private set

    private var lastMerged: List<DisplayTransaction> = emptyList()

    fun bind() {
        binding.rvTransactions.layoutManager = LinearLayoutManager(context)
        (binding.rvTransactions.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.rvTransactions.adapter = ConcatAdapter(headerAdapter, adapter)

        binding.btnToggleTxSearch.setOnClickListener {
            if (binding.layoutTxSearch.isVisible) {
                collapseSearchIfOpen()
            } else {
                binding.layoutTxSearch.isVisible = true
                binding.etSearchTransactions.requestFocus()
                showKeyboard(binding.etSearchTransactions)
                onSearchVisibilityChanged(true)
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

        binding.chipFilterDate.setOnClickListener { showDateFilterDialog() }
        binding.chipFilterSourceApp.setOnClickListener { showSourceAppFilterDialog() }
        binding.chipClearFilters.setOnClickListener { resetAllFilters() }
        updateExtraFilterChips()
    }

    fun isSearchOpen(): Boolean = binding.layoutTxSearch.isVisible

    fun collapseSearchIfOpen(): Boolean {
        if (!binding.layoutTxSearch.isVisible) return false
        searchDebounceRunnable?.let { searchDebounceHandler.removeCallbacks(it) }
        binding.layoutTxSearch.isVisible = false
        if (binding.etSearchTransactions.text?.isNotEmpty() == true) {
            binding.etSearchTransactions.setText("")
        }
        activeSearchQuery = ""
        onSearchQueryChanged("")
        hideKeyboard(binding.etSearchTransactions)
        renderListOnly()
        onSearchVisibilityChanged(false)
        return true
    }

    private fun resetAllFilters() {
        activeDateRange = DateRangeFilter.ALL
        activeSourceAppFilter = null
        activeSearchQuery = ""
        searchDebounceRunnable?.let { searchDebounceHandler.removeCallbacks(it) }
        if (binding.layoutTxSearch.isVisible) {
            binding.layoutTxSearch.isVisible = false
            hideKeyboard(binding.etSearchTransactions)
            onSearchVisibilityChanged(false)
        }
        if (binding.etSearchTransactions.text?.isNotEmpty() == true) {
            binding.etSearchTransactions.setText("")
        }
        updateExtraFilterChips()
        onClearFilters()
        renderListOnly()
        binding.rvTransactions.scrollToPosition(0)
    }

    private fun showKeyboard(view: View) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        view.post { imm?.showSoftInput(view, 0) }
    }

    private fun hideKeyboard(view: View) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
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
        val hasFilters = (activeDateRange != DateRangeFilter.ALL) ||
            (activeSourceAppFilter != null) ||
            activeSearchQuery.isNotBlank()
        binding.chipClearFilters.visibility = if (hasFilters) View.VISIBLE else View.GONE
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

    fun syncSetupBanner(canListen: Boolean, notifGranted: Boolean) {
        headerAdapter.updateSetupBanner(canListen && !notifGranted)
    }

    fun render(
        mergedTransactions: List<DisplayTransaction>,
    ) {
        lastMerged = mergedTransactions
        renderListOnly()
    }

    private fun updateHeaderSummarySubtitle(filtered: List<DisplayTransaction>) {
        val hasFilters = (activeDateRange != DateRangeFilter.ALL) ||
            (activeSourceAppFilter != null) ||
            activeSearchQuery.isNotBlank()
        binding.chipClearFilters.visibility = if (hasFilters) View.VISIBLE else View.GONE

        if (hasFilters) {
            val matchingAmountMinor = filtered
                .filter { it.captureStatus != TransactionQueueDb.CAPTURE_UNMATCHED }
                .sumOf { it.amountMinor }
            binding.tvActivitySummarySubtitle.text = context.resources.getQuantityString(
                R.plurals.activity_summary_filtered,
                filtered.size,
                filtered.size,
                Formatters.formatAmountMinor(matchingAmountMinor),
            )
            return
        }

        val todayStart = Formatters.startOfTodayMillis()
        val todayMerged = lastMerged.filter {
            (it.createdAt >= todayStart) &&
                (it.captureStatus != TransactionQueueDb.CAPTURE_UNMATCHED)
        }
        if (todayMerged.isNotEmpty()) {
            val todayAmountMinor = todayMerged.sumOf { it.amountMinor }
            val countText = context.resources.getQuantityString(
                R.plurals.summary_payments_count,
                todayMerged.size,
                todayMerged.size,
            )
            binding.tvActivitySummarySubtitle.text = context.getString(
                R.string.activity_summary_today_fmt,
                Formatters.formatAmountMinor(todayAmountMinor),
                countText,
            )
        } else if (lastMerged.isNotEmpty()) {
            binding.tvActivitySummarySubtitle.text = context.resources.getQuantityString(
                R.plurals.activity_summary_total,
                lastMerged.size,
                lastMerged.size,
            )
        } else {
            binding.tvActivitySummarySubtitle.setText(R.string.home_no_payments_today)
        }
    }

    private fun renderListOnly() {
        val filtered = TransactionMerger.filter(
            items = lastMerged,
            thisDeviceOnly = false,
            query = activeSearchQuery,
            currentDeviceId = "",
            sourceAppFilter = activeSourceAppFilter,
            minTimestampMillis = activeDateRange.cutoffMillis(),
        )
        updateHeaderSummarySubtitle(filtered)

        if (lastMerged.isEmpty()) {
            adapter.submitEmpty(
                titleRes = R.string.empty_title,
                bodyRes = R.string.empty_logs,
            )
            return
        }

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
        private var showSetupBanner = false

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
            applyBanners(holder.binding)
        }

        fun updateOffline(show: Boolean) {
            isOffline = show
            boundBinding?.let(::applyBanners)
        }

        fun updateSetupBanner(visible: Boolean) {
            showSetupBanner = visible
            boundBinding?.let(::applyBanners)
        }

        private fun applyBanners(b: IncludeTransactionsHeaderBinding) {
            b.cardOfflineBanner.visibility = if (isOffline) View.VISIBLE else View.GONE
            b.cardSetupBanner.visibility = if (showSetupBanner) View.VISIBLE else View.GONE
            b.layoutTxHeaderBanners.visibility = if (isOffline || showSetupBanner) View.VISIBLE else View.GONE
        }

        inner class HeaderViewHolder(
            val binding: IncludeTransactionsHeaderBinding,
        ) : RecyclerView.ViewHolder(binding.root) {
            init {
                binding.cardSetupBanner.setOnClickListener { onJumpToMissingSetup() }
            }
        }
    }
}
