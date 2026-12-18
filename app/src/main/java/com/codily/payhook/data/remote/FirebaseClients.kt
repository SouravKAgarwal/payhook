package com.codily.payhook.data.remote

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Safe accessor for Firebase Auth and Realtime Database instances so unit tests
 * or unconfigured environments degrade cleanly without throwing at DI construction time.
 */
@Singleton
class FirebaseClients @Inject constructor() {

    companion object {
        private const val TAG = "FirebaseClients"
    }

    fun authOrNull(): FirebaseAuth? {
        return try {
            FirebaseAuth.getInstance()
        } catch (e: Exception) {
            Log.w(TAG, "FirebaseAuth unavailable: ${e.javaClass.simpleName}")
            null
        }
    }

    fun databaseRefOrNull(): DatabaseReference? {
        return try {
            FirebaseDatabase.getInstance().reference
        } catch (e: Exception) {
            Log.w(TAG, "FirebaseDatabase unavailable: ${e.javaClass.simpleName}")
            null
        }
    }

    fun ensureOnline() {
        try {
            FirebaseDatabase.getInstance().goOnline()
        } catch (e: Exception) {
            Log.d(TAG, "FirebaseDatabase goOnline skipped: ${e.javaClass.simpleName}")
        }
    }
}
