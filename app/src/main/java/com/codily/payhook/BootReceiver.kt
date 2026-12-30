package com.codily.payhook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.codily.payhook.core.security.PermissionHelper
import com.codily.payhook.data.sync.FirebaseSyncScheduler
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.preferences.PreferencesRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Restores background monitoring and pending cloud sync after device reboot or app update.
 */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var ecosystemCoordinator: EcosystemCoordinator

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null) return
        val action = intent?.action ?: return
        if ((action != Intent.ACTION_BOOT_COMPLETED) &&
            (action != Intent.ACTION_MY_PACKAGE_REPLACED)
        ) {
            return
        }

        if (authRepository.getActiveEcosystemOwnerUid() == null) return
        if (preferencesRepository.isOnboardingComplete()) {
            ecosystemCoordinator.startIfNeeded()
        }

        if (PermissionHelper.shouldRunKeepAliveService(context, preferencesRepository)) {
            PermissionHelper.startKeepAliveServiceSafely(context)
        }

        FirebaseSyncScheduler.enqueuePendingSync(
            context = context,
            publishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
        )
    }
}
