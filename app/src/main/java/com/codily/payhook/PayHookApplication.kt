package com.codily.payhook

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.domain.preferences.PreferencesRepository
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * Application entry point configured with Hilt dependency injection and Hilt-backed WorkManager.
 */
@HiltAndroidApp
class PayHookApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        ThemeHelper.applyThemeMode(preferencesRepository.getThemeMode())
    }
}
