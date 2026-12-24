package com.codily.payhook.core.designsystem.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.codily.payhook.R

object SduiFontRegistry {
    val InstrumentSans: FontFamily = FontFamily(
        Font(R.font.instrument_sans_regular, FontWeight.Normal),
        Font(R.font.instrument_sans_medium, FontWeight.Medium),
        Font(R.font.instrument_sans_semibold, FontWeight.SemiBold),
        Font(R.font.instrument_sans_bold, FontWeight.Bold),
    )

    val RedHatMono: FontFamily = FontFamily(
        Font(R.font.red_hat_mono_medium, FontWeight.Normal),
        Font(R.font.red_hat_mono_medium, FontWeight.Medium),
        Font(R.font.red_hat_mono_medium, FontWeight.SemiBold),
        Font(R.font.red_hat_mono_medium, FontWeight.Bold),
    )

    fun resolve(familyKey: String?): FontFamily {
        return when (familyKey?.trim()?.lowercase()) {
            "red_hat_mono", "mono" -> RedHatMono
            "system_sans" -> FontFamily.SansSerif
            "system_mono" -> FontFamily.Monospace
            "system_serif" -> FontFamily.Serif
            else -> InstrumentSans
        }
    }
}
