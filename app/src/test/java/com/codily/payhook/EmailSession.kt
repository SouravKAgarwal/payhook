package com.codily.payhook

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic

internal fun mockEmailSession() {
    mockkStatic(FirebaseAuth::class)
    val auth = mockk<FirebaseAuth>(relaxed = true)
    val user = mockk<FirebaseUser>()
    every { FirebaseAuth.getInstance() } returns auth
    every { auth.currentUser } returns user
    every { user.uid } returns "test-owner"
    every { user.displayName } returns "Asha"
    every { user.email } returns "owner@example.test"
    every { user.isAnonymous } returns false
}
