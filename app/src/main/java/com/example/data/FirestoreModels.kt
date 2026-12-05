package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class AccountStatus {
    PENDING,
    ACTIVE,
    DISABLED,
    REVOKED;

    companion object {
        fun fromRaw(raw: String?): AccountStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class UserRole {
    USER,
    ADMIN;

    companion object {
        fun fromRaw(raw: String?): UserRole =
            entries.firstOrNull { it.name == raw } ?: USER
    }
}

enum class PeerStatus {
    PENDING_PROVISION,
    ACTIVE,
    REVOKED;

    companion object {
        fun fromRaw(raw: String?): PeerStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING_PROVISION
    }
}

enum class ServerStatus {
    ONLINE,
    DEGRADED,
    OFFLINE,
    UNVERIFIED;

    companion object {
        fun fromRaw(raw: String?): ServerStatus =
            entries.firstOrNull { it.name == raw } ?: UNVERIFIED
    }
}

@Keep
@IgnoreExtraProperties
data class UserAccount(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val displayName: String = "",
    val accountStatus: String = AccountStatus.PENDING.name,
    val role: String = UserRole.USER.name,
    val assignedIp: String? = null,
    val bandwidthLimitMbPerDay: Long = 0L,
    val bytesUsedTotal: Long = 0L,
    val preferredNetwork: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedStatus: AccountStatus get() = AccountStatus.fromRaw(accountStatus)
    val parsedRole: UserRole get() = UserRole.fromRaw(role)
}

@Keep
@IgnoreExtraProperties
data class DevicePeer(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceName: String = "",
    val publicKey: String = "",
    val assignedIp: String? = null,
    val serverId: String = "",
    val peerStatus: String = PeerStatus.PENDING_PROVISION.name,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val lastHandshakeAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedStatus: PeerStatus get() = PeerStatus.fromRaw(peerStatus)
}

@Keep
@IgnoreExtraProperties
data class VpnServer(
    @DocumentId val id: String = "",
    val ownerId: String = "",
    val name: String = "",
    val region: String = "",
    val endpointHost: String = "",
    val listenPort: Long = 51820L,
    val serverPublicKey: String = "",
    val dnsServers: String = "1.1.1.1, 9.9.9.9",
    val mtu: Long = 1280L,
    val subnetCidr: String = "10.20.0.0/24",
    val serverStatus: String = ServerStatus.UNVERIFIED.name,
    val reachabilityNote: String? = null,
    val activePeersCount: Long = 0L,
    val maxPeers: Long = 10L,
    val allowedUserIds: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedStatus: ServerStatus get() = ServerStatus.fromRaw(serverStatus)
}

@Keep
@IgnoreExtraProperties
data class SystemConfig(
    @DocumentId val id: String = "",
    val maxUsers: Long = 10L,
    val subnetCidr: String = "10.20.0.0/24",
    val serverVpnIp: String = "10.20.0.1",
    val defaultListenPort: Long = 51820L,
    val defaultDns: String = "1.1.1.1, 9.9.9.9",
    val provisioningEndpointUrl: String? = null,
    val allowPublicSignup: Boolean = true,
    val internetReleased: Boolean = false,
    val releasedByEmail: String? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ConnectionLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceId: String = "",
    val serverId: String = "",
    val serverName: String = "",
    val assignedIp: String = "",
    val networkType: String = "",
    val sessionStatus: String = "DISCONNECTED",
    val durationSeconds: Long = 0L,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val errorMessage: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ConnectionErrorEvent(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceId: String = "",
    val serverId: String = "",
    val networkType: String = "",
    val errorCode: String = "",
    val errorMessage: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class AuditLog(
    @DocumentId val id: String = "",
    val actorUid: String = "",
    val actorEmail: String = "",
    val action: String = "",
    val targetUserId: String = "",
    val details: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
)
