package com.codily.payhook.data.remote

import android.util.Log
import com.codily.payhook.core.logging.PipelineMetrics
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import java.util.concurrent.atomic.AtomicBoolean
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

    private val offsetListenerRegistered = AtomicBoolean(false)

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

    /**
     * Subscribes once per process to RTDB `.info/serverTimeOffset` so receiver cross-device
     * latency telemetry can adjust for local wall-clock drift.
     */
    fun ensureServerTimeOffsetObserved() {
        if (!offsetListenerRegistered.compareAndSet(false, true)) return
        val root = databaseRefOrNull()
        if (root == null) {
            offsetListenerRegistered.set(false)
            return
        }
        try {
            root.root.child(".info/serverTimeOffset").addValueEventListener(
                object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val offset = snapshot.getValue(Long::class.java)
                            ?: snapshot.getValue(Double::class.java)?.toLong()
                            ?: 0L
                        PipelineMetrics.updateServerTimeOffsetMs(offset)
                    }

                    override fun onCancelled(error: DatabaseError) {
                        offsetListenerRegistered.set(false)
                    }
                },
            )
        } catch (_: Exception) {
            offsetListenerRegistered.set(false)
        }
    }
}
