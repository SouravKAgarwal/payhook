package com.codily.payhook.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.codily.payhook.AppUpdateInfo
import com.codily.payhook.AppUpdateManager
import com.codily.payhook.DisplayTransaction
import com.codily.payhook.Formatters
import com.codily.payhook.R
import com.codily.payhook.SecurePrefs
import com.codily.payhook.TransactionQueueDb
import com.codily.payhook.databinding.TabHomeBinding
import com.codily.payhook.features.home.HomeUiState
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
    private val onExportLogs: () -> Unit = {},
    private val onTransactionClick: (DisplayTransaction) -> Unit,
    private val onUpdateActionClick: (AppUpdateInfo) -> Unit,
) {

    companion object {
        fun greetingResForHour(hourOfDay: Int): Int {
            return when (hourOfDay) {
                in 5..11 -> R.string.home_greeting_morning
                in 12..16 -> R.string.home_greeting_afternoon
                else -> R.string.home_greeting_evening
            }
        }

        fun greetingForHour(hourOfDay: Int): String {
            return when (hourOfDay) {
                in 5..11 -> "Good morning!"
                in 12..16 -> "Good afternoon!"
                else -> "Good evening!"
            }
        }

        fun formatGreeting(context: Context, hourOfDay: Int, deviceName: String): String {
            val cleanName = deviceName.trim()
            if (cleanName.isEmpty()) {
                return context.getString(greetingResForHour(hourOfDay))
            }
            val baseRes = when (hourOfDay) {
                in 5..11 -> R.string.home_greeting_morning_base
                in 12..16 -> R.string.home_greeting_afternoon_base
                else -> R.string.home_greeting_evening_base
            }
            return context.getString(
                R.string.home_greeting_named_fmt,
                context.getString(baseRes),
                cleanName,
            )
        }
    }

    private var currentUpdate: AppUpdateInfo? = null
    private var dismissedUpdateVersionCode: Long = -1L

    fun bind() {
        binding.cardHomeSetupBanner.setOnClickListener { onJumpToMissingSetup() }
        binding.layoutHomeGreeting.setOnClickListener { onOpenCollect() }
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
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        1,
                    )
                }
                binding.llHomeRecentList.addView(divider)
            }
        }
        binding.tvHomeRecentEmpty.visibility = View.GONE
    }

    fun showOfflineBanner(show: Boolean) {
        if (show) {
            binding.tvHomeLastPayment.text = context.getString(R.string.home_offline_mode)
        }
    }

    fun hideOfflineBanner() {
        // Updated on next render()
    }

    fun setSetupBannerVisible(visible: Boolean) {
        binding.cardHomeSetupBanner.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun render(state: HomeUiState) {
        val hour = LocalTime.now().hour
        binding.tvHomeGreeting.text = formatGreeting(context, hour, state.myDeviceName)
        val hasMerchantProfile = state.merchantPayeeName.isNotBlank() && state.merchantUpiId.isNotBlank()
        when {
            hasMerchantProfile -> {
                binding.tvHomeProfileSubtitle.visibility = View.VISIBLE
                binding.tvHomeProfileSubtitle.text = context.getString(
                    R.string.home_profile_configured_fmt,
                    state.merchantPayeeName,
                    state.merchantUpiId,
                )
            }
            state.isPairedUser && !state.isOwner -> {
                binding.tvHomeProfileSubtitle.visibility = View.GONE
            }
            else -> {
                binding.tvHomeProfileSubtitle.visibility = View.VISIBLE
                binding.tvHomeProfileSubtitle.setText(R.string.home_profile_setup_prompt)
            }
        }

        val todayStart = Formatters.startOfTodayMillis()
        val todayMerged = state.mergedTransactions.filter {
            it.createdAt >= todayStart &&
                it.captureStatus != TransactionQueueDb.CAPTURE_UNMATCHED
        }
        val heroAmountMinor = todayMerged.sumOf { it.amountMinor }
        val heroCount = todayMerged.size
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
        binding.tvHomeLastPayment.text = if (!state.isOnline) {
            context.getString(R.string.home_offline_mode)
        } else if (latestTime != null) {
            context.getString(R.string.home_last_payment_fmt, Formatters.formatTime(latestTime))
        } else {
            context.getString(R.string.home_no_payments_today)
        }

        binding.llHomeRecentList.removeAllViews()
        val recent = state.mergedTransactions.take(5)
        if (recent.isEmpty()) {
            binding.tvHomeRecentEmpty.visibility = View.VISIBLE
            return
        }

        binding.tvHomeRecentEmpty.visibility = View.GONE
        val inflater = LayoutInflater.from(context)
        val fallbackDevice = SecurePrefs.getDeviceName(context)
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

            tvSender.text = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
            val devName = tx.deviceName?.takeIf { it.isNotBlank() } ?: fallbackDevice
            tvMeta.text = context.getString(
                R.string.tx_subtitle_fmt,
                Formatters.formatTime(tx.createdAt),
                devName,
            )
            tvAmount.text = tx.amount?.let {
                context.getString(R.string.home_amount_credit_fmt, Formatters.formatAmount(it))
            } ?: "N/A"
            row.setOnClickListener { onTransactionClick(tx) }
            binding.llHomeRecentList.addView(row)

            if (index < recent.lastIndex) {
                val divider = MaterialDivider(context).apply {
                    dividerColor = outlineColor
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dividerHeightPx,
                    )
                }
                binding.llHomeRecentList.addView(divider)
            }
        }
    }

    fun renderUpdateBanner(info: AppUpdateInfo?, installedVersionCode: Long) {
        currentUpdate = info
        val mandatory = (info != null) && AppUpdateManager.isMandatoryUpdate(installedVersionCode, info)
        if ((info == null) ||
            !AppUpdateManager.isUpdateAvailable(installedVersionCode, info) ||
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

        if (AppUpdateManager.isDownloading()) {
            binding.progressHomeUpdate.visibility = View.VISIBLE
            binding.btnHomeUpdateAction.isEnabled = false
            return
        }

        binding.progressHomeUpdate.visibility = View.GONE
        binding.btnHomeUpdateAction.isEnabled = true
        val cachedApk = AppUpdateManager.getVerifiedCachedApk(context, info)
        if (cachedApk != null) {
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
