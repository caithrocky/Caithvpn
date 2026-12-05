package com.example.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AccountStatus
import com.example.data.AuditLog
import com.example.data.ConnectionErrorEvent
import com.example.data.DevicePeer
import com.example.data.PeerStatus
import com.example.data.ServerStatus
import com.example.data.SystemConfig
import com.example.data.UserAccount
import com.example.data.VpnServer
import com.example.ui.theme.AmberConnecting
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.CoralContainer
import com.example.ui.theme.CoralError
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.DeepBlueContainer
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.EmeraldConnected
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NavyOutline
import com.example.ui.theme.NavySurface
import com.example.ui.theme.NavySurfaceElevated
import com.example.ui.viewmodel.UiState
import com.example.vpn.CaithVpnMonitorService
import com.example.vpn.OfflinePeerPass
import com.example.vpn.OfflinePeerPassCodec
import com.example.vpn.WireGuardConfigBuilder

@Composable
fun AdminDashboardScreen(
    usersState: UiState<List<UserAccount>>,
    serversState: UiState<List<VpnServer>>,
    errorsState: UiState<List<ConnectionErrorEvent>>,
    auditLogsState: UiState<List<AuditLog>>,
    systemConfig: SystemConfig?,
    selectedUserDevices: List<DevicePeer>,
    generatedOfflinePass: OfflinePeerPass?,
    adminBanner: String?,
    isBusy: Boolean,
    onLoadUserDevices: (String) -> Unit,
    onApproveProvisionUser: (userId: String, deviceId: String?, serverId: String, preferredIp: String?) -> Unit,
    onCreateAccount: (id: String, email: String, name: String, capMb: Long, activate: Boolean, serverId: String) -> Unit,
    onGenerateOfflinePass: (label: String, server: VpnServer, capMb: Long) -> Unit,
    onClearGeneratedOfflinePass: () -> Unit,
    onToggleInternetRelease: (released: Boolean, serverId: String) -> Unit,
    onSetUserDisabled: (userId: String, disabled: Boolean, serverId: String) -> Unit,
    onRevokePeer: (userId: String, deviceId: String, serverId: String) -> Unit,
    onSetBandwidthLimit: (userId: String, limitMb: Long) -> Unit,
    onSaveServer: (
        serverId: String,
        name: String,
        region: String,
        endpointHost: String,
        listenPort: Int,
        serverPublicKey: String,
        dnsServers: String,
        mtu: Int,
        status: ServerStatus,
        reachabilityNote: String,
        maxPeers: Int,
    ) -> Unit,
    onSaveSystemConfig: (maxUsers: Int, defaultPort: Int, defaultDns: String, provisioningUrl: String, allowPublicSignup: Boolean) -> Unit,
    onClearBanner: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showCreateUserDialog by remember { mutableStateOf(false) }
    var showOfflinePassDialog by remember { mutableStateOf(false) }
    var showServerMissingForPassDialog by remember { mutableStateOf(false) }
    var inspectDevicesForUser by remember { mutableStateOf<UserAccount?>(null) }
    var bandwidthTargetUser by remember { mutableStateOf<UserAccount?>(null) }

    val usersList = (usersState as? UiState.Success)?.data.orEmpty()
    val serversList = (serversState as? UiState.Success)?.data.orEmpty()
    val activeCount = usersList.count { it.parsedStatus == AccountStatus.ACTIVE }
    val maxUsers = (systemConfig?.maxUsers ?: 10L).toInt()
    val primaryServer = serversList.firstOrNull()
    val primaryServerId = primaryServer?.id ?: "home_primary"

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.AdminPanelSettings, contentDescription = null, tint = CyberCyan)
                    Text("Admin Console", style = MaterialTheme.typography.headlineMedium)
                }
                Surface(
                    color = NavySurfaceElevated,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = "$activeCount / $maxUsers Active",
                        style = MaterialTheme.typography.labelLarge,
                        color = CyberCyan,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            if (!adminBanner.isNullOrBlank()) {
                Card(colors = CardDefaults.cardColors(containerColor = NavySurfaceElevated)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(adminBanner, modifier = Modifier.weight(1f), color = CyberCyan)
                        TextButton(onClick = onClearBanner) { Text("OK") }
                    }
                }
            }

            ReleaseInternetHeroCard(
                internetReleased = systemConfig?.internetReleased ?: false,
                releasedByEmail = systemConfig?.releasedByEmail,
                gatewayReady = primaryServer != null &&
                    primaryServer.endpointHost.isNotBlank() &&
                    WireGuardConfigBuilder.isValidWireGuardKey(primaryServer.serverPublicKey),
                isBusy = isBusy,
                onToggleRelease = { nextState ->
                    onToggleInternetRelease(nextState, primaryServerId)
                },
                secondaryActionLabel = "Issue Offline Pass",
                onSecondaryAction = {
                    val srv = primaryServer
                    if (srv == null || srv.endpointHost.isBlank() || !WireGuardConfigBuilder.isValidWireGuardKey(srv.serverPublicKey)) {
                        showServerMissingForPassDialog = true
                    } else {
                        showOfflinePassDialog = true
                    }
                },
            )

            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = NavySurface,
                contentColor = CyberCyan,
            ) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Users & Peers") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Server & Limits") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Errors & Audit") })
            }

            when (selectedTab) {
                0 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { showCreateUserDialog = true },
                            modifier = Modifier.weight(1f).testTag("admin_create_user_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Create User")
                        }
                        OutlinedButton(
                            onClick = {
                                val srv = primaryServer
                                if (srv == null || srv.endpointHost.isBlank() || !WireGuardConfigBuilder.isValidWireGuardKey(srv.serverPublicKey)) {
                                    showServerMissingForPassDialog = true
                                } else {
                                    showOfflinePassDialog = true
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("admin_generate_offline_pass_button"),
                        ) {
                            Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(18.dp), tint = CyberCyan)
                            Spacer(Modifier.size(6.dp))
                            Text("Offline Pass", color = CyberCyan)
                        }
                    }

                    when (usersState) {
                        is UiState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = CyberCyan)
                        }
                        is UiState.Error -> Text(usersState.message, color = CoralError)
                        is UiState.Success -> {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                items(usersState.data, key = { it.userId.ifBlank { it.id } }) { user ->
                                    AdminUserCard(
                                        user = user,
                                        isBusy = isBusy,
                                        onApprove = {
                                            onApproveProvisionUser(user.userId, null, primaryServerId, null)
                                        },
                                        onToggleDisabled = {
                                            onSetUserDisabled(
                                                user.userId,
                                                user.parsedStatus == AccountStatus.ACTIVE,
                                                primaryServerId,
                                            )
                                        },
                                        onInspectDevices = {
                                            onLoadUserDevices(user.userId)
                                            inspectDevicesForUser = user
                                        },
                                        onEditBandwidth = { bandwidthTargetUser = user },
                                    )
                                }
                            }
                        }
                    }
                }

                1 -> {
                    ServerAndLimitsTab(
                        existingServer = serversList.firstOrNull(),
                        systemConfig = systemConfig,
                        isBusy = isBusy,
                        onSaveServer = onSaveServer,
                        onSaveSystemConfig = onSaveSystemConfig,
                    )
                }

                2 -> {
                    ErrorsAndAuditTab(errorsState = errorsState, auditLogsState = auditLogsState)
                }
            }
        }
    }

    if (showCreateUserDialog) {
        CreateUserDialog(
            onDismiss = { showCreateUserDialog = false },
            onCreate = { id, email, name, capMb, activate ->
                onCreateAccount(id, email, name, capMb, activate, primaryServerId)
                showCreateUserDialog = false
            },
        )
    }

    if (showServerMissingForPassDialog) {
        AlertDialog(
            onDismissRequest = { showServerMissingForPassDialog = false },
            title = { Text("Configure WireGuard Gateway First") },
            text = {
                Text(
                    "Set your WireGuard server Endpoint Host/IP and 44-char Server Public Key in the 'Server & Limits' tab before generating Offline Peer Passes."
                )
            },
            confirmButton = {
                Button(onClick = {
                    showServerMissingForPassDialog = false
                    selectedTab = 1
                }) { Text("Go to Server & Limits") }
            },
            dismissButton = {
                TextButton(onClick = { showServerMissingForPassDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showOfflinePassDialog && primaryServer != null) {
        GenerateOfflinePassDialog(
            server = primaryServer,
            onDismiss = { showOfflinePassDialog = false },
            onGenerate = { label, capMb ->
                onGenerateOfflinePass(label, primaryServer, capMb)
                showOfflinePassDialog = false
            },
        )
    }

    generatedOfflinePass?.let { pass ->
        GeneratedOfflinePassResultDialog(
            pass = pass,
            onDismiss = onClearGeneratedOfflinePass,
        )
    }

    inspectDevicesForUser?.let { targetUser ->
        AlertDialog(
            onDismissRequest = { inspectDevicesForUser = null },
            title = { Text("Peers for ${targetUser.displayName}") },
            text = {
                if (selectedUserDevices.isEmpty()) {
                    Text("No registered device keys yet for this user.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        selectedUserDevices.forEach { dev ->
                            Card(colors = CardDefaults.cardColors(containerColor = NavySurfaceElevated)) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text("${dev.deviceName} (${dev.peerStatus})", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = "IP: ${dev.assignedIp ?: "Unassigned"} • Key: ${dev.publicKey.take(16)}...",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                    )
                                    Text(
                                        text = "↓ ${CaithVpnMonitorService.formatBytesCompact(dev.rxBytes)} / ↑ ${CaithVpnMonitorService.formatBytesCompact(dev.txBytes)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (dev.parsedStatus != PeerStatus.ACTIVE) {
                                            Button(
                                                onClick = {
                                                    onApproveProvisionUser(targetUser.userId, dev.id, primaryServerId, null)
                                                },
                                            ) { Text("Provision") }
                                        }
                                        if (dev.parsedStatus != PeerStatus.REVOKED) {
                                            OutlinedButton(
                                                onClick = {
                                                    onRevokePeer(targetUser.userId, dev.id, primaryServerId)
                                                },
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralError),
                                            ) { Text("Revoke Peer") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectDevicesForUser = null }) { Text("Close") }
            },
        )
    }

    bandwidthTargetUser?.let { target ->
        var capText by remember { mutableStateOf(target.bandwidthLimitMbPerDay.toString()) }
        AlertDialog(
            onDismissRequest = { bandwidthTargetUser = null },
            title = { Text("Daily Data Limit (${target.displayName})") },
            text = {
                OutlinedTextField(
                    value = capText,
                    onValueChange = { capText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Limit in MB/day (0 = Unlimited)") },
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(onClick = {
                    onSetBandwidthLimit(target.userId, capText.toLongOrNull() ?: 0L)
                    bandwidthTargetUser = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { bandwidthTargetUser = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun AdminUserCard(
    user: UserAccount,
    isBusy: Boolean,
    onApprove: () -> Unit,
    onToggleDisabled: () -> Unit,
    onInspectDevices: () -> Unit,
    onEditBandwidth: () -> Unit,
) {
    val isActive = user.parsedStatus == AccountStatus.ACTIVE
    Card(
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, NavyOutline, RoundedCornerShape(16.dp)),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(user.displayName, style = MaterialTheme.typography.titleMedium)
                    Text(user.email, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Surface(
                    color = if (isActive) EmeraldContainer else AmberContainer,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = user.accountStatus,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isActive) EmeraldConnected else AmberConnecting,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Text(
                text = "VPN IP: ${user.assignedIp ?: "Unassigned"} • Traffic: ${CaithVpnMonitorService.formatBytesCompact(user.bytesUsedTotal)} • Cap: ${if (user.bandwidthLimitMbPerDay == 0L) "Unlimited" else "${user.bandwidthLimitMbPerDay} MB/day"}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = JetBrainsMonoFontFamily,
                color = CyberCyan,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isActive) {
                    Button(
                        onClick = onApprove,
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                    ) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Approve & Assign IP")
                    }
                } else {
                    OutlinedButton(
                        onClick = onToggleDisabled,
                        enabled = !isBusy,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralError),
                    ) {
                        Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Disable")
                    }
                }
                OutlinedButton(onClick = onInspectDevices) {
                    Icon(Icons.Filled.Devices, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Peers")
                }
                OutlinedButton(onClick = onEditBandwidth) { Text("Cap") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerAndLimitsTab(
    existingServer: VpnServer?,
    systemConfig: SystemConfig?,
    isBusy: Boolean,
    onSaveServer: (
        serverId: String,
        name: String,
        region: String,
        endpointHost: String,
        listenPort: Int,
        serverPublicKey: String,
        dnsServers: String,
        mtu: Int,
        status: ServerStatus,
        reachabilityNote: String,
        maxPeers: Int,
    ) -> Unit,
    onSaveSystemConfig: (maxUsers: Int, defaultPort: Int, defaultDns: String, provisioningUrl: String, allowPublicSignup: Boolean) -> Unit,
) {
    var name by remember(existingServer?.name) { mutableStateOf(existingServer?.name ?: "Home Fiber Gateway") }
    var region by remember(existingServer?.region) { mutableStateOf(existingServer?.region ?: "Ubuntu Home Server") }
    var endpointHost by remember(existingServer?.endpointHost) { mutableStateOf(existingServer?.endpointHost.orEmpty()) }
    var listenPort by remember(existingServer?.listenPort) { mutableStateOf((existingServer?.listenPort ?: 51820L).toString()) }
    var serverPubKey by remember(existingServer?.serverPublicKey) { mutableStateOf(existingServer?.serverPublicKey.orEmpty()) }
    var dnsServers by remember(existingServer?.dnsServers) { mutableStateOf(existingServer?.dnsServers ?: "1.1.1.1, 9.9.9.9") }
    var mtu by remember(existingServer?.mtu) { mutableStateOf((existingServer?.mtu ?: 1280L).toString()) }
    var status by remember(existingServer?.serverStatus) { mutableStateOf(existingServer?.parsedStatus ?: ServerStatus.UNVERIFIED) }
    var reachNote by remember(existingServer?.reachabilityNote) {
        mutableStateOf(existingServer?.reachabilityNote ?: "Forward UDP 51820 on router or configure VPS relay if behind CGNAT.")
    }

    var maxUsersText by remember(systemConfig?.maxUsers) { mutableStateOf((systemConfig?.maxUsers ?: 10L).toString()) }
    var provUrlText by remember(systemConfig?.provisioningEndpointUrl) {
        mutableStateOf(systemConfig?.provisioningEndpointUrl.orEmpty())
    }
    var allowPublicSignup by remember(systemConfig?.allowPublicSignup) {
        mutableStateOf(systemConfig?.allowPublicSignup ?: true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("WireGuard Gateway Configuration", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Server Name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = region, onValueChange = { region = it }, label = { Text("Region / ISP") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            value = endpointHost,
            onValueChange = { endpointHost = it },
            label = { Text("Public IP / DDNS Hostname / Relay Host") },
            modifier = Modifier.fillMaxWidth().testTag("admin_server_host_input"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = listenPort,
                onValueChange = { listenPort = it.filter { ch -> ch.isDigit() } },
                label = { Text("UDP Port") },
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = mtu,
                onValueChange = { mtu = it.filter { ch -> ch.isDigit() } },
                label = { Text("MTU") },
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = serverPubKey,
            onValueChange = { serverPubKey = it },
            label = { Text("Server WireGuard Public Key (44-char Base64)") },
            modifier = Modifier.fillMaxWidth().testTag("admin_server_pubkey_input"),
        )
        OutlinedTextField(value = dnsServers, onValueChange = { dnsServers = it }, label = { Text("DNS Servers") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = reachNote, onValueChange = { reachNote = it }, label = { Text("CGNAT / Reachability Note") }, modifier = Modifier.fillMaxWidth())

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ServerStatus.entries.forEach { st ->
                FilterChip(selected = status == st, onClick = { status = st }, label = { Text(st.name) })
            }
        }

        Button(
            onClick = {
                onSaveServer(
                    existingServer?.id ?: "home_primary",
                    name,
                    region,
                    endpointHost,
                    listenPort.toIntOrNull() ?: 51820,
                    serverPubKey,
                    dnsServers,
                    mtu.toIntOrNull() ?: 1280,
                    status,
                    reachNote,
                    maxUsersText.toIntOrNull() ?: 10,
                )
            },
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth().testTag("admin_save_server_button"),
            colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
        ) {
            Icon(Icons.Filled.Save, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text("Save WireGuard Gateway")
        }

        Spacer(Modifier.height(8.dp))
        Text("Community Capacity & Access Control", style = MaterialTheme.typography.titleLarge)
        Card(
            colors = CardDefaults.cardColors(containerColor = NavySurface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, NavyOutline, RoundedCornerShape(14.dp)),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Lock Public Google Sign-Ups", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (!allowPublicSignup) {
                            "LOCKED: Non-admin users cannot sign up online; friends connect freely with Admin Offline Peer Passes."
                        } else {
                            "OPEN: Authenticated Google users may register devices for Admin approval."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (!allowPublicSignup) CyberCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = !allowPublicSignup,
                    onCheckedChange = { locked -> allowPublicSignup = !locked },
                    modifier = Modifier.testTag("admin_lock_public_signup_switch"),
                )
            }
        }
        OutlinedTextField(
            value = maxUsersText,
            onValueChange = { maxUsersText = it.filter { ch -> ch.isDigit() } },
            label = { Text("Maximum Active Users (Initial: 10)") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = provUrlText,
            onValueChange = { provUrlText = it },
            label = { Text("Cloud Functions Provisioning HTTPS URL (optional)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                onSaveSystemConfig(
                    maxUsersText.toIntOrNull()?.coerceIn(1, 250) ?: 10,
                    listenPort.toIntOrNull()?.coerceIn(1024, 65535) ?: 51820,
                    dnsServers,
                    provUrlText,
                    allowPublicSignup,
                )
            },
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth().testTag("admin_save_system_config_button"),
        ) {
            Text("Update Global Limits & Access Policy")
        }
    }
}

@Composable
private fun ErrorsAndAuditTab(
    errorsState: UiState<List<ConnectionErrorEvent>>,
    auditLogsState: UiState<List<AuditLog>>,
) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Text("Recent Connection Errors", style = MaterialTheme.typography.titleLarge, color = CoralError)
        }
        val errors = (errorsState as? UiState.Success)?.data.orEmpty()
        if (errors.isEmpty()) {
            item { Text("No tunnel error events recorded.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(errors, key = { "err_${it.id.ifBlank { it.hashCode().toString() }}" }) { err ->
                Card(colors = CardDefaults.cardColors(containerColor = CoralContainer)) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${err.errorCode} • ${err.networkType}", style = MaterialTheme.typography.titleMedium, color = CoralError)
                        Text(err.errorMessage, style = MaterialTheme.typography.bodyMedium)
                        Text("User: ${err.userId} | Device: ${err.deviceId}", style = MaterialTheme.typography.labelSmall, fontFamily = JetBrainsMonoFontFamily)
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            Text("Admin Audit Trail", style = MaterialTheme.typography.titleLarge, color = CyberCyan)
        }
        val audits = (auditLogsState as? UiState.Success)?.data.orEmpty()
        if (audits.isEmpty()) {
            item { Text("No audit events yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(audits, key = { "aud_${it.id.ifBlank { it.hashCode().toString() }}" }) { log ->
                Card(colors = CardDefaults.cardColors(containerColor = NavySurface)) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${log.action} → ${log.targetUserId}", style = MaterialTheme.typography.titleMedium, color = CyberCyan)
                        Text(log.details, style = MaterialTheme.typography.bodyMedium)
                        Text("By ${log.actorEmail}", style = MaterialTheme.typography.labelSmall, fontFamily = JetBrainsMonoFontFamily)
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateUserDialog(
    onDismiss: () -> Unit,
    onCreate: (id: String, email: String, name: String, capMb: Long, activate: Boolean) -> Unit,
) {
    var email by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var capMb by remember { mutableStateOf("0") }
    var activate by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create / Pre-Provision Account") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Member Email") }, singleLine = true)
                OutlinedTextField(value = displayName, onValueChange = { displayName = it }, label = { Text("Display Name") }, singleLine = true)
                OutlinedTextField(
                    value = capMb,
                    onValueChange = { capMb = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Daily Cap MB (0 = unlimited)") },
                    singleLine = true,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = activate, onCheckedChange = { activate = it })
                    Text("Activate & allocate VPN IP immediately")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val generatedId = "member_${email.substringBefore("@").replace(Regex("[^a-zA-Z0-9]"), "_")}_${System.currentTimeMillis() % 10000}"
                    onCreate(generatedId, email, displayName, capMb.toLongOrNull() ?: 0L, activate)
                },
                enabled = email.contains("@"),
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun GenerateOfflinePassDialog(
    server: VpnServer,
    onDismiss: () -> Unit,
    onGenerate: (label: String, capMb: Long) -> Unit,
) {
    var label by remember { mutableStateOf("") }
    var capMb by remember { mutableStateOf("0") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Generate Offline Peer Pass") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Creates an active peer IP on ${server.name} (${server.endpointHost}:${server.listenPort}) with local Curve25519 keys. Your friend does NOT need Google sign-in or internet login first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Friend / Device Label (e.g. Alex Phone)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = capMb,
                    onValueChange = { capMb = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Daily Cap MB (0 = unlimited)") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onGenerate(label.ifBlank { "Friend Device" }, capMb.toLongOrNull() ?: 0L) },
            ) { Text("Generate Pass") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun GeneratedOfflinePassResultDialog(
    pass: OfflinePeerPass,
    onDismiss: () -> Unit,
) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val encodedToken = remember(pass) { OfflinePeerPassCodec.encode(pass) }
    val wgCmd = remember(pass) { OfflinePeerPassCodec.formatUbuntuWgCommand(pass.clientPublicKeyBase64, pass.assignedIp) }
    var copiedNotice by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Offline Pass Ready (${pass.assignedIp})") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "1) Share the CAITH1 pass below privately with ${pass.label} (Nearby Share, Bluetooth, SMS, or WhatsApp). Their private key is inside this pass and was NOT stored in Firestore.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Surface(color = NavySurfaceElevated, shape = RoundedCornerShape(10.dp)) {
                    Text(
                        text = encodedToken,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Button(
                    onClick = {
                        clipboard.setText(AnnotatedString(encodedToken))
                        copiedNotice = "Copied CAITH1 pass to clipboard."
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Copy CAITH1 Pass")
                }

                Text(
                    text = "2) Register this peer public key on your Ubuntu WireGuard server:",
                    style = MaterialTheme.typography.bodySmall,
                )
                Surface(color = NavySurfaceElevated, shape = RoundedCornerShape(10.dp)) {
                    Text(
                        text = wgCmd,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = CyberCyan,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(wgCmd))
                        copiedNotice = "Copied Ubuntu 'wg set' command."
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Copy Ubuntu Command")
                }

                copiedNotice?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = CyberCyan)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
    )
}

@Composable
fun ReleaseInternetHeroCard(
    internetReleased: Boolean,
    releasedByEmail: String?,
    gatewayReady: Boolean,
    isBusy: Boolean,
    onToggleRelease: (Boolean) -> Unit,
    secondaryActionLabel: String,
    onSecondaryAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val accentColor by animateColorAsState(
        targetValue = if (internetReleased) EmeraldConnected else ElectricBlue,
        label = "release_accent",
    )
    val bgBrush = if (internetReleased) {
        Brush.verticalGradient(listOf(EmeraldContainer.copy(alpha = 0.85f), NavySurfaceElevated))
    } else {
        Brush.verticalGradient(listOf(DeepBlueContainer.copy(alpha = 0.85f), NavySurfaceElevated))
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = NavySurfaceElevated),
        shape = RoundedCornerShape(22.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(bgBrush)
            .border(1.5.dp, accentColor.copy(alpha = 0.7f), RoundedCornerShape(22.dp)),
    ) {
        Column(
            modifier = Modifier
                .background(bgBrush)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (internetReleased) Icons.Filled.WifiTethering else Icons.Filled.Wifi,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(24.dp),
                    )
                    Text(
                        text = if (internetReleased) "WI-FI INTERNET RELEASED" else "ADMIN INTERNET GATEWAY",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                    )
                }
                Surface(
                    color = if (internetReleased) EmeraldContainer else AmberContainer,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = if (internetReleased) "OPEN FOR PASSES" else "PAUSED",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (internetReleased) EmeraldConnected else AmberConnecting,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Text(
                text = if (internetReleased) {
                    val by = releasedByEmail?.takeIf { it.isNotBlank() }?.let { " by $it" }.orEmpty()
                    "Home Wi-Fi gateway is OPEN$by. Public sign-ups are locked—offline users connect freely via Offline Peer Passes or local Wi-Fi Hotspot."
                } else {
                    "Tap the button below to release your uploaded home Wi-Fi gateway so offline users can connect freely without signing up."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!gatewayReady) {
                Text(
                    text = "Tip: Configure your Ubuntu WireGuard host & key in Server & Limits for remote cellular peers, or use Android Hotspot for nearby friends.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberConnecting,
                )
            }

            Button(
                onClick = { onToggleRelease(!internetReleased) },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("release_internet_hero_button"),
            ) {
                Icon(
                    imageVector = if (internetReleased) Icons.Filled.PauseCircle else Icons.Filled.WifiTethering,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.size(10.dp))
                Text(
                    text = if (internetReleased) "INTERNET RELEASED — TAP TO PAUSE" else "RELEASE INTERNET",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onSecondaryAction,
                    modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
                ) {
                    Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp), tint = CyberCyan)
                    Spacer(Modifier.size(6.dp))
                    Text(secondaryActionLabel, color = CyberCyan)
                }
                OutlinedButton(
                    onClick = {
                        runCatching {
                            val intent = Intent(Settings.ACTION_WIRELESS_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        }
                    },
                    modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
                ) {
                    Icon(Icons.Filled.Wifi, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Wi-Fi & Hotspot")
                }
            }
        }
    }
}
