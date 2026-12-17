package com.codily.payhook.domain.device

import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.EcosystemCapabilities
import kotlinx.coroutines.flow.Flow

/**
 * Manages ecosystem device registration, roles, renaming, revocation, and live device observation.
 */
interface DeviceRepository {
    fun getCapabilities(): EcosystemCapabilities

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
