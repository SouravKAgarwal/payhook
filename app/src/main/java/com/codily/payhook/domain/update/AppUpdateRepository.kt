package com.codily.payhook.domain.update

import com.codily.payhook.domain.model.AppUpdateInfo
import kotlinx.coroutines.flow.Flow
import java.io.File

/**
 * Observes, checks, downloads, and verifies optional application updates.
 */
interface AppUpdateRepository {
    fun getInstalledVersionCode(): Long

    fun canRequestPackageInstalls(): Boolean

    fun observeUpdates(): Flow<AppUpdateInfo?>

    suspend fun checkForUpdateViaRest(force: Boolean = false): AppUpdateInfo?

    suspend fun isCachedApkVerified(info: AppUpdateInfo): Boolean

    suspend fun getVerifiedCachedApk(info: AppUpdateInfo): File?

    suspend fun downloadAndVerifyApk(
        info: AppUpdateInfo,
        onProgress: (Int) -> Unit,
    ): Result<File>

    fun isDownloading(): Boolean

    suspend fun cleanupOldApks()
}
