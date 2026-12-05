package com.example.ui.screens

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
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ConnectionLog
import com.example.ui.theme.CoralContainer
import com.example.ui.theme.CoralError
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.EmeraldConnected
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NavyOutline
import com.example.ui.theme.NavySurface
import com.example.ui.theme.NavySurfaceElevated
import com.example.ui.viewmodel.DashboardBundle
import com.example.ui.viewmodel.UiState
import com.example.vpn.CaithVpnMonitorService
import com.example.vpn.WireGuardConfigBuilder
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun HistoryScreen(
    logsState: UiState<List<ConnectionLog>>,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Connection History",
                style = MaterialTheme.typography.headlineMedium,
            )

            when (logsState) {
                is UiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = CyberCyan)
                    }
                }
                is UiState.Error -> {
                    Card(colors = CardDefaults.cardColors(containerColor = CoralContainer)) {
                        Text(
                            text = logsState.message,
                            color = CoralError,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                is UiState.Success -> {
                    if (logsState.data.isEmpty()) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = NavySurface),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, NavyOutline, RoundedCornerShape(18.dp)),
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp).fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.History,
                                    contentDescription = null,
                                    tint = CyberCyan,
                                    modifier = Modifier.size(36.dp),
                                )
                                Text("No VPN sessions recorded yet", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Your real tunnel connections, carrier networks, duration, and transferred bytes will appear here.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        val formatter = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(logsState.data, key = { it.id.ifBlank { it.hashCode().toString() } }) { log ->
                                val isFailed = log.sessionStatus == "FAILED" || log.sessionStatus == "REVOKED"
                                val isLive = log.sessionStatus == "CONNECTED"
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = NavySurface),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(1.dp, NavyOutline, RoundedCornerShape(16.dp)),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = log.serverName,
                                                style = MaterialTheme.typography.titleMedium,
                                            )
                                            Surface(
                                                color = when {
                                                    isFailed -> CoralContainer
                                                    isLive -> EmeraldContainer
                                                    else -> NavySurfaceElevated
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                            ) {
                                                Text(
                                                    text = log.sessionStatus,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = when {
                                                        isFailed -> CoralError
                                                        isLive -> EmeraldConnected
                                                        else -> CyberCyan
                                                    },
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        Text(
                                            text = "IP ${log.assignedIp} • ${log.networkType} • ${log.createdAt?.toDate()?.let { formatter.format(it) } ?: "Pending"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = "Duration ${log.durationSeconds}s • ↓ ${CaithVpnMonitorService.formatBytesCompact(log.rxBytes)} • ↑ ${CaithVpnMonitorService.formatBytesCompact(log.txBytes)}",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        if (!log.errorMessage.isNullOrBlank()) {
                                            Text(
                                                text = log.errorMessage,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = CoralError,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    bundle: DashboardBundle,
    isSubmitting: Boolean,
    actionMessage: String?,
    onSaveSettings: (
        displayName: String,
        preferredNetwork: String,
        customDns: String,
        customPort: Int?,
        customMtu: Int,
        blockIpv6Leaks: Boolean,
        autoReconnect: Boolean,
        provisioningUrl: String,
    ) -> Unit,
    onRotateKeys: (deviceName: String) -> Unit,
    onOpenPrivacy: () -> Unit,
    onSignOut: () -> Unit,
    onToggleInternetRelease: (Boolean) -> Unit = {},
    onOpenAdmin: () -> Unit = {},
) {
    val acct = bundle.userAccount
    val prefs = bundle.preferences
    val currentDevice = bundle.devices.firstOrNull { it.id == bundle.localKeyMaterial?.deviceId }
    val primaryServer = bundle.servers.firstOrNull { it.id == bundle.selectedServerId }
        ?: bundle.servers.firstOrNull()

    var displayName by remember(acct?.displayName) { mutableStateOf(acct?.displayName.orEmpty()) }
    var preferredNetwork by remember(acct?.preferredNetwork) {
        mutableStateOf(acct?.preferredNetwork ?: "WIFI")
    }
    var customDns by remember(prefs.customDnsOverride) { mutableStateOf(prefs.customDnsOverride) }
    var customPortText by remember(prefs.customPortOverride) {
        mutableStateOf(prefs.customPortOverride?.toString().orEmpty())
    }
    var customMtuText by remember(prefs.customMtu) { mutableStateOf(prefs.customMtu.toString()) }
    var blockIpv6 by remember(prefs.blockIpv6Leaks) { mutableStateOf(prefs.blockIpv6Leaks) }
    var autoReconnect by remember(prefs.autoReconnectOnNetworkSwitch) {
        mutableStateOf(prefs.autoReconnectOnNetworkSwitch)
    }
    var provisioningUrl by remember(prefs.provisioningBackendUrl) {
        mutableStateOf(prefs.provisioningBackendUrl)
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Account & Tunnel Settings", style = MaterialTheme.typography.headlineMedium)

            if (bundle.isAdmin) {
                ReleaseInternetHeroCard(
                    internetReleased = bundle.systemConfig?.internetReleased ?: false,
                    releasedByEmail = bundle.systemConfig?.releasedByEmail,
                    gatewayReady = primaryServer != null &&
                        primaryServer.endpointHost.isNotBlank() &&
                        WireGuardConfigBuilder.isValidWireGuardKey(primaryServer.serverPublicKey),
                    isBusy = isSubmitting,
                    onToggleRelease = onToggleInternetRelease,
                    secondaryActionLabel = "Open Admin Console",
                    onSecondaryAction = onOpenAdmin,
                )
            }

            if (!actionMessage.isNullOrBlank()) {
                Card(colors = CardDefaults.cardColors(containerColor = NavySurfaceElevated)) {
                    Text(actionMessage, modifier = Modifier.padding(12.dp), color = CyberCyan)
                }
            }

            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("Account Display Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text("Default Network Carrier", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("WIFI", "SAFARICOM", "AIRTEL", "TELKOM").forEach { net ->
                    FilterChip(
                        selected = preferredNetwork == net,
                        onClick = { preferredNetwork = net },
                        label = { Text(net) },
                    )
                }
            }

            OutlinedTextField(
                value = customDns,
                onValueChange = { customDns = it },
                label = { Text("Custom DNS Override (optional, e.g. 1.1.1.1, 9.9.9.9)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = customPortText,
                    onValueChange = { customPortText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Port Override") },
                    placeholder = { Text("51820") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = customMtuText,
                    onValueChange = { customMtuText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Tunnel MTU") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            OutlinedTextField(
                value = provisioningUrl,
                onValueChange = { provisioningUrl = it },
                label = { Text("Provisioning Backend HTTPS URL (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = NavySurface),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, NavyOutline, RoundedCornerShape(16.dp)),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("IPv6 Leak Protection", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Captures ::/0 in WireGuard AllowedIPs to block carrier IPv6 leaks.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = blockIpv6, onCheckedChange = { blockIpv6 = it })
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Reconnect on Carrier Switch", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Re-establishes tunnel cleanly when switching Wi-Fi ↔ Safaricom/Airtel/Telkom.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = autoReconnect, onCheckedChange = { autoReconnect = it })
                    }
                }
            }

            Button(
                onClick = {
                    onSaveSettings(
                        displayName,
                        preferredNetwork,
                        customDns,
                        customPortText.toIntOrNull()?.takeIf { it in 1024..65535 },
                        customMtuText.toIntOrNull()?.coerceIn(1280, 1500) ?: 1280,
                        blockIpv6,
                        autoReconnect,
                        provisioningUrl,
                    )
                },
                enabled = !isSubmitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_settings_button"),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
            ) {
                Icon(Icons.Filled.Save, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Save Configuration")
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = NavySurface),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, NavyOutline, RoundedCornerShape(16.dp)),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Device WireGuard Public Key", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = bundle.localKeyMaterial?.publicKeyBase64.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = CyberCyan,
                    )
                    OutlinedButton(
                        onClick = { onRotateKeys(currentDevice?.deviceName ?: "Android Device") },
                        enabled = !isSubmitting,
                        modifier = Modifier.fillMaxWidth().testTag("rotate_keys_button"),
                    ) {
                        Icon(Icons.Filled.Key, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("Rotate Device Curve25519 Keys")
                    }
                }
            }

            OutlinedButton(
                onClick = onOpenPrivacy,
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("open_privacy_button"),
            ) {
                Text("Privacy & Security Architecture")
            }

            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sign_out_button"),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralError),
            ) {
                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Sign Out")
            }
        }
    }
}
