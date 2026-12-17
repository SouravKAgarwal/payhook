package com.codily.payhook.features.settings

import android.content.res.ColorStateList
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.widget.TextViewCompat
import com.codily.payhook.R
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.databinding.TabSystemBinding
import com.google.android.material.color.MaterialColors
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
    private val onOpenCapturePermissions: () -> Unit,
    private val onOpenSetupWizard: () -> Unit,
    private val onExportLogs: () -> Unit,
    private val onClearLogs: () -> Unit,
) {
    private var isBindingSwitches = false
    private var selectedThemeMode: String = ThemeHelper.MODE_SYSTEM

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

        setupSwitchWithDescription(alerts.switchBiometricLock, R.string.switch_biometric_desc) { switchView, isChecked ->
            if (!isBindingSwitches) {
                if (isChecked && !canDeviceAuthenticate()) {
                    Toast.makeText(
                        activity,
                        "Set up a device screen lock (PIN/Biometric) first",
                        Toast.LENGTH_LONG,
                    ).show()
                    isBindingSwitches = true
                    switchView.isChecked = false
                    updateSwitchStateDescription(switchView, R.string.switch_biometric_desc, false)
                    isBindingSwitches = false
                } else {
                    onBiometricLockToggled(isChecked)
                }
            }
        }

        binding.segThemeSystem.setOnClickListener { selectThemeMode(ThemeHelper.MODE_SYSTEM) }
        binding.segThemeLight.setOnClickListener { selectThemeMode(ThemeHelper.MODE_LIGHT) }
        binding.segThemeDark.setOnClickListener { selectThemeMode(ThemeHelper.MODE_DARK) }

        binding.cardConnectedDevicesEntry.setOnClickListener { onOpenConnectedDevices() }
        binding.rowCapturePermissions.setOnClickListener { onOpenCapturePermissions() }
        binding.rowSetupWizard.setOnClickListener { onOpenSetupWizard() }
        binding.rowExportLogs.setOnClickListener { onExportLogs() }
        binding.rowClearLogs.setOnClickListener { onClearLogs() }
    }

    private fun selectThemeMode(mode: String) {
        if (selectedThemeMode == mode) return
        syncThemeSelection(mode)
        onThemeModeSelected(mode)
    }

    fun bindAppVersion(versionName: String) {
        val resolved = versionName.ifBlank { "1.1.000" }
        binding.tvSettingsAppVersion.text = activity.getString(
            R.string.settings_app_version_fmt,
            resolved,
        )
    }

    private fun setupSwitchWithDescription(
        switchView: MaterialSwitch,
        labelRes: Int,
        onCheckedChanged: (MaterialSwitch, Boolean) -> Unit,
    ) {
        updateSwitchStateDescription(switchView, labelRes, switchView.isChecked)
        switchView.setOnCheckedChangeListener { _, isChecked ->
            updateSwitchStateDescription(switchView, labelRes, isChecked)
            onCheckedChanged(switchView, isChecked)
        }
    }

    private fun updateSwitchStateDescription(
        switchView: MaterialSwitch,
        labelRes: Int,
        isChecked: Boolean,
    ) {
        val stateLabel = if (isChecked) "enabled" else "disabled"
        ViewCompat.setStateDescription(switchView, "${activity.getString(labelRes)}, $stateLabel")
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
        themeMode: String,
    ) {
        isBindingSwitches = true
        val alerts = binding.cardSettingsAlerts
        alerts.switchSmsAntiSpoof.isChecked = smsAntiSpoof
        alerts.switchBankSms.isChecked = bankSmsEnabled
        alerts.switchPaymentAlerts.isChecked = paymentAlertsEnabled
        alerts.switchSoundboxTts.isChecked = soundboxEnabled
        alerts.switchBiometricLock.isChecked = biometricLock
        isBindingSwitches = false
        updateAllSwitchStateDescriptions()
        syncThemeSelection(themeMode)
    }

    fun syncAlertPreferences(
        smsAntiSpoof: Boolean,
        bankSmsEnabled: Boolean,
        paymentAlertsEnabled: Boolean,
        soundboxEnabled: Boolean,
        biometricLock: Boolean,
    ) {
        isBindingSwitches = true
        val alerts = binding.cardSettingsAlerts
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
        val normalized = ThemeHelper.normalizeMode(themeMode)
        selectedThemeMode = normalized

        val activeColor = MaterialColors.getColor(
            binding.layoutAppearanceSegments,
            com.google.android.material.R.attr.colorOnPrimaryContainer,
        )
        val inactiveColor = MaterialColors.getColor(
            binding.layoutAppearanceSegments,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
        )

        applySegmentVisualState(
            segment = binding.segThemeSystem,
            labelRes = R.string.appearance_system,
            selected = normalized == ThemeHelper.MODE_SYSTEM,
            activeColor = activeColor,
            inactiveColor = inactiveColor,
        )
        applySegmentVisualState(
            segment = binding.segThemeLight,
            labelRes = R.string.appearance_light,
            selected = normalized == ThemeHelper.MODE_LIGHT,
            activeColor = activeColor,
            inactiveColor = inactiveColor,
        )
        applySegmentVisualState(
            segment = binding.segThemeDark,
            labelRes = R.string.appearance_dark,
            selected = normalized == ThemeHelper.MODE_DARK,
            activeColor = activeColor,
            inactiveColor = inactiveColor,
        )
    }

    private fun applySegmentVisualState(
        segment: TextView,
        labelRes: Int,
        selected: Boolean,
        activeColor: Int,
        inactiveColor: Int,
    ) {
        segment.isSelected = selected
        if (selected) {
            segment.setBackgroundResource(R.drawable.bg_segment_active)
        } else {
            segment.background = null
        }
        val tint = if (selected) activeColor else inactiveColor
        segment.setTextColor(tint)
        TextViewCompat.setCompoundDrawableTintList(segment, ColorStateList.valueOf(tint))
        val name = activity.getString(labelRes)
        ViewCompat.setStateDescription(segment, if (selected) "$name, selected" else name)
    }

    fun setBiometricChecked(checked: Boolean) {
        isBindingSwitches = true
        binding.cardSettingsAlerts.switchBiometricLock.isChecked = checked
        updateSwitchStateDescription(
            binding.cardSettingsAlerts.switchBiometricLock,
            R.string.switch_biometric_desc,
            checked,
        )
        isBindingSwitches = false
    }

    fun syncListenerSwitch(checked: Boolean) {
        isBindingSwitches = true
        binding.cardSettingsAlerts.switchSettingsListener.isChecked = checked
        updateSwitchStateDescription(
            binding.cardSettingsAlerts.switchSettingsListener,
            R.string.switch_listener_desc,
            checked,
        )
        isBindingSwitches = false
    }

    fun updateRoleUi(canListen: Boolean) {
        val alerts = binding.cardSettingsAlerts
        val alertsVis = if (canListen) View.VISIBLE else View.GONE
        alerts.root.visibility = View.VISIBLE
        alerts.rowSettingsUpiAlerts.visibility = alertsVis
        alerts.divSettingsUpiSms.visibility = alertsVis
        alerts.rowSettingsBankSms.visibility = alertsVis
        alerts.divSettingsSmsSpoof.visibility = alertsVis
        alerts.rowSettingsSmsAntiSpoof.visibility = alertsVis
        alerts.divSettingsSpoofBio.visibility = alertsVis

        binding.rowCapturePermissions.visibility = alertsVis
        binding.divPermissionsSetup.visibility = alertsVis
    }

    fun updateDevicesSubtitle(isOwner: Boolean, isPairedUser: Boolean, deviceCount: Int) {
        binding.tvSettingsDevicesSub.text = if (!isOwner && isPairedUser) {
            activity.getString(R.string.devices_paired_store)
        } else {
            val count = maxOf(1, deviceCount)
            activity.resources.getQuantityString(R.plurals.settings_devices_synced, count, count)
        }
    }
}
