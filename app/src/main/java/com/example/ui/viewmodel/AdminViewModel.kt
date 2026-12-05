package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AdminRepository
import com.example.data.AuditLog
import com.example.data.ConnectionErrorEvent
import com.example.data.DevicePeer
import com.example.data.ServerStatus
import com.example.data.UserAccount
import com.example.data.VpnServer
import com.example.vpn.OfflinePeerPass
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AdminViewModel(
    private val adminRepository: AdminRepository,
    private val currentUserId: String,
) : ViewModel() {

    private val _adminBanner = MutableStateFlow<String?>(null)
    val adminBanner: StateFlow<String?> = _adminBanner.asStateFlow()

    private val _selectedUserDevices = MutableStateFlow<List<DevicePeer>>(emptyList())
    val selectedUserDevices: StateFlow<List<DevicePeer>> = _selectedUserDevices.asStateFlow()

    private val _generatedOfflinePass = MutableStateFlow<OfflinePeerPass?>(null)
    val generatedOfflinePass: StateFlow<OfflinePeerPass?> = _generatedOfflinePass.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    val usersState: StateFlow<UiState<List<UserAccount>>> = adminRepository.observeAllUsers()
        .map<List<UserAccount>, UiState<List<UserAccount>>> { UiState.Success(it) }
        .catch { error ->
            val fs = unwrapFirestoreException(error) ?: return@catch
            emit(UiState.Error(fs.localizedMessage ?: "Failed to load users"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val serversState: StateFlow<UiState<List<VpnServer>>> = adminRepository.observeAllServers()
        .map<List<VpnServer>, UiState<List<VpnServer>>> { UiState.Success(it) }
        .catch { error ->
            val fs = unwrapFirestoreException(error) ?: return@catch
            emit(UiState.Error(fs.localizedMessage ?: "Failed to load servers"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val errorsState: StateFlow<UiState<List<ConnectionErrorEvent>>> = adminRepository.observeConnectionErrors()
        .map<List<ConnectionErrorEvent>, UiState<List<ConnectionErrorEvent>>> { UiState.Success(it) }
        .catch { error ->
            val fs = unwrapFirestoreException(error) ?: return@catch
            emit(UiState.Error(fs.localizedMessage ?: "Failed to load connection errors"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val auditLogsState: StateFlow<UiState<List<AuditLog>>> = adminRepository.observeAuditLogs()
        .map<List<AuditLog>, UiState<List<AuditLog>>> { UiState.Success(it) }
        .catch { error ->
            val fs = unwrapFirestoreException(error) ?: return@catch
            emit(UiState.Error(fs.localizedMessage ?: "Failed to load audit logs"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    fun loadDevicesForUser(targetUserId: String) {
        viewModelScope.launch {
            adminRepository.observeUserDevices(targetUserId)
                .catch { error ->
                    val fs = unwrapFirestoreException(error)
                    if (fs != null) _adminBanner.value = fs.localizedMessage
                }
                .collect { _selectedUserDevices.value = it }
        }
    }

    fun approveAndProvisionUser(
        targetUserId: String,
        targetDeviceId: String?,
        serverId: String,
        preferredIp: String? = null,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val res = adminRepository.approveAndProvisionUser(
                    targetUserId = targetUserId,
                    targetDeviceId = targetDeviceId,
                    serverId = serverId,
                    preferredIp = preferredIp,
                )
                _adminBanner.value = res.fold(
                    onSuccess = { ip -> "Provisioned user $targetUserId with VPN IP $ip" },
                    onFailure = { it.localizedMessage ?: "Provisioning failed" }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun createPreprovisionedAccount(
        accountId: String,
        email: String,
        displayName: String,
        bandwidthLimitMb: Long,
        activateImmediately: Boolean,
        serverId: String,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val res = adminRepository.createOrPreprovisionAccount(
                    accountId = accountId,
                    email = email,
                    displayName = displayName,
                    bandwidthLimitMbPerDay = bandwidthLimitMb,
                    activateImmediately = activateImmediately,
                    serverId = serverId,
                )
                _adminBanner.value = res.fold(
                    onSuccess = { "Created account for $email" },
                    onFailure = { it.localizedMessage ?: "Failed to create account" }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun setUserDisabled(targetUserId: String, disabled: Boolean, serverId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val res = adminRepository.setUserDisabled(targetUserId, disabled, serverId)
                _adminBanner.value = res.fold(
                    onSuccess = { if (disabled) "Disabled account $targetUserId" else "Re-enabled account $targetUserId" },
                    onFailure = { it.localizedMessage ?: "Status update failed" }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun revokePeer(targetUserId: String, deviceId: String, serverId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val res = adminRepository.revokeDevicePeer(targetUserId, deviceId, serverId)
                _adminBanner.value = res.fold(
                    onSuccess = { "Revoked peer $deviceId" },
                    onFailure = { it.localizedMessage ?: "Revocation failed" }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun setBandwidthLimit(targetUserId: String, limitMbPerDay: Long) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val res = adminRepository.setUserBandwidthLimit(targetUserId, limitMbPerDay)
                _adminBanner.value = res.fold(
                    onSuccess = { "Updated data cap to ${limitMbPerDay}MB/day" },
                    onFailure = { it.localizedMessage ?: "Failed to update bandwidth limit" }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun saveVpnServer(
        serverId: String,
        name: String,
        region: String,
        endpointHost: String,
        listenPort: Int,
        serverPublicKey: String,
        dnsServers: String,
        mtu: Int,
        serverStatus: ServerStatus,
        reachabilityNote: String,
        maxPeers: Int,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val res = adminRepository.upsertVpnServer(
                    serverId = serverId,
                    name = name,
                    region = region,
                    endpointHost = endpointHost,
                    listenPort = listenPort,
                    serverPublicKey = serverPublicKey,
                    dnsServers = dnsServers,
                    mtu = mtu,
                    serverStatus = serverStatus,
                    reachabilityNote = reachabilityNote,
                    maxPeers = maxPeers,
                )
                _adminBanner.value = res.fold(
                    onSuccess = { "Saved WireGuard server '$name'" },
                    onFailure = { it.localizedMessage ?: "Failed to save server" }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun generateOfflinePeerPass(
        label: String,
        server: VpnServer,
        bandwidthLimitMbPerDay: Long,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val res = adminRepository.generateOfflinePeerPass(
                    label = label,
                    server = server,
                    bandwidthLimitMbPerDay = bandwidthLimitMbPerDay,
                )
                res.fold(
                    onSuccess = { pass ->
                        _generatedOfflinePass.value = pass
                        _adminBanner.value = "Created Offline Peer Pass for '${pass.label}' (${pass.assignedIp}). Share it privately and apply the peer key on Ubuntu."
                    },
                    onFailure = { err ->
                        _adminBanner.value = err.localizedMessage ?: "Failed to generate offline peer pass"
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun clearGeneratedOfflinePass() {
        _generatedOfflinePass.value = null
    }

    fun toggleInternetRelease(released: Boolean, serverId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val res = adminRepository.setInternetReleased(released = released, serverId = serverId)
                _adminBanner.value = res.fold(
                    onSuccess = { it },
                    onFailure = { it.localizedMessage ?: "Failed to update internet release state" }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun updateSystemConfig(
        maxUsers: Int,
        defaultPort: Int,
        defaultDns: String,
        provisioningUrl: String,
        allowPublicSignup: Boolean,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val res = adminRepository.updateSystemConfig(
                    maxUsers = maxUsers,
                    defaultListenPort = defaultPort,
                    defaultDns = defaultDns,
                    provisioningEndpointUrl = provisioningUrl,
                    allowPublicSignup = allowPublicSignup,
                )
                _adminBanner.value = res.fold(
                    onSuccess = {
                        val lockText = if (allowPublicSignup) "Public Google sign-ups OPEN" else "Public Google sign-ups LOCKED (Admin & Offline Passes)"
                        "Updated global capacity (max $maxUsers users) • $lockText."
                    },
                    onFailure = { it.localizedMessage ?: "Failed to update system config" }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun clearBanner() {
        _adminBanner.value = null
    }

    private fun unwrapFirestoreException(error: Throwable): Throwable? {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val root = firestoreError ?: error
        Log.w(TAG, "Admin stream error for $currentUserId", root)
        return root
    }

    private companion object {
        const val TAG = "AdminViewModel"
    }
}
