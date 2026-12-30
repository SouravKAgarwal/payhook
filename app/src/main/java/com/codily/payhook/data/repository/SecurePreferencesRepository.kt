package com.codily.payhook.data.repository

import com.codily.payhook.data.local.prefs.SecurePreferencesStore
import com.codily.payhook.domain.preferences.PreferencesRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SecurePreferencesRepository @Inject constructor(
    private val store: SecurePreferencesStore,
) : PreferencesRepository {

    private val _preferencesChangedFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    override val preferencesChangedFlow: SharedFlow<Unit> = _preferencesChangedFlow.asSharedFlow()

    override fun getDeviceId(): String = store.getDeviceId()

    override fun setDeviceId(deviceId: String) {
        store.setDeviceId(deviceId)
        notifyChanged()
    }

    override fun getDeviceName(): String = store.getDeviceName()

    override fun setDeviceName(name: String) {
        store.setDeviceName(name)
        notifyChanged()
    }

    override fun getPairedDeviceRole(): String = store.getPairedDeviceRole()

    override fun setPairedDeviceRole(role: String) {
        store.setPairedDeviceRole(role)
        notifyChanged()
    }

    override fun getAdminUid(): String? = store.getAdminUid()

    override fun setAdminUid(uid: String) {
        store.setAdminUid(uid)
        notifyChanged()
    }

    override fun getPairedOwnerUid(): String = store.getPairedOwnerUid()

    override fun setPairedOwnerUid(ownerUid: String) {
        store.setPairedOwnerUid(ownerUid)
        notifyChanged()
    }

    override fun isPairedRelayDevice(): Boolean = store.isPairedRelayDevice()

    override fun isPairedUserDevice(): Boolean = store.isPairedUserDevice()

    override fun isPairedViewerDevice(): Boolean = store.isPairedViewerDevice()

    override fun canListenForPayments(): Boolean = store.canListenForPayments()

    override fun clearPairing() {
        store.clearPairing()
        notifyChanged()
    }

    override fun isOnboardingComplete(): Boolean = store.isOnboardingComplete()

    override fun setOnboardingComplete(complete: Boolean) {
        store.setOnboardingComplete(complete)
    }

    override fun isListenerPaused(): Boolean = store.isListenerPaused()

    override fun setListenerPaused(paused: Boolean) {
        store.setListenerPaused(paused)
        notifyChanged()
    }

    override fun isSharedFeedPublishEnabled(): Boolean = store.isSharedFeedPublishEnabled()

    override fun setSharedFeedPublishEnabled(enabled: Boolean) {
        store.setSharedFeedPublishEnabled(enabled)
        notifyChanged()
    }

    override fun isSmsAntiSpoofEnabled(): Boolean = store.isSmsAntiSpoofEnabled()

    override fun setSmsAntiSpoofEnabled(enabled: Boolean) {
        store.setSmsAntiSpoofEnabled(enabled)
        notifyChanged()
    }

    override fun isBankSmsEnabled(): Boolean = store.isBankSmsEnabled()

    override fun setBankSmsEnabled(enabled: Boolean) {
        store.setBankSmsEnabled(enabled)
        notifyChanged()
    }

    override fun isPaymentAlertsEnabled(): Boolean = store.isPaymentAlertsEnabled()

    override fun setPaymentAlertsEnabled(enabled: Boolean) {
        store.setPaymentAlertsEnabled(enabled)
        notifyChanged()
    }

    override fun isSoundboxEnabled(): Boolean = store.isSoundboxEnabled()

    override fun setSoundboxEnabled(enabled: Boolean) {
        store.setSoundboxEnabled(enabled)
        notifyChanged()
    }

    override fun isBiometricLockEnabled(): Boolean = store.isBiometricLockEnabled()

    override fun setBiometricLockEnabled(enabled: Boolean) {
        store.setBiometricLockEnabled(enabled)
        notifyChanged()
    }

    override fun getThemeMode(): String = store.getThemeMode()

    override fun setThemeMode(mode: String) {
        store.setThemeMode(mode)
        notifyChanged()
    }

    override fun getLastNotifiedUpdateVersionCode(): Long = store.getLastNotifiedUpdateVersionCode()

    override fun setLastNotifiedUpdateVersionCode(versionCode: Long) {
        store.setLastNotifiedUpdateVersionCode(versionCode)
    }

    override fun notifyChanged() {
        _preferencesChangedFlow.tryEmit(Unit)
    }
}
