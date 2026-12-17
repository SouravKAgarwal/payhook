package com.codily.payhook.domain.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateRulesTest {

    @Test
    fun `update rules require https url without credentials and valid sha256`() {
        val validHash = "a".repeat(64)
        assertTrue(AppUpdateRules.isValidApkUrl("https://cdn.codily.dev/payhook.apk"))
        assertFalse(AppUpdateRules.isValidApkUrl("http://cdn.codily.dev/payhook.apk"))
        assertFalse(AppUpdateRules.isValidApkUrl("https://user:pass@cdn.codily.dev/payhook.apk"))

        assertTrue(AppUpdateRules.isValidSha256(validHash.uppercase()))
        assertFalse(AppUpdateRules.isValidSha256("not-a-hash"))

        assertEquals(
            "https://demo-default-rtdb.firebaseio.com/app_config/update.json",
            AppUpdateRules.buildUpdateMetadataUrl("https://demo-default-rtdb.firebaseio.com/"),
        )
        assertNull(AppUpdateRules.buildUpdateMetadataUrl("http://insecure.local"))
    }

    @Test
    fun `update availability and mandatory flag follow versionCode thresholds`() {
        val info = AppUpdateRules.buildValidatedUpdateInfo(
            versionCode = 120L,
            versionName = "2.5.0",
            minSupported = 110L,
            apkUrl = "https://github.com/codily/payhook/releases/download/v2.5.0/app.apk",
            sha256 = "B".repeat(64),
            releaseNotes = "Bug fixes",
        )
        assertNotNull(info)
        val nonNull = info!!

        assertTrue(AppUpdateRules.isUpdateAvailable(installedVersionCode = 115L, remote = nonNull))
        assertFalse(AppUpdateRules.isMandatoryUpdate(installedVersionCode = 115L, remote = nonNull))

        assertTrue(AppUpdateRules.isUpdateAvailable(installedVersionCode = 100L, remote = nonNull))
        assertTrue(AppUpdateRules.isMandatoryUpdate(installedVersionCode = 100L, remote = nonNull))

        assertFalse(AppUpdateRules.isUpdateAvailable(installedVersionCode = 120L, remote = nonNull))
    }
}
