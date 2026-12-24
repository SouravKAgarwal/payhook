package com.codily.payhook.core.designsystem

object ThemeHelper {
    const val MODE_SYSTEM = "system"
    const val MODE_LIGHT = "light"
    const val MODE_DARK = "dark"

    fun normalizeMode(raw: String?): String {
        return when (raw?.trim()?.lowercase()) {
            MODE_LIGHT -> MODE_LIGHT
            MODE_DARK -> MODE_DARK
            else -> MODE_SYSTEM
        }
    }

    fun isDarkModeActive(rawMode: String?, isSystemDark: Boolean): Boolean {
        return when (normalizeMode(rawMode)) {
            MODE_LIGHT -> false
            MODE_DARK -> true
            else -> isSystemDark
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun applyThemeMode(rawMode: String?) = Unit
}
