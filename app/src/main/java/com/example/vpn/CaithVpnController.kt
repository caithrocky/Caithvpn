package com.example.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import androidx.core.content.ContextCompat
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.crypto.Key
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface VpnTelemetryEvent {
    data class SessionStarted(
        val userId: String,
        val deviceId: String,
        val serverId: String,
        val serverName: String,
        val assignedIp: String,
        val networkType: String,
    ) : VpnTelemetryEvent

    data class SessionUpdated(
        val userId: String,
        val serverName: String,
        val durationSeconds: Long,
        val rxBytes: Long,
        val txBytes: Long,
    ) : VpnTelemetryEvent

    data class SessionEnded(
        val userId: String,
        val status: String,
        val durationSeconds: Long,
        val rxBytes: Long,
        val txBytes: Long,
        val errorMessage: String? = null,
    ) : VpnTelemetryEvent

    data class ErrorReported(
        val userId: String,
        val deviceId: String,
        val serverId: String,
        val networkType: String,
        val errorCode: String,
        val errorMessage: String,
    ) : VpnTelemetryEvent
}

class CaithVpnController(
    private val appContext: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateMutex = Mutex()

    private val goBackend: GoBackend by lazy { GoBackend(appContext) }

    private val tunnel = object : Tunnel {
        override fun getName(): String = TUNNEL_NAME

        override fun onStateChange(newState: Tunnel.State) {
            Log.d(TAG, "WireGuard tunnel state changed: $newState")
            if (newState == Tunnel.State.DOWN && _connectionState.value is VpnConnectionState.Connected) {
                scope.launch {
                    handleUnexpectedTunnelDrop()
                }
            }
        }
    }

    private val _connectionState = MutableStateFlow<VpnConnectionState>(VpnConnectionState.Disconnected)
    val connectionState: StateFlow<VpnConnectionState> = _connectionState.asStateFlow()

    private val _telemetryEvents = MutableSharedFlow<VpnTelemetryEvent>(extraBufferCapacity = 32)
    val telemetryEvents: SharedFlow<VpnTelemetryEvent> = _telemetryEvents.asSharedFlow()

    private var activeRequest: VpnSessionRequest? = null
    private var monitorJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var connectedSinceEpochMs: Long = 0L
    private var lastReportedRx: Long = 0L
    private var lastReportedTx: Long = 0L
    private var lastNetworkLabel: String = "UNKNOWN"

    fun prepareVpnIntent(): Intent? = GoBackend.VpnService.prepare(appContext)

    fun syncExistingTunnelState() {
        scope.launch {
            runCatching {
                val running = goBackend.runningTunnelNames
                if (!running.contains(TUNNEL_NAME) && _connectionState.value is VpnConnectionState.Connected) {
                    _connectionState.value = VpnConnectionState.Disconnected
                }
            }
        }
    }

    fun connect(request: VpnSessionRequest) {
        scope.launch {
            stateMutex.withLock {
                connectInternal(request)
            }
        }
    }

    fun disconnect(reason: String? = null) {
        scope.launch {
            stateMutex.withLock {
                disconnectInternal(reason = reason, markAsFailed = false, errorCode = "")
            }
        }
    }

    fun onRemoteRevoked(reason: String) {
        scope.launch {
            stateMutex.withLock {
                disconnectInternal(reason = reason, markAsFailed = true, errorCode = "PEER_REVOKED")
            }
        }
    }

    private suspend fun connectInternal(request: VpnSessionRequest) {
        // Ensure clean state before starting a new tunnel
        monitorJob?.cancel()
        monitorJob = null
        unregisterNetworkCallback()

        activeRequest = request
        val networkLabel = NetworkDiagnostics.detectCurrentNetworkLabel(appContext)
        lastNetworkLabel = networkLabel

        if (networkLabel == "OFFLINE") {
            val msg = "No active Wi-Fi or mobile network detected."
            reportFailure(request, networkLabel, "NO_NETWORK", msg)
            return
        }

        if (request.bandwidthLimitMbPerDay > 0L) {
            val limitBytes = request.bandwidthLimitMbPerDay * 1024L * 1024L
            if (request.previousBytesUsedTotal >= limitBytes) {
                val msg = "Daily data limit (${request.bandwidthLimitMbPerDay} MB) reached."
                reportFailure(request, networkLabel, "BANDWIDTH_CAP_REACHED", msg)
                return
            }
        }

        _connectionState.value = VpnConnectionState.Connecting(
            serverName = request.serverName,
            stage = "Resolving server endpoint (${request.endpointHost})..."
        )

        val dnsResult = runCatching {
            withContext(Dispatchers.IO) {
                InetAddress.getAllByName(request.endpointHost.trim())
            }
        }
        if (dnsResult.isFailure || dnsResult.getOrNull().isNullOrEmpty()) {
            val err = dnsResult.exceptionOrNull()?.localizedMessage ?: "DNS lookup failed"
            reportFailure(
                request,
                networkLabel,
                "DNS_RESOLUTION_FAILED",
                "Cannot resolve ${request.endpointHost}: $err"
            )
            return
        }

        _connectionState.value = VpnConnectionState.Connecting(
            serverName = request.serverName,
            stage = "Building WireGuard tunnel config..."
        )

        val config = try {
            WireGuardConfigBuilder.buildConfig(request)
        } catch (e: Exception) {
            reportFailure(
                request,
                networkLabel,
                "INVALID_CONFIG",
                e.localizedMessage ?: "Invalid WireGuard configuration"
            )
            return
        }

        val serverKey = try {
            Key.fromBase64(request.serverPublicKey.trim())
        } catch (e: Exception) {
            reportFailure(request, networkLabel, "INVALID_SERVER_KEY", "Invalid server public key")
            return
        }

        _connectionState.value = VpnConnectionState.Connecting(
            serverName = request.serverName,
            stage = "Starting Android VpnService & WireGuard engine..."
        )

        startMonitorService()

        try {
            withContext(Dispatchers.IO) {
                goBackend.setState(tunnel, Tunnel.State.UP, config)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            stopMonitorService()
            reportFailure(
                request,
                networkLabel,
                "VPN_BACKEND_ERROR",
                e.localizedMessage ?: "Failed to activate WireGuard tunnel"
            )
            return
        }

        _connectionState.value = VpnConnectionState.Connecting(
            serverName = request.serverName,
            stage = "Verifying Noise handshake with ${request.endpointHost}:${request.listenPort}..."
        )

        val handshakeVerified = awaitHandshakeVerification(serverKey, request)
        if (!handshakeVerified) {
            runCatching {
                withContext(Dispatchers.IO) {
                    goBackend.setState(tunnel, Tunnel.State.DOWN, null)
                }
            }
            stopMonitorService()
            reportFailure(
                request,
                networkLabel,
                "HANDSHAKE_TIMEOUT",
                "No WireGuard handshake received from ${request.endpointHost}:${request.listenPort}. " +
                    "Verify server is running, router UDP port ${request.listenPort} is forwarded (no CGNAT), and this device public key is active."
            )
            return
        }

        val now = System.currentTimeMillis()
        connectedSinceEpochMs = now
        val initialStats = readPeerStats(serverKey)
        lastReportedRx = initialStats.first
        lastReportedTx = initialStats.second

        _connectionState.value = VpnConnectionState.Connected(
            serverId = request.serverId,
            serverName = request.serverName,
            endpointHost = request.endpointHost,
            listenPort = request.listenPort,
            assignedIp = request.assignedIp,
            connectedSinceEpochMs = now,
            rxBytes = initialStats.first,
            txBytes = initialStats.second,
            rxBytesPerSec = 0L,
            txBytesPerSec = 0L,
            lastHandshakeEpochMs = initialStats.third,
            networkLabel = networkLabel,
        )

        _telemetryEvents.tryEmit(
            VpnTelemetryEvent.SessionStarted(
                userId = request.userId,
                deviceId = request.deviceId,
                serverId = request.serverId,
                serverName = request.serverName,
                assignedIp = request.assignedIp,
                networkType = networkLabel,
            )
        )

        registerNetworkCallback(request)
        startTelemetryMonitor(request, serverKey)
    }

    private suspend fun awaitHandshakeVerification(
        serverKey: Key,
        request: VpnSessionRequest,
    ): Boolean {
        val start = System.currentTimeMillis()
        // Trigger initial packet egress through the tunnel so WireGuard immediately sends
        // the handshake initiation rather than waiting passively for OS background traffic.
        scope.launch {
            nudgeTunnelTraffic(request.dnsServers)
        }

        var attempt = 0
        while (System.currentTimeMillis() - start < HANDSHAKE_TIMEOUT_MS) {
            delay(400L)
            attempt++
            if (attempt % 4 == 0) {
                scope.launch { nudgeTunnelTraffic(request.dnsServers) }
            }
            val (_, _, handshakeMs) = readPeerStats(serverKey)
            if (handshakeMs > 0L) {
                return true
            }
        }
        return false
    }

    private fun nudgeTunnelTraffic(dnsServers: String) {
        val dnsIp = dnsServers.split(",", ";", " ").firstOrNull { it.isNotBlank() }?.trim() ?: "1.1.1.1"
        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(dnsIp, 53), 800)
            }
        }
    }

    private fun readPeerStats(serverKey: Key): Triple<Long, Long, Long> {
        return runCatching {
            val stats = goBackend.getStatistics(tunnel)
            val peerStats = stats.peer(serverKey)
            if (peerStats != null) {
                Triple(peerStats.rxBytes(), peerStats.txBytes(), peerStats.latestHandshakeEpochMillis())
            } else {
                Triple(stats.totalRx(), stats.totalTx(), 0L)
            }
        }.getOrDefault(Triple(0L, 0L, 0L))
    }

    private fun startTelemetryMonitor(request: VpnSessionRequest, serverKey: Key) {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            var lastTickRx = lastReportedRx
            var lastTickTx = lastReportedTx
            var ticks = 0

            while (isActive) {
                delay(1000L)
                ticks++

                val running = runCatching { goBackend.runningTunnelNames.contains(TUNNEL_NAME) }
                    .getOrDefault(false)
                if (!running) {
                    stateMutex.withLock {
                        if (_connectionState.value is VpnConnectionState.Connected) {
                            handleUnexpectedTunnelDrop()
                        }
                    }
                    break
                }

                val (rx, tx, handshakeMs) = readPeerStats(serverKey)
                val rxRate = (rx - lastTickRx).coerceAtLeast(0L)
                val txRate = (tx - lastTickTx).coerceAtLeast(0L)
                lastTickRx = rx
                lastTickTx = tx
                lastReportedRx = rx
                lastReportedTx = tx

                if (request.bandwidthLimitMbPerDay > 0L) {
                    val limitBytes = request.bandwidthLimitMbPerDay * 1024L * 1024L
                    if (request.previousBytesUsedTotal + rx + tx >= limitBytes) {
                        stateMutex.withLock {
                            disconnectInternal(
                                reason = "Daily bandwidth limit (${request.bandwidthLimitMbPerDay} MB) exceeded.",
                                markAsFailed = true,
                                errorCode = "BANDWIDTH_CAP_REACHED"
                            )
                        }
                        break
                    }
                }

                val now = System.currentTimeMillis()
                val handshakeAgeMs = if (handshakeMs > 0L) now - handshakeMs else Long.MAX_VALUE
                if (handshakeAgeMs > STALE_HANDSHAKE_THRESHOLD_MS) {
                    if (_connectionState.value is VpnConnectionState.Connected) {
                        _connectionState.value = VpnConnectionState.Reconnecting(
                            serverName = request.serverName,
                            reason = "Keepalive handshake stale — probing peer..."
                        )
                        nudgeTunnelTraffic(request.dnsServers)
                    }
                    if (handshakeAgeMs > HARD_TIMEOUT_THRESHOLD_MS) {
                        stateMutex.withLock {
                            disconnectInternal(
                                reason = "Tunnel lost peer connectivity (handshake expired).",
                                markAsFailed = true,
                                errorCode = "TUNNEL_STALE"
                            )
                        }
                        break
                    }
                } else {
                    val currentLabel = NetworkDiagnostics.detectCurrentNetworkLabel(appContext)
                    lastNetworkLabel = currentLabel
                    _connectionState.value = VpnConnectionState.Connected(
                        serverId = request.serverId,
                        serverName = request.serverName,
                        endpointHost = request.endpointHost,
                        listenPort = request.listenPort,
                        assignedIp = request.assignedIp,
                        connectedSinceEpochMs = connectedSinceEpochMs,
                        rxBytes = rx,
                        txBytes = tx,
                        rxBytesPerSec = rxRate,
                        txBytesPerSec = txRate,
                        lastHandshakeEpochMs = handshakeMs,
                        networkLabel = currentLabel,
                    )
                }

                if (ticks % 15 == 0) {
                    val durationSec = ((now - connectedSinceEpochMs) / 1000L).coerceAtLeast(0L)
                    _telemetryEvents.tryEmit(
                        VpnTelemetryEvent.SessionUpdated(
                            userId = request.userId,
                            serverName = request.serverName,
                            durationSeconds = durationSec,
                            rxBytes = rx,
                            txBytes = tx,
                        )
                    )
                }
            }
        }
    }

    private fun registerNetworkCallback(request: VpnSessionRequest) {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val netRequest = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val newLabel = NetworkDiagnostics.detectCurrentNetworkLabel(appContext)
                if (newLabel != lastNetworkLabel && _connectionState.value is VpnConnectionState.Connected) {
                    lastNetworkLabel = newLabel
                    if (request.autoReconnectOnNetworkSwitch) {
                        scope.launch {
                            handleNetworkSwitch(request, newLabel)
                        }
                    }
                }
            }

            override fun onLost(network: Network) {
                val newLabel = NetworkDiagnostics.detectCurrentNetworkLabel(appContext)
                if (newLabel == "OFFLINE" && _connectionState.value is VpnConnectionState.Connected) {
                    _connectionState.value = VpnConnectionState.Reconnecting(
                        serverName = request.serverName,
                        reason = "Network lost — waiting for Wi-Fi or mobile carrier..."
                    )
                }
            }
        }
        networkCallback = callback
        runCatching { cm.registerNetworkCallback(netRequest, callback) }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    private suspend fun handleNetworkSwitch(request: VpnSessionRequest, newLabel: String) {
        stateMutex.withLock {
            if (_connectionState.value !is VpnConnectionState.Connected &&
                _connectionState.value !is VpnConnectionState.Reconnecting
            ) {
                return
            }
            _connectionState.value = VpnConnectionState.Reconnecting(
                serverName = request.serverName,
                reason = "Network switched to $newLabel — re-establishing WireGuard tunnel..."
            )
            runCatching {
                val config = WireGuardConfigBuilder.buildConfig(request)
                withContext(Dispatchers.IO) {
                    goBackend.setState(tunnel, Tunnel.State.DOWN, null)
                    delay(250L)
                    goBackend.setState(tunnel, Tunnel.State.UP, config)
                }
                val serverKey = Key.fromBase64(request.serverPublicKey.trim())
                val ok = awaitHandshakeVerification(serverKey, request)
                if (!ok) {
                    disconnectInternal(
                        reason = "Failed to re-establish WireGuard handshake after switching to $newLabel.",
                        markAsFailed = true,
                        errorCode = "RECONNECT_FAILED"
                    )
                } else {
                    val stats = readPeerStats(serverKey)
                    _connectionState.value = VpnConnectionState.Connected(
                        serverId = request.serverId,
                        serverName = request.serverName,
                        endpointHost = request.endpointHost,
                        listenPort = request.listenPort,
                        assignedIp = request.assignedIp,
                        connectedSinceEpochMs = connectedSinceEpochMs,
                        rxBytes = stats.first,
                        txBytes = stats.second,
                        rxBytesPerSec = 0L,
                        txBytesPerSec = 0L,
                        lastHandshakeEpochMs = stats.third,
                        networkLabel = newLabel,
                    )
                }
            }.onFailure { err ->
                disconnectInternal(
                    reason = err.localizedMessage ?: "Network switch reconnection failed",
                    markAsFailed = true,
                    errorCode = "RECONNECT_EXCEPTION"
                )
            }
        }
    }

    private suspend fun handleUnexpectedTunnelDrop() {
        disconnectInternal(
            reason = "VPN tunnel was terminated by the system or network stack.",
            markAsFailed = true,
            errorCode = "TUNNEL_INTERRUPTED"
        )
    }

    private suspend fun disconnectInternal(
        reason: String?,
        markAsFailed: Boolean,
        errorCode: String,
    ) {
        monitorJob?.cancel()
        monitorJob = null
        unregisterNetworkCallback()

        val req = activeRequest
        val durationSec = if (connectedSinceEpochMs > 0L) {
            ((System.currentTimeMillis() - connectedSinceEpochMs) / 1000L).coerceAtLeast(0L)
        } else 0L

        runCatching {
            withContext(Dispatchers.IO) {
                goBackend.setState(tunnel, Tunnel.State.DOWN, null)
            }
        }

        stopMonitorService()

        if (req != null && connectedSinceEpochMs > 0L) {
            _telemetryEvents.tryEmit(
                VpnTelemetryEvent.SessionEnded(
                    userId = req.userId,
                    status = if (markAsFailed) {
                        if (errorCode == "PEER_REVOKED") "REVOKED" else "FAILED"
                    } else "DISCONNECTED",
                    durationSeconds = durationSec,
                    rxBytes = lastReportedRx,
                    txBytes = lastReportedTx,
                    errorMessage = reason,
                )
            )
        }

        if (markAsFailed && req != null && !reason.isNullOrBlank()) {
            _telemetryEvents.tryEmit(
                VpnTelemetryEvent.ErrorReported(
                    userId = req.userId,
                    deviceId = req.deviceId,
                    serverId = req.serverId,
                    networkType = lastNetworkLabel,
                    errorCode = errorCode.ifBlank { "TUNNEL_ERROR" },
                    errorMessage = reason,
                )
            )
            _connectionState.value = VpnConnectionState.ConnectionFailed(
                serverName = req.serverName,
                reason = reason,
                errorCode = errorCode.ifBlank { "TUNNEL_ERROR" },
            )
        } else {
            _connectionState.value = VpnConnectionState.Disconnected
        }

        activeRequest = null
        connectedSinceEpochMs = 0L
        lastReportedRx = 0L
        lastReportedTx = 0L
    }

    private fun reportFailure(
        request: VpnSessionRequest,
        networkLabel: String,
        errorCode: String,
        message: String,
    ) {
        _telemetryEvents.tryEmit(
            VpnTelemetryEvent.ErrorReported(
                userId = request.userId,
                deviceId = request.deviceId,
                serverId = request.serverId,
                networkType = networkLabel,
                errorCode = errorCode,
                errorMessage = message,
            )
        )
        _connectionState.value = VpnConnectionState.ConnectionFailed(
            serverName = request.serverName,
            reason = message,
            errorCode = errorCode,
        )
    }

    private fun startMonitorService() {
        val intent = Intent(appContext, CaithVpnMonitorService::class.java)
        runCatching { ContextCompat.startForegroundService(appContext, intent) }
            .onFailure { Log.e(TAG, "Unable to start foreground VPN monitor service", it) }
    }

    private fun stopMonitorService() {
        val intent = Intent(appContext, CaithVpnMonitorService::class.java)
        runCatching { appContext.stopService(intent) }
    }

    private companion object {
        const val TAG = "CaithVpnController"
        const val TUNNEL_NAME = "caithvpn0"
        const val HANDSHAKE_TIMEOUT_MS = 12_000L
        const val STALE_HANDSHAKE_THRESHOLD_MS = 185_000L
        const val HARD_TIMEOUT_THRESHOLD_MS = 230_000L
    }
}
