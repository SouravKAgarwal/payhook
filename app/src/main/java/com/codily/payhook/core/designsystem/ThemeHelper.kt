package com.codily.payhook.core.designsystem

import androidx.appcompat.app.AppCompatDelegate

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

    fun applyThemeMode(rawMode: String?) {
        val target = when (normalizeMode(rawMode)) {
            MODE_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            MODE_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != target) {
            AppCompatDelegate.setDefaultNightMode(target)
        }
    }
}
