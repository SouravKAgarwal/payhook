package com.codily.payhook.features.activity

import android.content.Context
import android.content.res.ColorStateList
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
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.databinding.BottomSheetActivityFiltersBinding
import com.codily.payhook.databinding.IncludeTransactionsHeaderBinding
import com.codily.payhook.databinding.TabTransactionsBinding
import com.codily.payhook.domain.model.DisplayTransaction
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.color.MaterialColors

class TransactionsTabController(
    private val context: Context,
    private val binding: TabTransactionsBinding,
    private val onJumpToMissingSetup: () -> Unit,
    private val onFiltersApplied: (DateRangeFilter, DeviceFilterOption?) -> Unit,
    private val onSearchQueryChanged: (String) -> Unit,
    private val onSearchVisibilityChanged: (Boolean) -> Unit,
    onTransactionClick: (DisplayTransaction) -> Unit,
) {
    private val headerAdapter = TransactionsHeaderAdapter()
    private val adapter = UnifiedTransactionAdapter(onClick = onTransactionClick)

    private var lastState: ActivityUiState = ActivityUiState()

    fun bind() {
        binding.rvTransactions.layoutManager = LinearLayoutManager(context)
        (binding.rvTransactions.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.rvTransactions.adapter = ConcatAdapter(headerAdapter, adapter)

        binding.btnFilterTransactions.setOnClickListener {
            showFilterBottomSheet()
        }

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
            onSearchQueryChanged(query)
        }

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchTransactions.setText("")
        }

        updateFilterButtonState(isFilterActive = false)
    }

    fun isSearchOpen(): Boolean = binding.layoutTxSearch.isVisible

    fun collapseSearchIfOpen(): Boolean {
        if (!binding.layoutTxSearch.isVisible) return false
        binding.layoutTxSearch.isVisible = false
        if (binding.etSearchTransactions.text?.isNotEmpty() == true) {
            binding.etSearchTransactions.setText("")
        }
        onSearchQueryChanged("")
        hideKeyboard(binding.etSearchTransactions)
        onSearchVisibilityChanged(false)
        return true
    }

    private fun showKeyboard(view: View) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        view.post { imm?.showSoftInput(view, 0) }
    }

    private fun hideKeyboard(view: View) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun showFilterBottomSheet() {
        val dialog = BottomSheetDialog(context)
        val inflater = LayoutInflater.from(context)
        val sheetBinding = BottomSheetActivityFiltersBinding.inflate(inflater)
        dialog.setContentView(sheetBinding.root)

        val dateChipMap = linkedMapOf(
            sheetBinding.chipDateAll.id to DateRangeFilter.ALL,
            sheetBinding.chipDateToday.id to DateRangeFilter.TODAY,
            sheetBinding.chipDate7d.id to DateRangeFilter.LAST_7_DAYS,
            sheetBinding.chipDate30d.id to DateRangeFilter.LAST_30_DAYS,
        )
        val initialDateChipId = dateChipMap.entries
            .firstOrNull { it.value == lastState.dateRangeFilter }
            ?.key ?: sheetBinding.chipDateAll.id
        sheetBinding.chipGroupFilterDate.check(initialDateChipId)

        val deviceChipOptions = linkedMapOf<Int, DeviceFilterOption?>()
        val allDevicesChip = (inflater.inflate(
            R.layout.item_filter_chip,
            sheetBinding.chipGroupFilterDevice,
            false,
        ) as Chip).apply {
            id = View.generateViewId()
            setText(R.string.filter_device_all)
        }
        deviceChipOptions[allDevicesChip.id] = null
        sheetBinding.chipGroupFilterDevice.addView(allDevicesChip)

        var selectedDeviceChipId = allDevicesChip.id
        val currentDevice = lastState.deviceFilter
        for (device in lastState.availableDevices) {
            val chip = (inflater.inflate(
                R.layout.item_filter_chip,
                sheetBinding.chipGroupFilterDevice,
                false,
            ) as Chip).apply {
                id = View.generateViewId()
                text = device.deviceName
            }
            deviceChipOptions[chip.id] = device
            sheetBinding.chipGroupFilterDevice.addView(chip)

            val matchesCurrent = (currentDevice != null) && (
                if (currentDevice.deviceId != null) {
                    device.deviceId == currentDevice.deviceId
                } else {
                    device.deviceName.equals(currentDevice.deviceName, ignoreCase = true)
                }
            )
            if (matchesCurrent) {
                selectedDeviceChipId = chip.id
            }
        }
        sheetBinding.chipGroupFilterDevice.check(selectedDeviceChipId)

        fun updateSheetClearVisibility() {
            val pickedDate = dateChipMap[sheetBinding.chipGroupFilterDate.checkedChipId]
                ?: DateRangeFilter.ALL
            val pickedDevice = deviceChipOptions[sheetBinding.chipGroupFilterDevice.checkedChipId]
            sheetBinding.btnFilterClear.isVisible = (pickedDate != DateRangeFilter.ALL) || (pickedDevice != null)
        }
        updateSheetClearVisibility()

        sheetBinding.chipGroupFilterDate.setOnCheckedStateChangeListener { _, _ ->
            updateSheetClearVisibility()
        }
        sheetBinding.chipGroupFilterDevice.setOnCheckedStateChangeListener { _, _ ->
            updateSheetClearVisibility()
        }

        sheetBinding.btnFilterClear.setOnClickListener {
            onFiltersApplied(DateRangeFilter.ALL, null)
            binding.rvTransactions.scrollToPosition(0)
            dialog.dismiss()
        }

        sheetBinding.btnFilterApply.setOnClickListener {
            val pickedDate = dateChipMap[sheetBinding.chipGroupFilterDate.checkedChipId]
                ?: DateRangeFilter.ALL
            val pickedDevice = deviceChipOptions[sheetBinding.chipGroupFilterDevice.checkedChipId]
            onFiltersApplied(pickedDate, pickedDevice)
            binding.rvTransactions.scrollToPosition(0)
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun updateFilterButtonState(isFilterActive: Boolean) {
        if (isFilterActive) {
            binding.btnFilterTransactions.backgroundTintList = ColorStateList.valueOf(
                MaterialColors.getColor(
                    binding.btnFilterTransactions,
                    com.google.android.material.R.attr.colorPrimaryContainer,
                ),
            )
            binding.btnFilterTransactions.imageTintList = ColorStateList.valueOf(
                MaterialColors.getColor(
                    binding.btnFilterTransactions,
                    com.google.android.material.R.attr.colorOnPrimaryContainer,
                ),
            )
        } else {
            binding.btnFilterTransactions.backgroundTintList = null
            binding.btnFilterTransactions.imageTintList = ColorStateList.valueOf(
                MaterialColors.getColor(
                    binding.btnFilterTransactions,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                ),
            )
        }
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

    fun render(state: ActivityUiState) {
        lastState = state
        updateFilterButtonState(isFilterActive = state.hasDialogFilters)
        updateHeaderSummarySubtitle(state)

        when {
            state.isLoading && state.mergedTransactions.isEmpty() -> adapter.submitSkeletons(5)
            state.mergedTransactions.isEmpty() -> adapter.submitEmpty(
                titleRes = R.string.empty_title,
                bodyRes = R.string.empty_logs,
            )
            state.filteredTransactions.isEmpty() -> adapter.submitEmpty(
                titleRes = R.string.empty_filtered_title,
                bodyRes = R.string.empty_filtered_logs,
            )
            else -> adapter.submitGroupedItems(state.groupedListItems)
        }
    }

    private fun updateHeaderSummarySubtitle(state: ActivityUiState) {
        if (state.hasActiveFilters) {
            binding.tvActivitySummarySubtitle.text = context.resources.getQuantityString(
                R.plurals.activity_summary_filtered,
                state.filteredTransactions.size,
                state.filteredTransactions.size,
                Formatters.formatAmountMinor(state.filteredAmountMinor),
            )
            return
        }

        if (state.todayMatchedCount > 0) {
            val countText = context.resources.getQuantityString(
                R.plurals.summary_payments_count,
                state.todayMatchedCount,
                state.todayMatchedCount,
            )
            binding.tvActivitySummarySubtitle.text = context.getString(
                R.string.activity_summary_today_fmt,
                countText,
                Formatters.formatAmountMinor(state.todayMatchedAmountMinor),
            )
        } else if (state.mergedTransactions.isNotEmpty()) {
            val totalCount = state.mergedTransactions.size
            binding.tvActivitySummarySubtitle.text = context.resources.getQuantityString(
                R.plurals.activity_summary_total,
                totalCount,
                totalCount,
            )
        } else {
            binding.tvActivitySummarySubtitle.setText(R.string.home_no_payments_today)
        }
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
            boundBinding = headerBinding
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

        fun updateSetupBanner(show: Boolean) {
            showSetupBanner = show
            boundBinding?.let(::applyBanners)
        }

        private fun applyBanners(headerBinding: IncludeTransactionsHeaderBinding) {
            headerBinding.cardOfflineBanner.visibility = if (isOffline) View.VISIBLE else View.GONE
            headerBinding.cardSetupBanner.visibility = if (showSetupBanner) View.VISIBLE else View.GONE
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
