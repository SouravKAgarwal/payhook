package com.codily.payhook.data.sdui

import android.content.Context
import android.util.Log
import com.codily.payhook.domain.sdui.SduiBundle
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Loads the APK-bundled default SDUI bundle from `assets/sdui/default_bundle.json`.
 */
@Singleton
class BundledSduiLoader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val json: Json,
) {
    companion object {
        private const val TAG = "BundledSduiLoader"
        private const val ASSET_PATH = "sdui/default_bundle.json"
    }

    fun loadOrFallback(): SduiBundle {
        return try {
            val raw = context.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
            json.decodeFromString<SduiBundle>(raw)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read bundled SDUI asset, using empty default: ${e.javaClass.simpleName}")
            SduiBundle()
        }
    }
}
