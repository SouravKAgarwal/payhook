package com.codily.payhook.data.sdui

import android.content.Context
import android.util.Log
import com.codily.payhook.domain.sdui.SduiBundle
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists the latest validated remote SDUI bundle atomically inside `filesDir/sdui/`.
 */
@Singleton
class SduiDiskCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val json: Json,
) {
    companion object {
        private const val TAG = "SduiDiskCache"
        private const val DIR_NAME = "sdui"
        private const val FILE_NAME = "published_cache.json"
    }

    private fun cacheFile(): File = File(File(context.filesDir, DIR_NAME), FILE_NAME)

    fun read(): SduiBundle? {
        val file = cacheFile()
        if (!file.exists() || !file.isFile) return null
        return try {
            val raw = file.readText(Charsets.UTF_8)
            json.decodeFromString<SduiBundle>(raw)
        } catch (e: Exception) {
            Log.w(TAG, "Ignoring corrupt SDUI disk cache: ${e.javaClass.simpleName}")
            null
        }
    }

    fun write(bundle: SduiBundle) {
        try {
            val target = cacheFile()
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, "$FILE_NAME.tmp")
            temp.writeText(json.encodeToString(SduiBundle.serializer(), bundle), Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to persist SDUI disk cache: ${e.javaClass.simpleName}")
        }
    }
}
