package com.codily.payhook.data.repository

import android.content.Context
import com.codily.payhook.SecurePrefs
import com.codily.payhook.domain.preferences.PreferencesRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SecurePreferencesRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : PreferencesRepository {

    private val _preferencesChangedFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    override val preferencesChangedFlow: SharedFlow<Unit> = _preferencesChangedFlow.asSharedFlow()

    override fun getDeviceId(): String = SecurePrefs.getDeviceId(context)

    override fun getDeviceName(): String = SecurePrefs.getDeviceName(context)

    override fun isPairedUserDevice(): Boolean = SecurePrefs.isPairedUserDevice(context)

    override fun isPairedViewerDevice(): Boolean = SecurePrefs.isPairedViewerDevice(context)

    override fun canListenForPayments(): Boolean = SecurePrefs.canListenForPayments(context)

    override fun isListenerPaused(): Boolean = SecurePrefs.isListenerPaused(context)

    override fun setListenerPaused(paused: Boolean) {
        SecurePrefs.setListenerPaused(context, paused)
        notifyChanged()
    }

    override fun isSharedFeedPublishEnabled(): Boolean = SecurePrefs.isSharedFeedPublishEnabled(context)

    override fun setSharedFeedPublishEnabled(enabled: Boolean) {
        SecurePrefs.setSharedFeedPublishEnabled(context, enabled)
        notifyChanged()
    }

    override fun isSmsAntiSpoofEnabled(): Boolean = SecurePrefs.isSmsAntiSpoofEnabled(context)

    override fun setSmsAntiSpoofEnabled(enabled: Boolean) {
        SecurePrefs.setSmsAntiSpoofEnabled(context, enabled)
        notifyChanged()
    }

    override fun isBankSmsEnabled(): Boolean = SecurePrefs.isBankSmsEnabled(context)

    override fun setBankSmsEnabled(enabled: Boolean) {
        SecurePrefs.setBankSmsEnabled(context, enabled)
        notifyChanged()
    }

    override fun isPaymentAlertsEnabled(): Boolean = SecurePrefs.isPaymentNotificationAlertsEnabled(context)

    override fun setPaymentAlertsEnabled(enabled: Boolean) {
        SecurePrefs.setPaymentNotificationAlertsEnabled(context, enabled)
        notifyChanged()
    }

    override fun isSoundboxEnabled(): Boolean = SecurePrefs.isSoundboxEnabled(context)

    override fun setSoundboxEnabled(enabled: Boolean) {
        SecurePrefs.setSoundboxEnabled(context, enabled)
        notifyChanged()
    }

    override fun isBiometricLockEnabled(): Boolean = SecurePrefs.isBiometricLockEnabled(context)

    override fun setBiometricLockEnabled(enabled: Boolean) {
        SecurePrefs.setBiometricLockEnabled(context, enabled)
        notifyChanged()
    }

    override fun getThemeMode(): String = SecurePrefs.getThemeMode(context)

    override fun setThemeMode(mode: String) {
        SecurePrefs.setThemeMode(context, mode)
        com.codily.payhook.core.designsystem.ThemeHelper.applyThemeMode(mode)
        notifyChanged()
    }

    override fun getRetentionDays(): Int = SecurePrefs.getRetentionDays(context)

    override fun setRetentionDays(days: Int) {
        SecurePrefs.setRetentionDays(context, days)
        notifyChanged()
    }

    override fun notifyChanged() {
        _preferencesChangedFlow.tryEmit(Unit)
    }
}
