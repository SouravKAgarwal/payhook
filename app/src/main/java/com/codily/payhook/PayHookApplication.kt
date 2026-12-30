package com.codily.payhook

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.preferences.PreferencesRepository
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * Application entry point configured with Hilt dependency injection and Hilt-backed WorkManager.
 * Non-capture UI work (such as SDUI polling) is deferred to Activity entry points.
 */
@HiltAndroidApp
class PayHookApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var ecosystemCoordinator: Lazy<EcosystemCoordinator>

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        if (preferencesRepository.isOnboardingComplete() && authRepository.getActiveEcosystemOwnerUid() != null) {
            ecosystemCoordinator.get().startIfNeeded()
        }
    }
}
