package com.example.vpn

sealed interface VpnConnectionState {
    data object Disconnected : VpnConnectionState

    data class Connecting(
        val serverName: String,
        val stage: String,
    ) : VpnConnectionState

    data class Connected(
        val serverId: String,
        val serverName: String,
        val endpointHost: String,
        val listenPort: Int,
        val assignedIp: String,
        val connectedSinceEpochMs: Long,
        val rxBytes: Long,
        val txBytes: Long,
        val rxBytesPerSec: Long,
        val txBytesPerSec: Long,
        val lastHandshakeEpochMs: Long,
        val networkLabel: String,
    ) : VpnConnectionState

    data class Reconnecting(
        val serverName: String,
        val reason: String,
    ) : VpnConnectionState

    data class ConnectionFailed(
        val serverName: String,
        val reason: String,
        val errorCode: String,
    ) : VpnConnectionState
}

data class VpnSessionRequest(
    val userId: String,
    val deviceId: String,
    val serverId: String,
    val serverName: String,
    val endpointHost: String,
    val listenPort: Int,
    val serverPublicKey: String,
    val assignedIp: String,
    val clientPrivateKeyBase64: String,
    val dnsServers: String,
    val mtu: Int,
    val blockIpv6Leaks: Boolean,
    val autoReconnectOnNetworkSwitch: Boolean,
    val excludedPackages: Set<String> = emptySet(),
    val persistentKeepaliveSeconds: Int = 25,
    val bandwidthLimitMbPerDay: Long = 0L,
    val previousBytesUsedTotal: Long = 0L,
)

data class DiagnosticReport(
    val networkTransport: String = "Unknown",
    val carrierName: String = "Unavailable",
    val dnsResolvedIps: List<String> = emptyList(),
    val dnsLatencyMs: Long? = null,
    val dnsError: String? = null,
    val udpProbeSent: Boolean = false,
    val endpointReachabilityNote: String = "Not tested yet",
    val ipv6PresentOnNetwork: Boolean = false,
    val timestampEpochMs: Long = System.currentTimeMillis(),
)
