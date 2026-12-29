package com.codily.payhook.domain.pairing

import com.codily.payhook.domain.model.ConnectedDeviceItem

/**
 * Handles cryptographic pairing invitation creation and one-time claims via Firebase RTDB.
 */
interface PairingRepository {
    fun restoreTeamMembership(onResult: (ConnectedDeviceItem?) -> Unit)

    fun createPairingToken(
        deviceName: String,
        role: String,
        onResult: (Result<ConnectedDeviceItem>) -> Unit,
    )

    fun claimPairingToken(
        rawToken: String,
        customDeviceName: String?,
        onResult: (Result<ConnectedDeviceItem>) -> Unit,
    )
}
