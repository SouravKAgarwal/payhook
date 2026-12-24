package com.codily.payhook.domain.sdui

import kotlinx.coroutines.flow.StateFlow

enum class SduiSource {
    BUNDLED,
    CACHED,
    REMOTE,
}

data class SduiSyncState(
    val source: SduiSource = SduiSource.BUNDLED,
    val bundleVersion: Long = 1L,
    val lastSyncedAt: Long = 0L,
    val lastError: String? = null,
)

interface SduiRepository {
    val activeBundle: StateFlow<SduiBundle>
    val syncState: StateFlow<SduiSyncState>
    fun startObserving()
    suspend fun refreshFromRest(force: Boolean = false)
}
