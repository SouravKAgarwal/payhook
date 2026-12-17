package com.codily.payhook.features.home

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.databinding.TabHomeBinding
import com.codily.payhook.domain.model.AppUpdateInfo
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.update.AppUpdateRules
import com.google.android.material.color.MaterialColors
import com.google.android.material.divider.MaterialDivider
import java.time.LocalTime

class HomeTabController(
    private val context: Context,
    private val binding: TabHomeBinding,
    private val onJumpToMissingSetup: () -> Unit,
    private val onNavigateTab: (Int) -> Unit,
    private val onOpenConnectedDevices: () -> Unit,
    private val onOpenCollect: () -> Unit,
    private val onExportLogs: () -> Unit,
    private val onTransactionClick: (DisplayTransaction) -> Unit,
    private val onUpdateActionClick: (AppUpdateInfo) -> Unit,
) {
    companion object {
        fun formatGreeting(
            context: Context,
            hourOfDay: Int,
            deviceName: String,
        ): String {
            val baseRes = when (hourOfDay) {
                in 5..11 -> R.string.home_greeting_morning_base
                in 12..16 -> R.string.home_greeting_afternoon_base
                else -> R.string.home_greeting_evening_base
            }
            val base = context.getString(baseRes)
            val trimmedName = deviceName.trim()
            return if (trimmedName.isNotEmpty()) {
                context.getString(R.string.home_greeting_named_fmt, base, trimmedName)
            } else {
                base
            }
        }
    }

    private var currentUpdate: AppUpdateInfo? = null
    private var dismissedUpdateVersionCode: Long = -1L
    private var lastRecentRowsKey: List<String>? = null

    fun bind() {
        binding.cardHomeSetupBanner.setOnClickListener { onJumpToMissingSetup() }
        binding.btnHomeUpdateAction.setOnClickListener {
            currentUpdate?.let { onUpdateActionClick(it) }
        }
        binding.btnHomeUpdateDismiss.setOnClickListener {
            currentUpdate?.let { dismissedUpdateVersionCode = it.latestVersionCode }
            binding.cardHomeUpdateBanner.visibility = View.GONE
        }

        binding.btnHomeViewAll.setOnClickListener { onNavigateTab(R.id.nav_transactions) }
        binding.qaPayments.setOnClickListener { onNavigateTab(R.id.nav_transactions) }
        binding.qaCollect.setOnClickListener { onOpenCollect() }
        binding.qaDevices.setOnClickListener { onOpenConnectedDevices() }
        binding.qaExport.setOnClickListener { onExportLogs() }
        binding.llHomeSeeAll.setOnClickListener { onNavigateTab(R.id.nav_transactions) }
    }

    fun showLoading() {
        lastRecentRowsKey = null
        binding.llHomeRecentList.removeAllViews()
        val inflater = LayoutInflater.from(context)
        for (i in 0 until 5) {
            val skeleton = inflater.inflate(R.layout.item_home_recent_skeleton, binding.llHomeRecentList, false)
            binding.llHomeRecentList.addView(skeleton)
            if (i < 4) {
                val divider = MaterialDivider(context).apply {
                    dividerColor = MaterialColors.getColor(
                        binding.llHomeRecentList,
                        com.google.android.material.R.attr.colorOutlineVariant,
                    )
                    dividerThickness = context.resources.displayMetrics.density.toInt().coerceAtLeast(1)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                }
                binding.llHomeRecentList.addView(divider)
            }
        }
        binding.tvHomeRecentEmpty.visibility = View.GONE
    }

    fun showOfflineBanner(isOffline: Boolean) {
        if (isOffline) {
            binding.tvHomeLastPayment.text = context.getString(R.string.home_offline_mode)
        }
    }

    fun setSetupBannerVisible(visible: Boolean) {
        binding.cardHomeSetupBanner.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun render(state: HomeUiState) {
        val hour = LocalTime.now().hour
        binding.tvHomeGreeting.text = formatGreeting(context, hour, state.myDeviceName)

        val todayStart = Formatters.startOfTodayMillis()
        var heroAmountMinor = 0L
        var heroCount = 0
        for (tx in state.mergedTransactions) {
            if ((tx.createdAt >= todayStart) && (tx.captureStatus != TransactionStatus.CAPTURE_UNMATCHED)) {
                heroAmountMinor += tx.amountMinor
                heroCount++
            }
        }

        binding.tvHomeCollectionAmount.text = context.getString(
            R.string.tx_amount_fmt,
            Formatters.formatAmountMinor(heroAmountMinor),
        )
        binding.tvHomePaymentsCount.text = context.resources.getQuantityString(
            R.plurals.summary_payments_count,
            heroCount,
            heroCount,
        )

        val latestTime = state.mergedTransactions.firstOrNull()?.createdAt
        binding.tvHomeLastPayment.text = when {
            !state.isOnline -> context.getString(R.string.home_offline_mode)
            latestTime != null -> context.getString(R.string.home_last_payment_fmt, Formatters.formatTime(latestTime))
            else -> context.getString(R.string.home_no_payments_today)
        }

        val recent = state.mergedTransactions.take(5)
        if (recent.isEmpty()) {
            if (lastRecentRowsKey != emptyList<String>()) {
                lastRecentRowsKey = emptyList()
                binding.llHomeRecentList.removeAllViews()
            }
            binding.tvHomeRecentEmpty.visibility = View.VISIBLE
            return
        }

        binding.tvHomeRecentEmpty.visibility = View.GONE
        val newKeys = recent.map { tx ->
            val dateLabel = Formatters.formatRelativeDate(tx.createdAt)
            "${tx.stableId}|${tx.senderName.orEmpty()}|${tx.amountMinor}|${tx.createdAt}|$dateLabel"
        }
        if (newKeys == lastRecentRowsKey) {
            return
        }
        lastRecentRowsKey = newKeys

        binding.llHomeRecentList.removeAllViews()
        val inflater = LayoutInflater.from(context)
        val outlineColor = MaterialColors.getColor(
            binding.llHomeRecentList,
            com.google.android.material.R.attr.colorOutlineVariant,
        )
        val dividerHeightPx = context.resources.displayMetrics.density.toInt().coerceAtLeast(1)

        recent.forEachIndexed { index, tx ->
            val row = inflater.inflate(R.layout.item_home_recent_payment, binding.llHomeRecentList, false)
            val tvSender = row.findViewById<TextView>(R.id.tvRecentSender)
            val tvMeta = row.findViewById<TextView>(R.id.tvRecentMeta)
            val tvAmount = row.findViewById<TextView>(R.id.tvRecentAmount)

            tvSender.text = tx.senderName?.takeIf { it.isNotBlank() } ?: "Customer"
            tvMeta.text = context.getString(
                R.string.tx_subtitle_fmt,
                Formatters.formatRelativeDate(tx.createdAt),
                Formatters.formatTime(tx.createdAt),
            )
            tvAmount.text = tx.amount?.let {
                context.getString(R.string.home_amount_credit_fmt, Formatters.formatAmount(it))
            } ?: "—"

            row.setOnClickListener { onTransactionClick(tx) }
            binding.llHomeRecentList.addView(row)

            if (index < recent.lastIndex) {
                val divider = MaterialDivider(context).apply {
                    dividerColor = outlineColor
                    dividerThickness = dividerHeightPx
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                }
                binding.llHomeRecentList.addView(divider)
            }
        }
    }

    fun renderUpdateBanner(
        info: AppUpdateInfo?,
        installedVersionCode: Long,
        isDownloading: Boolean,
    ) {
        currentUpdate = info
        val mandatory = (info != null) && AppUpdateRules.isMandatoryUpdate(installedVersionCode, info)
        if ((info == null) ||
            !AppUpdateRules.isUpdateAvailable(installedVersionCode, info) ||
            (!mandatory && (dismissedUpdateVersionCode == info.latestVersionCode))
        ) {
            binding.cardHomeUpdateBanner.visibility = View.GONE
            return
        }

        binding.cardHomeUpdateBanner.visibility = View.VISIBLE
        binding.btnHomeUpdateDismiss.visibility = if (mandatory) View.GONE else View.VISIBLE
        binding.tvHomeUpdateTitle.text = context.getString(
            if (mandatory) R.string.update_required_fmt else R.string.update_available_fmt,
            info.latestVersionName,
        )

        if (isDownloading) {
            binding.progressHomeUpdate.visibility = View.VISIBLE
            binding.btnHomeUpdateAction.isEnabled = false
            return
        }

        binding.progressHomeUpdate.visibility = View.GONE
        binding.btnHomeUpdateAction.isEnabled = true
        if (info.isCachedApkReady) {
            binding.tvHomeUpdateSubtitle.setText(R.string.update_ready_to_install)
            binding.btnHomeUpdateAction.setText(R.string.btn_install_now)
        } else {
            binding.tvHomeUpdateSubtitle.text = info.releaseNotes.ifBlank {
                context.getString(R.string.update_default_notes)
            }
            binding.btnHomeUpdateAction.setText(R.string.btn_update_now)
        }
    }

    fun showDownloadProgress(pct: Int) {
        binding.btnHomeUpdateAction.isEnabled = false
        binding.progressHomeUpdate.visibility = View.VISIBLE
        binding.progressHomeUpdate.isIndeterminate = false
        binding.progressHomeUpdate.progress = pct
        binding.tvHomeUpdateSubtitle.text = if (pct >= 99) {
            context.getString(R.string.update_verifying)
        } else {
            context.getString(R.string.update_downloading_fmt, pct)
        }
    }

    fun showDownloadReady() {
        binding.progressHomeUpdate.visibility = View.GONE
        binding.btnHomeUpdateAction.isEnabled = true
        binding.btnHomeUpdateAction.setText(R.string.btn_install_now)
        binding.tvHomeUpdateSubtitle.setText(R.string.update_ready_to_install)
    }

    fun showDownloadError(message: String?) {
        binding.progressHomeUpdate.visibility = View.GONE
        binding.btnHomeUpdateAction.isEnabled = true
        binding.btnHomeUpdateAction.setText(R.string.btn_retry_update)
        binding.tvHomeUpdateSubtitle.text = message ?: context.getString(R.string.update_failed_retry)
    }
}
