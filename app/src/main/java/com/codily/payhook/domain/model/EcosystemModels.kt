package com.codily.payhook.domain.model

data class SystemPermissionsSnapshot(
    val notifGranted: Boolean = false,
    val smsGranted: Boolean = false,
    val batteryIgnored: Boolean = false,
    val isOnline: Boolean = true,
)

data class EcosystemSnapshot(
    val isLocalLoaded: Boolean = false,
    val localTransactions: List<TransactionRecord> = emptyList(),
    val sharedTransactions: List<SharedTransactionItem> = emptyList(),
    val mergedTransactions: List<DisplayTransaction> = emptyList(),
    val connectedDevices: List<ConnectedDeviceItem> = emptyList(),
    val stats: TransactionStats = TransactionStats(total = 0),
    val permissions: SystemPermissionsSnapshot = SystemPermissionsSnapshot(),
    val availableUpdate: AppUpdateInfo? = null,
    val isOwner: Boolean = false,
    val ownerUid: String? = null,
    val ownerEmail: String? = null,
    val isPairedUser: Boolean = false,
    val isViewer: Boolean = false,
    val capabilities: EcosystemCapabilities = EcosystemCapabilities.resolve(
        isOwnerSignedIn = false,
        pairedRole = "",
        pairedOwnerUid = "",
    ),
    val isListenerPaused: Boolean = false,
    val isSharedPublishEnabled: Boolean = false,
    val myDeviceId: String = "",
    val myDeviceName: String = "",
    val deviceCount: Int = 1,
    val hasMoreTransactions: Boolean = false,
    val isLoadingMoreTransactions: Boolean = false,
)
