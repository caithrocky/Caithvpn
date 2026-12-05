package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AccountStatus
import com.example.data.PeerStatus
import com.example.data.VpnServer
import com.example.ui.theme.AmberConnecting
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.CoralContainer
import com.example.ui.theme.CoralError
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.EmeraldConnected
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NavyDeep
import com.example.ui.theme.NavyOutline
import com.example.ui.theme.NavySurface
import com.example.ui.theme.NavySurfaceElevated
import com.example.ui.viewmodel.DashboardBundle
import com.example.vpn.CaithVpnMonitorService
import com.example.vpn.VpnConnectionState
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun VpnDashboardScreen(
    bundle: DashboardBundle,
    vpnState: VpnConnectionState,
    actionMessage: String?,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onSelectServer: (String) -> Unit,
    onRequestBackendProvisioning: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenAdmin: () -> Unit,
    onClearMessage: () -> Unit,
) {
    var showServerPicker by remember { mutableStateOf(false) }

    val selectedServer: VpnServer? = bundle.servers.firstOrNull { it.id == bundle.selectedServerId }
        ?: bundle.servers.firstOrNull()
    val currentDevice = bundle.devices.firstOrNull { it.id == bundle.localKeyMaterial?.deviceId }
        ?: bundle.devices.firstOrNull()
    val assignedIp = currentDevice?.assignedIp ?: bundle.userAccount?.assignedIp ?: "Unassigned"

    var nowEpochMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(vpnState) {
        while (vpnState is VpnConnectionState.Connected) {
            nowEpochMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val (statusLabel, statusColor, statusBg) = when (vpnState) {
        is VpnConnectionState.Disconnected -> Triple("Disconnected", MaterialTheme.colorScheme.onSurfaceVariant, NavySurfaceElevated)
        is VpnConnectionState.Connecting -> Triple("Connecting", AmberConnecting, AmberContainer)
        is VpnConnectionState.Connected -> Triple("Connected", EmeraldConnected, EmeraldContainer)
        is VpnConnectionState.Reconnecting -> Triple("Reconnecting", AmberConnecting, AmberContainer)
        is VpnConnectionState.ConnectionFailed -> Triple("Connection failed", CoralError, CoralContainer)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(NavyDeep, NavySurface.copy(alpha = 0.7f), NavyDeep))),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top Status Pill
            Surface(
                color = statusBg,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .border(1.dp, statusColor.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                    .testTag("vpn_status_badge"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Text(
                        text = statusLabel.uppercase(),
                        style = MaterialTheme.typography.labelLarge,
                        color = statusColor,
                    )
                }
            }

            if (!actionMessage.isNullOrBlank()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = NavySurfaceElevated),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, ElectricBlue.copy(alpha = 0.5f), RoundedCornerShape(14.dp)),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = actionMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onClearMessage) { Text("Dismiss", color = CyberCyan) }
                    }
                }
            }

            // Gateway Internet Release Banner (when systemConfig exists)
            val sysCfg = bundle.systemConfig
            if (sysCfg != null) {
                Surface(
                    color = if (sysCfg.internetReleased) EmeraldContainer else AmberContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("gateway_release_status_chip"),
                ) {
                    Text(
                        text = if (sysCfg.internetReleased) {
                            "GATEWAY OPEN • RELEASED BY ADMIN"
                        } else {
                            "GATEWAY PAUSED BY ADMIN"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (sysCfg.internetReleased) EmeraldConnected else AmberConnecting,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            // Hero CONNECT / DISCONNECT Power Ring
            val allowedByRelease = bundle.isAdmin || (sysCfg?.internetReleased ?: true)
            VpnPowerButton(
                vpnState = vpnState,
                enabled = bundle.userAccount?.parsedStatus == AccountStatus.ACTIVE &&
                    currentDevice?.parsedStatus == PeerStatus.ACTIVE &&
                    selectedServer != null &&
                    allowedByRelease,
                onClick = {
                    when (vpnState) {
                        is VpnConnectionState.Connected,
                        is VpnConnectionState.Connecting,
                        is VpnConnectionState.Reconnecting -> onDisconnectClick()
                        is VpnConnectionState.Disconnected,
                        is VpnConnectionState.ConnectionFailed -> onConnectClick()
                    }
                },
            )

            // Live Stage or Failure Reason
            when (vpnState) {
                is VpnConnectionState.Connecting -> {
                    Text(
                        text = vpnState.stage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AmberConnecting,
                    )
                }
                is VpnConnectionState.Reconnecting -> {
                    Text(
                        text = vpnState.reason,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AmberConnecting,
                    )
                }
                is VpnConnectionState.ConnectionFailed -> {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CoralContainer),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, CoralError.copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(Icons.Filled.ErrorOutline, contentDescription = "Failure", tint = CoralError)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Tunnel Failed (${vpnState.errorCode})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = CoralError,
                                )
                                Text(
                                    text = vpnState.reason,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
                else -> Unit
            }

            // Duration + Upload / Download Telemetry Row
            val durationStr = if (vpnState is VpnConnectionState.Connected) {
                formatDuration((nowEpochMs - vpnState.connectedSinceEpochMs) / 1000L)
            } else "00:00:00"
            val rxBytes = (vpnState as? VpnConnectionState.Connected)?.rxBytes ?: 0L
            val txBytes = (vpnState as? VpnConnectionState.Connected)?.txBytes ?: 0L
            val rxSpeed = (vpnState as? VpnConnectionState.Connected)?.rxBytesPerSec ?: 0L
            val txSpeed = (vpnState as? VpnConnectionState.Connected)?.txBytesPerSec ?: 0L

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TelemetryMetricCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Filled.ArrowDownward,
                    iconTint = CyberCyan,
                    label = "DOWNLOAD",
                    value = CaithVpnMonitorService.formatBytesCompact(rxBytes),
                    subValue = "${CaithVpnMonitorService.formatBytesCompact(rxSpeed)}/s",
                )
                TelemetryMetricCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Filled.ArrowUpward,
                    iconTint = ElectricBlue,
                    label = "UPLOAD",
                    value = CaithVpnMonitorService.formatBytesCompact(txBytes),
                    subValue = "${CaithVpnMonitorService.formatBytesCompact(txSpeed)}/s",
                )
            }

            // Assigned VPN Address & Duration Card
            Card(
                colors = CardDefaults.cardColors(containerColor = NavySurface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, NavyOutline, RoundedCornerShape(18.dp)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "ASSIGNED VPN IP",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = assignedIp,
                            style = MaterialTheme.typography.titleLarge,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = CyberCyan,
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "DURATION",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = durationStr,
                            style = MaterialTheme.typography.titleLarge,
                            fontFamily = JetBrainsMonoFontFamily,
                        )
                    }
                }
            }

            // Selected Server Card
            Card(
                colors = CardDefaults.cardColors(containerColor = NavySurface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, NavyOutline, RoundedCornerShape(18.dp))
                    .clickable(enabled = bundle.servers.isNotEmpty()) { showServerPicker = true }
                    .testTag("selected_server_card"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Dns, contentDescription = "VPN Gateway", tint = ElectricBlue)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = selectedServer?.name ?: "No Gateway Provisioned",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = if (selectedServer != null) {
                                    "${selectedServer.region} • ${selectedServer.endpointHost}:${bundle.preferences.customPortOverride ?: selectedServer.listenPort}"
                                } else {
                                    "Pending server allocation by administrator"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (bundle.servers.size > 1) {
                        Text("Change", style = MaterialTheme.typography.labelLarge, color = CyberCyan)
                    }
                }
            }

            // Account Information & Provisioning Status Card
            val acct = bundle.userAccount
            Card(
                colors = CardDefaults.cardColors(containerColor = NavySurface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, NavyOutline, RoundedCornerShape(18.dp)),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Person, contentDescription = null, tint = CyberCyan)
                            Column {
                                Text(
                                    text = acct?.displayName ?: "Member",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = acct?.email.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Surface(
                            color = if (acct?.parsedStatus == AccountStatus.ACTIVE) EmeraldContainer else AmberContainer,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = acct?.accountStatus ?: "PENDING",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (acct?.parsedStatus == AccountStatus.ACTIVE) EmeraldConnected else AmberConnecting,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }

                    if (acct != null && acct.bandwidthLimitMbPerDay > 0L) {
                        val usedMb = acct.bytesUsedTotal / (1024f * 1024f)
                        val progress = (usedMb / acct.bandwidthLimitMbPerDay.toFloat()).coerceIn(0f, 1f)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Data Quota: ${String.format(Locale.US, "%.1f", usedMb)} MB / ${acct.bandwidthLimitMbPerDay} MB",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                                color = if (progress > 0.85f) CoralError else CyberCyan,
                            )
                        }
                    }

                    if (acct?.parsedStatus != AccountStatus.ACTIVE || currentDevice?.parsedStatus != PeerStatus.ACTIVE) {
                        Text(
                            text = "Your account or device peer (${currentDevice?.peerStatus ?: "UNREGISTERED"}) must be approved and assigned a tunnel IP in 10.20.0.2–10.20.0.11 before connecting.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = AmberConnecting,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = onRequestBackendProvisioning,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Sync Provisioning")
                            }
                            if (bundle.isAdmin) {
                                Button(
                                    onClick = onOpenAdmin,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                                ) {
                                    Text("Open Admin")
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = EmeraldConnected, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "Device Key Active • ${currentDevice.deviceName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = onOpenDiagnostics) {
                                Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Diagnostics")
                            }
                        }
                        if (bundle.isAdmin) {
                            Button(
                                onClick = onOpenAdmin,
                                modifier = Modifier.fillMaxWidth().testTag("dashboard_open_admin_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                            ) {
                                Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Open Admin Console")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showServerPicker) {
        AlertDialog(
            onDismissRequest = { showServerPicker = false },
            title = { Text("Select VPN Gateway") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    bundle.servers.forEach { srv ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (srv.id == selectedServer?.id) ElectricBlue.copy(alpha = 0.2f) else NavySurfaceElevated
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectServer(srv.id)
                                    showServerPicker = false
                                },
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(srv.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${srv.region} • ${srv.endpointHost}:${srv.listenPort} (${srv.serverStatus})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showServerPicker = false }) { Text("Close") }
            },
        )
    }
}

@Composable
private fun VpnPowerButton(
    vpnState: VpnConnectionState,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val isConnectingOrReconnecting = vpnState is VpnConnectionState.Connecting ||
        vpnState is VpnConnectionState.Reconnecting
    val isConnected = vpnState is VpnConnectionState.Connected

    val transition = rememberInfiniteTransition(label = "vpn_pulse")
    val pulseScale by transition.animateFloat(
        initialValue = 1f,
        targetValue = if (isConnectingOrReconnecting || isConnected) 1.12f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_scale",
    )

    val ringColor by animateColorAsState(
        targetValue = when (vpnState) {
            is VpnConnectionState.Connected -> EmeraldConnected
            is VpnConnectionState.Connecting,
            is VpnConnectionState.Reconnecting -> AmberConnecting
            is VpnConnectionState.ConnectionFailed -> CoralError
            is VpnConnectionState.Disconnected -> if (enabled) ElectricBlue else NavyOutline
        },
        label = "ring_color",
    )

    val buttonLabel = when (vpnState) {
        is VpnConnectionState.Connected -> "DISCONNECT"
        is VpnConnectionState.Connecting -> "CANCEL"
        is VpnConnectionState.Reconnecting -> "DISCONNECT"
        is VpnConnectionState.ConnectionFailed -> "RETRY CONNECT"
        is VpnConnectionState.Disconnected -> "CONNECT"
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.padding(vertical = 8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(196.dp)
                .scale(pulseScale)
                .clip(CircleShape)
                .background(ringColor.copy(alpha = 0.14f))
                .border(2.dp, ringColor.copy(alpha = 0.4f), CircleShape)
        )

        Box(
            modifier = Modifier
                .size(156.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(ringColor.copy(alpha = 0.35f), NavySurfaceElevated)
                    )
                )
                .border(3.dp, ringColor, CircleShape)
                .clickable(enabled = enabled || isConnected || isConnectingOrReconnecting, onClick = onClick)
                .testTag("vpn_connect_button"),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.PowerSettingsNew,
                    contentDescription = buttonLabel,
                    tint = if (enabled || isConnected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(44.dp),
                )
                Text(
                    text = buttonLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (enabled || isConnected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TelemetryMetricCard(
    modifier: Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    label: String,
    value: String,
    subValue: String,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.border(1.dp, NavyOutline, RoundedCornerShape(18.dp)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(icon, contentDescription = label, tint = iconTint, modifier = Modifier.size(16.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontFamily = JetBrainsMonoFontFamily,
            )
            Text(
                text = subValue,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = JetBrainsMonoFontFamily,
                color = iconTint,
            )
        }
    }
}

private fun formatDuration(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val h = safe / 3600L
    val m = (safe % 3600L) / 60L
    val s = safe % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
}
