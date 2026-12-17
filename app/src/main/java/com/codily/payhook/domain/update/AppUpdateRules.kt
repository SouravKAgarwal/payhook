package com.codily.payhook.domain.update

import com.codily.payhook.domain.model.AppUpdateInfo
import java.net.URI
import java.util.Locale

/**
 * Pure validation and version-comparison rules for optional self-hosted APK updates.
 */
object AppUpdateRules {

    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")

    fun isValidApkUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        return trimmed.isNotEmpty() && try {
            val uri = URI(trimmed)
            uri.scheme.equals("https", ignoreCase = true) &&
                !uri.host.isNullOrBlank() &&
                uri.userInfo.isNullOrEmpty()
        } catch (_: Exception) {
            false
        }
    }

    fun buildUpdateMetadataUrl(rawDatabaseUrl: String?): String? {
        val trimmed = rawDatabaseUrl?.trim()?.trimEnd('/') ?: return null
        if (!isValidApkUrl(trimmed)) return null
        return "$trimmed/app_config/update.json"
    }

    fun isValidSha256(hex: String): Boolean {
        return SHA256_REGEX.matches(hex.trim())
    }

    fun isUpdateAvailable(installedVersionCode: Long, remote: AppUpdateInfo): Boolean {
        return (remote.latestVersionCode > installedVersionCode) &&
            remote.latestVersionName.isNotBlank() &&
            isValidApkUrl(remote.apkUrl) &&
            isValidSha256(remote.sha256)
    }

    fun isMandatoryUpdate(installedVersionCode: Long, remote: AppUpdateInfo): Boolean {
        return isUpdateAvailable(installedVersionCode, remote) &&
            (remote.minSupportedVersionCode > installedVersionCode)
    }

    fun buildValidatedUpdateInfo(
        versionCode: Long?,
        versionName: String,
        minSupported: Long,
        apkUrl: String,
        sha256: String,
        releaseNotes: String,
    ): AppUpdateInfo? {
        if ((versionCode == null) || (versionCode <= 0L)) return null
        if (versionName.isBlank()) return null
        if (!isValidApkUrl(apkUrl)) return null
        if (!isValidSha256(sha256)) return null

        return AppUpdateInfo(
            latestVersionCode = versionCode,
            latestVersionName = versionName,
            minSupportedVersionCode = minSupported,
            apkUrl = apkUrl,
            sha256 = sha256.lowercase(Locale.US),
            releaseNotes = releaseNotes,
        )
    }
}
