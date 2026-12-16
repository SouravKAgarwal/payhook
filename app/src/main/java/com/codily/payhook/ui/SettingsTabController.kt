package com.codily.payhook.ui

import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import com.codily.payhook.R
import com.codily.payhook.databinding.TabSystemBinding
import com.google.android.material.materialswitch.MaterialSwitch

class SettingsTabController(
    private val activity: AppCompatActivity,
    private val binding: TabSystemBinding,
    private val canDeviceAuthenticate: () -> Boolean,
    private val onToggleListener: (Boolean) -> Unit,
    private val onToggleBankSms: (Boolean) -> Unit,
    private val onToggleSmsAntiSpoof: (Boolean) -> Unit,
    private val onTogglePaymentAlerts: (Boolean) -> Unit,
    private val onToggleSoundbox: (Boolean) -> Unit,
    private val onBiometricLockToggled: (Boolean) -> Unit,
    private val onThemeModeSelected: (String) -> Unit,
    private val onOpenConnectedDevices: () -> Unit,
    private val onOpenSetupWizard: () -> Unit,
    private val onExportLogs: () -> Unit,
    private val onClearLogs: () -> Unit,
) {

    private var isBindingSwitches = false
    private var isBindingAppearance = false

    fun bind() {
        val alerts = binding.cardSettingsAlerts

        setupSwitchWithDescription(alerts.switchSettingsListener, R.string.switch_listener_desc) { _, isChecked ->
            if (!isBindingSwitches) onToggleListener(isChecked)
        }

        setupSwitchWithDescription(alerts.switchBankSms, R.string.switch_bank_sms_desc) { _, isChecked ->
            if (!isBindingSwitches) onToggleBankSms(isChecked)
        }

        setupSwitchWithDescription(alerts.switchSmsAntiSpoof, R.string.switch_anti_spoof_desc) { _, isChecked ->
            if (!isBindingSwitches) onToggleSmsAntiSpoof(isChecked)
        }

        setupSwitchWithDescription(alerts.switchPaymentAlerts, R.string.switch_payment_alerts_desc) { _, isChecked ->
            if (!isBindingSwitches) onTogglePaymentAlerts(isChecked)
        }

        setupSwitchWithDescription(alerts.switchSoundboxTts, R.string.switch_soundbox_desc) { _, isChecked ->
            if (!isBindingSwitches) onToggleSoundbox(isChecked)
        }

        setupSwitchWithDescription(alerts.switchBiometricLock, R.string.switch_biometric_desc) { _, isChecked ->
            if (isBindingSwitches) return@setupSwitchWithDescription
            if (isChecked && !canDeviceAuthenticate()) {
                setBiometricChecked(checked = false)
                Toast.makeText(
                    activity,
                    "Set up a screen lock or biometric in Android Settings first",
                    Toast.LENGTH_LONG
                ).show()
                return@setupSwitchWithDescription
            }
            onBiometricLockToggled(isChecked)
        }

        binding.chipGroupAppearance.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isBindingAppearance) return@setOnCheckedStateChangeListener
            val mode = when (checkedIds.firstOrNull()) {
                R.id.chipThemeLight -> com.codily.payhook.core.designsystem.ThemeHelper.MODE_LIGHT
                R.id.chipThemeDark -> com.codily.payhook.core.designsystem.ThemeHelper.MODE_DARK
                else -> com.codily.payhook.core.designsystem.ThemeHelper.MODE_SYSTEM
            }
            onThemeModeSelected(mode)
        }

        binding.cardConnectedDevicesEntry.setOnClickListener { onOpenConnectedDevices() }
        binding.rowSetupWizard.setOnClickListener { onOpenSetupWizard() }
        binding.rowExportLogs.setOnClickListener { onExportLogs() }
        binding.rowClearLogs.setOnClickListener { onClearLogs() }

        bindAppVersion()
        updateAllSwitchStateDescriptions()
    }

    private fun bindAppVersion() {
        try {
            val pkgInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
            val versionName = pkgInfo.versionName ?: "1.1.000"
            binding.tvSettingsAppVersion.text = activity.getString(
                R.string.settings_app_version_fmt,
                versionName,
            )
        } catch (_: Exception) {
        }
    }

    private fun setupSwitchWithDescription(
        switch: MaterialSwitch,
        descResId: Int,
        listener: (MaterialSwitch, Boolean) -> Unit,
    ) {
        switch.setOnCheckedChangeListener { _, isChecked ->
            listener(switch, isChecked)
            updateSwitchStateDescription(switch, descResId, isChecked)
        }
    }

    private fun updateSwitchStateDescription(
        switch: MaterialSwitch,
        descResId: Int,
        isChecked: Boolean,
    ) {
        val stateDesc = activity.getString(descResId)
        val fullDesc = if (isChecked) "$stateDesc, on" else "$stateDesc, off"
        ViewCompat.setStateDescription(switch, fullDesc)
    }

    private fun updateAllSwitchStateDescriptions() {
        val alerts = binding.cardSettingsAlerts
        updateSwitchStateDescription(alerts.switchSettingsListener, R.string.switch_listener_desc, alerts.switchSettingsListener.isChecked)
        updateSwitchStateDescription(alerts.switchBankSms, R.string.switch_bank_sms_desc, alerts.switchBankSms.isChecked)
        updateSwitchStateDescription(alerts.switchSmsAntiSpoof, R.string.switch_anti_spoof_desc, alerts.switchSmsAntiSpoof.isChecked)
        updateSwitchStateDescription(alerts.switchPaymentAlerts, R.string.switch_payment_alerts_desc, alerts.switchPaymentAlerts.isChecked)
        updateSwitchStateDescription(alerts.switchSoundboxTts, R.string.switch_soundbox_desc, alerts.switchSoundboxTts.isChecked)
        updateSwitchStateDescription(alerts.switchBiometricLock, R.string.switch_biometric_desc, alerts.switchBiometricLock.isChecked)
    }

    fun bindInitialPreferences(
        smsAntiSpoof: Boolean,
        bankSmsEnabled: Boolean,
        paymentAlertsEnabled: Boolean,
        soundboxEnabled: Boolean,
        biometricLock: Boolean,
        themeMode: String = com.codily.payhook.core.designsystem.ThemeHelper.MODE_SYSTEM,
    ) {
        syncAlertPreferences(
            smsAntiSpoof = smsAntiSpoof,
            bankSmsEnabled = bankSmsEnabled,
            paymentAlertsEnabled = paymentAlertsEnabled,
            soundboxEnabled = soundboxEnabled,
            biometricLock = biometricLock,
        )
        syncThemeSelection(themeMode)
    }

    fun syncAlertPreferences(
        smsAntiSpoof: Boolean,
        bankSmsEnabled: Boolean,
        paymentAlertsEnabled: Boolean,
        soundboxEnabled: Boolean,
        biometricLock: Boolean,
    ) {
        val alerts = binding.cardSettingsAlerts
        isBindingSwitches = true
        if (alerts.switchSmsAntiSpoof.isChecked != smsAntiSpoof) {
            alerts.switchSmsAntiSpoof.isChecked = smsAntiSpoof
        }
        if (alerts.switchBankSms.isChecked != bankSmsEnabled) {
            alerts.switchBankSms.isChecked = bankSmsEnabled
        }
        if (alerts.switchPaymentAlerts.isChecked != paymentAlertsEnabled) {
            alerts.switchPaymentAlerts.isChecked = paymentAlertsEnabled
        }
        if (alerts.switchSoundboxTts.isChecked != soundboxEnabled) {
            alerts.switchSoundboxTts.isChecked = soundboxEnabled
        }
        if (alerts.switchBiometricLock.isChecked != biometricLock) {
            alerts.switchBiometricLock.isChecked = biometricLock
        }
        isBindingSwitches = false
        updateAllSwitchStateDescriptions()
    }

    fun syncThemeSelection(themeMode: String) {
        val targetId = when (com.codily.payhook.core.designsystem.ThemeHelper.normalizeMode(themeMode)) {
            com.codily.payhook.core.designsystem.ThemeHelper.MODE_LIGHT -> R.id.chipThemeLight
            com.codily.payhook.core.designsystem.ThemeHelper.MODE_DARK -> R.id.chipThemeDark
            else -> R.id.chipThemeSystem
        }
        if (binding.chipGroupAppearance.checkedChipId != targetId) {
            isBindingAppearance = true
            binding.chipGroupAppearance.check(targetId)
            isBindingAppearance = false
        }
    }

    fun setBiometricChecked(checked: Boolean) {
        isBindingSwitches = true
        binding.cardSettingsAlerts.switchBiometricLock.isChecked = checked
        isBindingSwitches = false
        updateSwitchStateDescription(
            binding.cardSettingsAlerts.switchBiometricLock,
            R.string.switch_biometric_desc,
            checked
        )
    }

    fun syncListenerSwitch(checked: Boolean) {
        isBindingSwitches = true
        binding.cardSettingsAlerts.switchSettingsListener.isChecked = checked
        isBindingSwitches = false
        updateSwitchStateDescription(
            binding.cardSettingsAlerts.switchSettingsListener,
            R.string.switch_listener_desc,
            checked
        )
    }

    fun updateRoleUi(canListen: Boolean) {
        val alerts = binding.cardSettingsAlerts

        val alertsVis = if (canListen) View.VISIBLE else View.GONE
        alerts.rowSettingsUpiAlerts.visibility = alertsVis
        alerts.divSettingsUpiSms.visibility = alertsVis
        alerts.rowSettingsBankSms.visibility = alertsVis
        alerts.divSettingsSmsSpoof.visibility = alertsVis
        alerts.rowSettingsSmsAntiSpoof.visibility = alertsVis
        alerts.divSettingsSpoofBio.visibility = alertsVis
    }

    fun updateDevicesSubtitle(isOwner: Boolean, isPairedUser: Boolean, totalActive: Int) {
        binding.tvSettingsDevicesSub.text = if (!isOwner && isPairedUser) {
            activity.getString(R.string.devices_paired_store)
        } else {
            val count = maxOf(1, totalActive)
            activity.resources.getQuantityString(R.plurals.settings_devices_synced, count, count)
        }
    }

    fun destroy() = Unit
}
