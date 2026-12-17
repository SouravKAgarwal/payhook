package com.codily.payhook.data.local.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import com.codily.payhook.domain.model.MerchantProfileRecord
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MerchantProfileDao @Inject constructor(
    private val helper: PayHookDatabaseHelper,
) {
    companion object {
        private const val DEFAULT_PROFILE_ID = "default"
        private val PROFILE_COLUMNS = arrayOf(
            "id",
            "upi_id",
            "payee_name",
            "default_note",
            "base_upi_uri",
            "created_at",
            "updated_at",
        )
    }

    fun getMerchantProfile(profileId: String = DEFAULT_PROFILE_ID): MerchantProfileRecord? {
        helper.readableDatabase.query(
            PayHookDatabaseHelper.TABLE_MERCHANT_PROFILE,
            PROFILE_COLUMNS,
            "id = ?",
            arrayOf(profileId),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return MerchantProfileRecord(
                id = cursor.getString(0),
                upiId = cursor.getString(1),
                payeeName = cursor.getString(2),
                defaultNote = cursor.getString(3),
                baseUpiUri = cursor.getString(4),
                createdAt = cursor.getLong(5),
                updatedAt = cursor.getLong(6),
            )
        }
    }

    fun upsertMerchantProfile(
        upiId: String,
        payeeName: String,
        defaultNote: String?,
        baseUpiUri: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
        profileId: String = DEFAULT_PROFILE_ID,
    ): MerchantProfileRecord {
        val cleanVpa = upiId.trim()
        val cleanName = payeeName.trim()
        val cleanNote = defaultNote?.trim()?.takeIf { it.isNotEmpty() }
        val cleanBaseUri = baseUpiUri?.trim()?.takeIf { it.isNotEmpty() }

        return helper.writableDatabase.transaction {
            val createdAt = query(
                PayHookDatabaseHelper.TABLE_MERCHANT_PROFILE,
                arrayOf("created_at"),
                "id = ?",
                arrayOf(profileId),
                null,
                null,
                null,
                "1",
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else nowMillis
            }

            val values = ContentValues().apply {
                put("id", profileId)
                put("upi_id", cleanVpa)
                put("payee_name", cleanName)
                if (cleanNote != null) put("default_note", cleanNote) else putNull("default_note")
                if (cleanBaseUri != null) put("base_upi_uri", cleanBaseUri) else putNull("base_upi_uri")
                put("created_at", createdAt)
                put("updated_at", nowMillis)
            }
            insertWithOnConflict(
                PayHookDatabaseHelper.TABLE_MERCHANT_PROFILE,
                null,
                values,
                SQLiteDatabase.CONFLICT_REPLACE,
            )
            MerchantProfileRecord(
                id = profileId,
                upiId = cleanVpa,
                payeeName = cleanName,
                defaultNote = cleanNote,
                baseUpiUri = cleanBaseUri,
                createdAt = createdAt,
                updatedAt = nowMillis,
            )
        }
    }
}
