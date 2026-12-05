package com.example.ui.viewmodel

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AccountStatus
import com.example.data.AdminRepository
import com.example.data.CaithVpnRepository
import com.example.data.ConnectionLog
import com.example.data.DevicePeer
import com.example.data.PeerStatus
import com.example.data.ProvisioningApiClient
import com.example.data.SystemConfig
import com.example.data.UserAccount
import com.example.data.VpnServer
import com.example.security.DeviceIdentityStore
import com.example.security.DeviceKeyMaterial
import com.example.security.LocalVpnPreferences
import com.example.vpn.CaithVpnController
import com.example.vpn.DiagnosticReport
import com.example.vpn.NetworkDiagnostics
import com.example.vpn.VpnConnectionState
import com.example.vpn.VpnSessionRequest
import com.example.vpn.VpnTelemetryEvent
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class DashboardBundle(
    val userAccount: UserAccount?,
    val devices: List<DevicePeer>,
    val servers: List<VpnServer>,
    val systemConfig: SystemConfig?,
    val localKeyMaterial: DeviceKeyMaterial?,
    val preferences: LocalVpnPreferences,
    val selectedServerId: String,
    val isAdmin: Boolean,
)

class MainViewModel(
    private val repository: CaithVpnRepository,
    private val identityStore: DeviceIdentityStore,
    private val vpnController: CaithVpnController,
    private val provisioningApiClient: ProvisioningApiClient,
    private val appContext: Context,
    private val currentUserId: String,
    private val adminRepository: AdminRepository? = null,
) : ViewModel() {

    private val _localKeyMaterial = MutableStateFlow<DeviceKeyMaterial?>(null)
    private val _preferences = MutableStateFlow(LocalVpnPreferences())
    private val _isAdmin = MutableStateFlow(false)
    private val _selectedServerId = MutableStateFlow("")
    private val _diagnosticReport = MutableStateFlow<DiagnosticReport?>(null)
    private val _isRunningDiagnostics = MutableStateFlow(false)
    private val _actionMessage = MutableStateFlow<String?>(null)
    private val _isSubmittingAction = MutableStateFlow(false)

    val vpnState: StateFlow<VpnConnectionState> = vpnController.connectionState
    val diagnosticReport: StateFlow<DiagnosticReport?> = _diagnosticReport.asStateFlow()
    val isRunningDiagnostics: StateFlow<Boolean> = _isRunningDiagnostics.asStateFlow()
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()
    val isSubmittingAction: StateFlow<Boolean> = _isSubmittingAction.asStateFlow()

    private var activeSessionLogId: String? = null
    private var baselineBytesUsed: Long = 0L

    private val userAccountFlow = repository.observeUserAccount(currentUserId)
    private val userDevicesFlow = repository.observeUserDevices(currentUserId)
    private val approvedServersFlow = repository.observeApprovedServers(currentUserId)
    private val systemConfigFlow = repository.observeSystemConfig()

    val dashboardState: StateFlow<UiState<DashboardBundle>> = combine(
        userAccountFlow,
        userDevicesFlow,
        approvedServersFlow,
        systemConfigFlow,
        combine(_localKeyMaterial, _preferences, _selectedServerId, _isAdmin) { key, prefs, selId, admin ->
            Quad(key, prefs, selId, admin)
        }
    ) { account, devices, servers, sysCfg, local ->
        val resolvedSelectedId = local.third.ifBlank {
            local.second.preferredServerId.ifBlank {
                servers.firstOrNull()?.id.orEmpty()
            }
        }
        UiState.Success(
            DashboardBundle(
                userAccount = account,
                devices = devices,
                servers = servers,
                systemConfig = sysCfg,
                localKeyMaterial = local.first,
                preferences = local.second,
                selectedServerId = resolvedSelectedId,
                isAdmin = local.fourth,
            )
        ) as UiState<DashboardBundle>
    }.catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(TAG, "Error observing dashboard state", rootError)
        emit(UiState.Error(rootError.localizedMessage ?: "Failed to load CAITHVPN state"))
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = UiState.Loading,
    )

    val connectionLogsState: StateFlow<UiState<List<ConnectionLog>>> = repository
        .observeConnectionLogs(currentUserId)
        .map<List<ConnectionLog>, UiState<List<ConnectionLog>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing connection logs", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Failed to load connection history"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading,
        )

    init {
        viewModelScope.launch(Dispatchers.IO) {
            _localKeyMaterial.value = identityStore.getOrCreateKeyPair()
            _preferences.value = identityStore.getPreferences()
            _isAdmin.value = repository.checkIsAdmin(currentUserId)
            vpnController.syncExistingTunnelState()
        }
        observeRemoteRevocation()
        observeVpnTelemetry()
    }

    private fun observeRemoteRevocation() {
        viewModelScope.launch {
            dashboardState.collect { uiState ->
                if (uiState is UiState.Success) {
                    val bundle = uiState.data
                    val account = bundle.userAccount
                    val localDeviceId = bundle.localKeyMaterial?.deviceId
                    val thisDevice = bundle.devices.firstOrNull { it.id == localDeviceId }
                    val currentVpn = vpnState.value
                    val isTunnelLive = currentVpn is VpnConnectionState.Connected ||
                        currentVpn is VpnConnectionState.Connecting ||
                        currentVpn is VpnConnectionState.Reconnecting

                    if (isTunnelLive && account != null) {
                        if (account.parsedStatus != AccountStatus.ACTIVE) {
                            vpnController.onRemoteRevoked(
                                "Account status changed to ${account.accountStatus} by administrator."
                            )
                        } else if (thisDevice != null && thisDevice.parsedStatus == PeerStatus.REVOKED) {
                            vpnController.onRemoteRevoked(
                                "This device peer key was revoked by administrator."
                            )
                        }
                    }
                }
            }
        }
    }

    private fun observeVpnTelemetry() {
        viewModelScope.launch {
            vpnController.telemetryEvents.collect { event ->
                when (event) {
                    is VpnTelemetryEvent.SessionStarted -> {
                        val res = repository.createConnectionLog(
                            deviceId = event.deviceId,
                            serverId = event.serverId,
                            serverName = event.serverName,
                            assignedIp = event.assignedIp,
                            networkType = event.networkType,
                        )
                        activeSessionLogId = res.getOrNull()
                    }
                    is VpnTelemetryEvent.SessionUpdated -> {
                        val logId = activeSessionLogId.orEmpty()
                        if (logId.isNotBlank()) {
                            repository.updateConnectionLog(
                                logId = logId,
                                status = "CONNECTED",
                                durationSeconds = event.durationSeconds,
                                rxBytes = event.rxBytes,
                                txBytes = event.txBytes,
                            )
                        }
                        val devId = _localKeyMaterial.value?.deviceId.orEmpty()
                        if (devId.isNotBlank()) {
                            repository.syncSessionByteCounters(
                                deviceId = devId,
                                rxBytes = event.rxBytes,
                                txBytes = event.txBytes,
                                newTotalUserBytes = baselineBytesUsed + event.rxBytes + event.txBytes,
                            )
                        }
                    }
                    is VpnTelemetryEvent.SessionEnded -> {
                        val logId = activeSessionLogId.orEmpty()
                        if (logId.isNotBlank()) {
                            repository.updateConnectionLog(
                                logId = logId,
                                status = event.status,
                                durationSeconds = event.durationSeconds,
                                rxBytes = event.rxBytes,
                                txBytes = event.txBytes,
                                errorMessage = event.errorMessage,
                            )
                        }
                        val devId = _localKeyMaterial.value?.deviceId.orEmpty()
                        if (devId.isNotBlank()) {
                            repository.syncSessionByteCounters(
                                deviceId = devId,
                                rxBytes = event.rxBytes,
                                txBytes = event.txBytes,
                                newTotalUserBytes = baselineBytesUsed + event.rxBytes + event.txBytes,
                            )
                        }
                        activeSessionLogId = null
                    }
                    is VpnTelemetryEvent.ErrorReported -> {
                        repository.reportConnectionError(
                            deviceId = event.deviceId,
                            serverId = event.serverId,
                            networkType = event.networkType,
                            errorCode = event.errorCode,
                            errorMessage = event.errorMessage,
                        )
                    }
                }
            }
        }
    }

    fun prepareVpnIntent(): Intent? = vpnController.prepareVpnIntent()

    fun selectServer(serverId: String) {
        _selectedServerId.value = serverId
        viewModelScope.launch {
            identityStore.updatePreferences { it.copy(preferredServerId = serverId) }
            _preferences.value = identityStore.getPreferences()
        }
    }

    fun completeOnboarding() {
        viewModelScope.launch {
            identityStore.updatePreferences { it.copy(hasCompletedOnboarding = true) }
            _preferences.value = identityStore.getPreferences()
        }
    }

    fun registerProfileAndDevice(
        displayName: String,
        deviceName: String,
        preferredNetwork: String,
    ) {
        viewModelScope.launch {
            _isSubmittingAction.value = true
            try {
                val keys = _localKeyMaterial.value ?: identityStore.getOrCreateKeyPair().also {
                    _localKeyMaterial.value = it
                }
                val isAdmin = repository.checkIsAdmin(currentUserId)
                _isAdmin.value = isAdmin
                val res = repository.registerUserAndDevice(
                    displayName = displayName,
                    deviceId = keys.deviceId,
                    deviceName = deviceName.ifBlank { "${Build.MANUFACTURER} ${Build.MODEL}" },
                    publicKey = keys.publicKeyBase64,
                    preferredNetwork = preferredNetwork,
                    isAdminAccount = isAdmin,
                )
                if (res.isSuccess) {
                    identityStore.updatePreferences { it.copy(hasCompletedOnboarding = true) }
                    _preferences.value = identityStore.getPreferences()
                    // Attempt trusted HTTPS provisioning backend if configured
                    val backendUrl = _preferences.value.provisioningBackendUrl.ifBlank {
                        (dashboardState.value as? UiState.Success)?.data?.systemConfig?.provisioningEndpointUrl.orEmpty()
                    }
                    if (backendUrl.isNotBlank()) {
                        val apiRes = provisioningApiClient.requestPeerProvisioning(
                            baseUrl = backendUrl,
                            deviceId = keys.deviceId,
                            deviceName = deviceName,
                            publicKey = keys.publicKeyBase64,
                            serverId = _selectedServerId.value.ifBlank { "home_primary" },
                        )
                        _actionMessage.value = apiRes.fold(
                            onSuccess = { "Device provisioned via backend (${it.assignedIp})" },
                            onFailure = { "Device registered. Backend provisioning note: ${it.localizedMessage}" }
                        )
                    } else {
                        _actionMessage.value = if (isAdmin) {
                            "Admin profile & device WireGuard identity registered."
                        } else {
                            "Registration submitted. Waiting for administrator IP provisioning."
                        }
                    }
                } else {
                    _actionMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Registration failed"
                }
            } finally {
                _isSubmittingAction.value = false
            }
        }
    }

    fun connectVpn() {
        val current = (dashboardState.value as? UiState.Success)?.data ?: return
        val account = current.userAccount
        if (account == null) {
            _actionMessage.value = "Complete device registration before connecting."
            return
        }
        if (account.parsedStatus != AccountStatus.ACTIVE) {
            _actionMessage.value = "Account status is ${account.accountStatus}. Administrator activation is required."
            return
        }
        val keyMaterial = current.localKeyMaterial
        if (keyMaterial == null) {
            _actionMessage.value = "Local WireGuard KeyPair not initialized."
            return
        }
        val device = current.devices.firstOrNull { it.id == keyMaterial.deviceId }
            ?: current.devices.firstOrNull { it.parsedStatus == PeerStatus.ACTIVE }
        if (device == null || device.parsedStatus != PeerStatus.ACTIVE) {
            _actionMessage.value = "This device peer is ${device?.peerStatus ?: "not provisioned"}. Contact your administrator."
            return
        }
        val assignedIp = device.assignedIp ?: account.assignedIp
        if (assignedIp.isNullOrBlank()) {
            _actionMessage.value = "No VPN IP address assigned yet."
            return
        }
        val server = current.servers.firstOrNull { it.id == current.selectedServerId }
            ?: current.servers.firstOrNull()
        if (server == null) {
            _actionMessage.value = "No approved WireGuard server is configured for your account."
            return
        }
        val sysCfg = current.systemConfig
        if (!current.isAdmin && sysCfg != null && !sysCfg.internetReleased) {
            _actionMessage.value = "Internet sharing is currently paused by the administrator. Ask an admin to tap Release Internet."
            return
        }

        val prefs = current.preferences
        baselineBytesUsed = account.bytesUsedTotal

        val request = VpnSessionRequest(
            userId = currentUserId,
            deviceId = keyMaterial.deviceId,
            serverId = server.id,
            serverName = server.name,
            endpointHost = server.endpointHost,
            listenPort = prefs.customPortOverride ?: server.listenPort.toInt(),
            serverPublicKey = server.serverPublicKey,
            assignedIp = assignedIp,
            clientPrivateKeyBase64 = keyMaterial.privateKeyBase64,
            dnsServers = prefs.customDnsOverride.ifBlank { server.dnsServers },
            mtu = prefs.customMtu.coerceIn(1280, 1500),
            blockIpv6Leaks = prefs.blockIpv6Leaks,
            autoReconnectOnNetworkSwitch = prefs.autoReconnectOnNetworkSwitch,
            excludedPackages = prefs.excludedPackagesCsv.split(",")
                .map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
            bandwidthLimitMbPerDay = account.bandwidthLimitMbPerDay,
            previousBytesUsedTotal = account.bytesUsedTotal,
        )
        vpnController.connect(request)
    }

    fun disconnectVpn() {
        vpnController.disconnect("User disconnected")
    }

    fun updateSettings(
        displayName: String,
        preferredNetwork: String,
        customDns: String,
        customPort: Int?,
        customMtu: Int,
        blockIpv6Leaks: Boolean,
        autoReconnect: Boolean,
        provisioningUrl: String,
    ) {
        viewModelScope.launch {
            _isSubmittingAction.value = true
            try {
                identityStore.updatePreferences {
                    it.copy(
                        customDnsOverride = customDns.trim(),
                        customPortOverride = customPort,
                        customMtu = customMtu.coerceIn(1280, 1500),
                        blockIpv6Leaks = blockIpv6Leaks,
                        autoReconnectOnNetworkSwitch = autoReconnect,
                        provisioningBackendUrl = provisioningUrl.trim(),
                    )
                }
                _preferences.value = identityStore.getPreferences()
                val res = repository.updatePreferredNetworkAndProfile(displayName, preferredNetwork)
                _actionMessage.value = if (res.isSuccess) {
                    "Settings saved securely."
                } else {
                    res.exceptionOrNull()?.localizedMessage ?: "Failed to update profile"
                }
            } finally {
                _isSubmittingAction.value = false
            }
        }
    }

    fun rotateDeviceKeys(deviceName: String) {
        viewModelScope.launch {
            _isSubmittingAction.value = true
            try {
                if (vpnState.value !is VpnConnectionState.Disconnected) {
                    vpnController.disconnect("Rotating WireGuard device keys")
                }
                val newKeys = identityStore.rotateKeyPair()
                _localKeyMaterial.value = newKeys
                val res = repository.updateDevicePublicKey(
                    deviceId = newKeys.deviceId,
                    deviceName = deviceName,
                    newPublicKey = newKeys.publicKeyBase64,
                )
                _actionMessage.value = if (res.isSuccess) {
                    "New Curve25519 KeyPair generated in Android Keystore and public key synced."
                } else {
                    res.exceptionOrNull()?.localizedMessage ?: "Failed to sync rotated public key"
                }
            } finally {
                _isSubmittingAction.value = false
            }
        }
    }

    fun runDiagnostics() {
        viewModelScope.launch {
            _isRunningDiagnostics.value = true
            try {
                val bundle = (dashboardState.value as? UiState.Success)?.data
                val server = bundle?.servers?.firstOrNull { it.id == bundle.selectedServerId }
                    ?: bundle?.servers?.firstOrNull()
                val host = server?.endpointHost.orEmpty()
                val port = bundle?.preferences?.customPortOverride ?: server?.listenPort?.toInt() ?: 51820
                _diagnosticReport.value = NetworkDiagnostics.runDiagnostics(appContext, host, port)
            } finally {
                _isRunningDiagnostics.value = false
            }
        }
    }

    fun requestBackendProvisioning() {
        viewModelScope.launch {
            _isSubmittingAction.value = true
            try {
                val bundle = (dashboardState.value as? UiState.Success)?.data
                val keys = bundle?.localKeyMaterial ?: return@launch
                val url = bundle.preferences.provisioningBackendUrl.ifBlank {
                    bundle.systemConfig?.provisioningEndpointUrl.orEmpty()
                }
                if (url.isBlank()) {
                    _actionMessage.value = "Configure your provisioning HTTPS endpoint URL in Settings or ask your admin to provision your device in Admin Console."
                    return@launch
                }
                val res = provisioningApiClient.requestPeerProvisioning(
                    baseUrl = url,
                    deviceId = keys.deviceId,
                    deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
                    publicKey = keys.publicKeyBase64,
                    serverId = bundle.selectedServerId.ifBlank { "home_primary" },
                )
                _actionMessage.value = res.fold(
                    onSuccess = { "Provisioned IP ${it.assignedIp} (${it.peerStatus})" },
                    onFailure = { it.localizedMessage ?: "Provisioning request failed" }
                )
            } finally {
                _isSubmittingAction.value = false
            }
        }
    }

    fun toggleAdminInternetRelease(released: Boolean) {
        val admRepo = adminRepository ?: return
        val bundle = (dashboardState.value as? UiState.Success)?.data
        if (bundle?.isAdmin != true) return
        val serverId = bundle.selectedServerId.ifBlank {
            bundle.servers.firstOrNull()?.id ?: "home_primary"
        }
        viewModelScope.launch {
            _isSubmittingAction.value = true
            try {
                val res = admRepo.setInternetReleased(released = released, serverId = serverId)
                _actionMessage.value = res.fold(
                    onSuccess = { it },
                    onFailure = { it.localizedMessage ?: "Failed to update internet release state" }
                )
            } finally {
                _isSubmittingAction.value = false
            }
        }
    }

    fun clearMessage() {
        _actionMessage.value = null
    }

    private companion object {
        const val TAG = "MainViewModel"
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
