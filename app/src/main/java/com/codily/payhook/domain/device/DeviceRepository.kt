package com.codily.payhook.domain.device

import com.codily.payhook.ConnectedDeviceItem
import com.codily.payhook.SharedTransactionsSync
import kotlinx.coroutines.flow.Flow

/**
 * Manages ecosystem device registration, roles, renaming, revocation, and live device observation.
 */
interface DeviceRepository {
    fun getCapabilities(): SharedTransactionsSync.EcosystemCapabilities

    fun registerOrUpdateCurrentDevice(onRevoked: (() -> Unit)? = null)

    fun renameDevice(
        deviceId: String,
        newName: String,
        onResult: (Result<Unit>) -> Unit,
    )

    fun updateDeviceRole(
        device: ConnectedDeviceItem,
        newRole: String,
        onResult: (Result<Unit>) -> Unit,
    )

    fun revokeDevice(
        device: ConnectedDeviceItem,
        onResult: (Result<Unit>) -> Unit,
    )

    fun observeDevices(): Flow<List<ConnectedDeviceItem>>
}
