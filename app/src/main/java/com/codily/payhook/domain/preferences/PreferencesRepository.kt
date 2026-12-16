package com.codily.payhook.domain.preferences

import kotlinx.coroutines.flow.Flow

/**
 * Exposes device identity, role capabilities, and user preferences behind an injectable boundary.
 */
interface PreferencesRepository {
    val preferencesChangedFlow: Flow<Unit>

    fun getDeviceId(): String

    fun getDeviceName(): String

    fun isPairedUserDevice(): Boolean

    fun isPairedViewerDevice(): Boolean

    fun canListenForPayments(): Boolean

    fun isListenerPaused(): Boolean

    fun setListenerPaused(paused: Boolean)

    fun isSharedFeedPublishEnabled(): Boolean

    fun setSharedFeedPublishEnabled(enabled: Boolean)

    fun isSmsAntiSpoofEnabled(): Boolean

    fun setSmsAntiSpoofEnabled(enabled: Boolean)

    fun isBankSmsEnabled(): Boolean

    fun setBankSmsEnabled(enabled: Boolean)

    fun isPaymentAlertsEnabled(): Boolean

    fun setPaymentAlertsEnabled(enabled: Boolean)

    fun isSoundboxEnabled(): Boolean

    fun setSoundboxEnabled(enabled: Boolean)

    fun isBiometricLockEnabled(): Boolean

    fun setBiometricLockEnabled(enabled: Boolean)

    fun getThemeMode(): String

    fun setThemeMode(mode: String)

    fun getRetentionDays(): Int = 30

    fun setRetentionDays(days: Int) {}

    fun notifyChanged()
}
