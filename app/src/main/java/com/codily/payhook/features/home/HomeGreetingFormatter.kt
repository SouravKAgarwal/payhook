package com.codily.payhook.features.home

import android.content.Context
import com.codily.payhook.R

object HomeGreetingFormatter {

    fun formatGreeting(
        context: Context,
        hourOfDay: Int,
        deviceName: String,
    ): String {
        val baseRes = when (hourOfDay) {
            in 5..11 -> R.string.home_greeting_morning_base
            in 12..16 -> R.string.home_greeting_afternoon_base
            else -> R.string.home_greeting_evening_base
        }
        val base = context.getString(baseRes)
        val trimmedName = deviceName.trim()
        return if (trimmedName.isNotEmpty()) {
            context.getString(R.string.home_greeting_named_fmt, base, trimmedName)
        } else {
            base
        }
    }
}
