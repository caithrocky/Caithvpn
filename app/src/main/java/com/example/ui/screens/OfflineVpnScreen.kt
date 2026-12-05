package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.CaithVpnApplication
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
import com.example.vpn.CaithVpnMonitorService
import com.example.vpn.DiagnosticReport
import com.example.vpn.NetworkDiagnostics
import com.example.vpn.OfflinePeerPass
import com.example.vpn.OfflinePeerPassCodec
import com.example.vpn.VpnConnectionState
import com.example.vpn.VpnSessionRequest
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineVpnScreen(
    onBack: () -> Unit,
    onAdminSignInClick: () -> Unit,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val app = context.applicationContext as CaithVpnApplication
    val identityStore = app.identityStore
    val vpnController = app.vpnController
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    val vpnState by vpnController.connectionState.collectAsStateWithLifecycle()

    var activePass by remember { mutableStateOf<OfflinePeerPass?>(null) }
    var passInput by remember { mutableStateOf("") }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var diagnosticReport by remember { mutableStateOf<DiagnosticReport?>(null) }
    var isRunningDiag by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        activePass = identityStore.getOfflinePass()
    }

    var nowEpochMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(vpnState) {
        while (vpnState is VpnConnectionState.Connected) {
            nowEpochMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    fun startOfflineTunnel(pass: OfflinePeerPass) {
        statusNotice = null
        vpnController.connect(
            VpnSessionRequest(
                userId = "offline_${pass.deviceId}",
                deviceId = pass.deviceId,
                serverId = pass.serverId,
                serverName = pass.serverName,
                endpointHost = pass.endpointHost,
                listenPort = pass.listenPort,
                serverPublicKey = pass.serverPublicKey,
                assignedIp = pass.assignedIp,
                clientPrivateKeyBase64 = pass.clientPrivateKeyBase64,
                dnsServers = pass.dnsServers,
                mtu = pass.mtu,
                blockIpv6Leaks = pass.blockIpv6Leaks,
                autoReconnectOnNetworkSwitch = true,
            )
        )
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { /* Tunnel proceeds regardless */ }
    )

    val vpnConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { result ->
            val pass = activePass
            if (result.resultCode == Activity.RESULT_OK && pass != null) {
                startOfflineTunnel(pass)
            }
        }
    )

    fun triggerOfflineConnect(pass: OfflinePeerPass) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        val consentIntent = vpnController.prepareVpnIntent()
        if (consentIntent != null) {
            vpnConsentLauncher.launch(consentIntent)
        } else {
            startOfflineTunnel(pass)
        }
    }

    val (statusLabel, statusColor, statusBg) = when (vpnState) {
        is VpnConnectionState.Disconnected -> Triple("Disconnected", MaterialTheme.colorScheme.onSurfaceVariant, NavySurfaceElevated)
        is VpnConnectionState.Connecting -> Triple("Connecting", AmberConnecting, AmberContainer)
        is VpnConnectionState.Connected -> Triple("Connected", EmeraldConnected, EmeraldContainer)
        is VpnConnectionState.Reconnecting -> Triple("Reconnecting", AmberConnecting, AmberContainer)
        is VpnConnectionState.ConnectionFailed -> Triple("Connection failed", CoralError, CoralContainer)
    }

    Scaffold(
        containerColor = NavyDeep,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = CyberCyan)
                        Text("Offline Peer Tunnel")
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = onAdminSignInClick) {
                        Text("Admin Sign In", color = CyberCyan)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = NavySurface),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(NavyDeep, NavySurface.copy(alpha = 0.6f), NavyDeep)))
                .padding(innerPadding),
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
                Surface(
                    color = statusBg,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .border(1.dp, statusColor.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                        .testTag("offline_vpn_status_badge"),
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

                Card(
                    colors = CardDefaults.cardColors(containerColor = NavySurfaceElevated),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, ElectricBlue.copy(alpha = 0.4f), RoundedCornerShape(14.dp)),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("No Sign-Up or Google Login Required", style = MaterialTheme.typography.titleMedium, color = CyberCyan)
                        Text(
                            text = "Use an Admin-issued Offline Peer Pass (CAITH1:...) or WireGuard .conf locally inside Android Keystore. " +
                                "Note: your phone still needs an active Wi-Fi, local hotspot, or mobile carrier signal able to send UDP packets to the WireGuard server.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (!statusNotice.isNullOrBlank()) {
                    Card(colors = CardDefaults.cardColors(containerColor = NavySurfaceElevated)) {
                        Text(
                            text = statusNotice!!,
                            style = MaterialTheme.typography.bodyMedium,
                            color = CyberCyan,
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                        )
                    }
                }

                val savedPass = activePass
                if (savedPass != null) {
                    val isTunnelActive = vpnState is VpnConnectionState.Connected ||
                        vpnState is VpnConnectionState.Connecting ||
                        vpnState is VpnConnectionState.Reconnecting
                    val ringColor = when (vpnState) {
                        is VpnConnectionState.Connected -> EmeraldConnected
                        is VpnConnectionState.Connecting, is VpnConnectionState.Reconnecting -> AmberConnecting
                        is VpnConnectionState.ConnectionFailed -> CoralError
                        is VpnConnectionState.Disconnected -> ElectricBlue
                    }

                    Box(
                        modifier = Modifier
                            .size(164.dp)
                            .clip(CircleShape)
                            .background(ringColor.copy(alpha = 0.14f))
                            .border(3.dp, ringColor, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Button(
                            onClick = {
                                if (isTunnelActive) vpnController.disconnect()
                                else triggerOfflineConnect(savedPass)
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = ringColor),
                            modifier = Modifier
                                .size(134.dp)
                                .testTag("offline_vpn_connect_button"),
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Filled.PowerSettingsNew, contentDescription = "Toggle Offline VPN", modifier = Modifier.size(32.dp))
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (isTunnelActive) "DISCONNECT" else "CONNECT",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }

                    when (val st = vpnState) {
                        is VpnConnectionState.Connecting -> {
                            Text(st.stage, style = MaterialTheme.typography.bodyMedium, color = AmberConnecting)
                        }
                        is VpnConnectionState.Reconnecting -> {
                            Text(st.reason, style = MaterialTheme.typography.bodyMedium, color = AmberConnecting)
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
                                    Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = CoralError)
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("Tunnel Failed (${st.errorCode})", style = MaterialTheme.typography.titleMedium, color = CoralError)
                                        Text(st.reason, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        }
                        else -> Unit
                    }

                    val rxBytes = (vpnState as? VpnConnectionState.Connected)?.rxBytes ?: 0L
                    val txBytes = (vpnState as? VpnConnectionState.Connected)?.txBytes ?: 0L
                    val durationSec = if (vpnState is VpnConnectionState.Connected) {
                        ((nowEpochMs - (vpnState as VpnConnectionState.Connected).connectedSinceEpochMs) / 1000L).coerceAtLeast(0L)
                    } else 0L
                    val durationStr = String.format(
                        Locale.US,
                        "%02d:%02d:%02d",
                        durationSec / 3600L,
                        (durationSec % 3600L) / 60L,
                        durationSec % 60L,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = NavySurface),
                            modifier = Modifier.weight(1f).border(1.dp, NavyOutline, RoundedCornerShape(16.dp)),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Filled.ArrowDownward, contentDescription = null, tint = CyberCyan, modifier = Modifier.size(16.dp))
                                    Text("DOWNLOAD", style = MaterialTheme.typography.labelSmall)
                                }
                                Text(CaithVpnMonitorService.formatBytesCompact(rxBytes), style = MaterialTheme.typography.titleMedium, fontFamily = JetBrainsMonoFontFamily)
                            }
                        }
                        Card(
                            colors = CardDefaults.cardColors(containerColor = NavySurface),
                            modifier = Modifier.weight(1f).border(1.dp, NavyOutline, RoundedCornerShape(16.dp)),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Filled.ArrowUpward, contentDescription = null, tint = ElectricBlue, modifier = Modifier.size(16.dp))
                                    Text("UPLOAD", style = MaterialTheme.typography.labelSmall)
                                }
                                Text(CaithVpnMonitorService.formatBytesCompact(txBytes), style = MaterialTheme.typography.titleMedium, fontFamily = JetBrainsMonoFontFamily)
                            }
                        }
                    }

                    Card(
                        colors = CardDefaults.cardColors(containerColor = NavySurface),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, NavyOutline, RoundedCornerShape(18.dp)),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("ACTIVE OFFLINE PEER PASS", style = MaterialTheme.typography.labelMedium, color = CyberCyan)
                            Text("${savedPass.label} • ${savedPass.serverName}", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Assigned VPN IP: ${savedPass.assignedIp} • Duration: $durationStr",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                            )
                            Text(
                                text = "Endpoint: ${savedPass.endpointHost}:${savedPass.listenPort}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "Peer Key: ${savedPass.clientPublicKeyBase64}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        isRunningDiag = true
                                        scope.launch {
                                            diagnosticReport = NetworkDiagnostics.runDiagnostics(
                                                context = context,
                                                endpointHost = savedPass.endpointHost,
                                                listenPort = savedPass.listenPort,
                                            )
                                            isRunningDiag = false
                                        }
                                    },
                                    enabled = !isRunningDiag,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text(if (isRunningDiag) "Testing..." else "Diagnostics")
                                }
                                OutlinedButton(
                                    onClick = {
                                        vpnController.disconnect()
                                        scope.launch {
                                            identityStore.clearOfflinePass()
                                            activePass = null
                                            diagnosticReport = null
                                            statusNotice = "Removed offline peer pass from local keystore."
                                        }
                                    },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralError),
                                ) {
                                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove Pass", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text("Clear")
                                }
                            }
                        }
                    }

                    diagnosticReport?.let { rep ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = NavySurfaceElevated),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Network Probe (${rep.networkTransport})", style = MaterialTheme.typography.titleSmall, color = CyberCyan)
                                Text(rep.endpointReachabilityNote, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }

                // Import / Replace Offline Peer Pass Card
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
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.Key, contentDescription = null, tint = CyberCyan)
                            Text(
                                text = if (savedPass == null) "Import Offline Peer Pass" else "Replace Peer Pass",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = "Ask your CAITHVPN admin (caithrocky4@gmail.com or vilerocky@gmail.com) for a CAITH1:... Offline Peer Pass via Bluetooth, Nearby Share, SMS, or WhatsApp, or paste a WireGuard .conf file.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = passInput,
                            onValueChange = { passInput = it },
                            label = { Text("Paste CAITH1:... pass or [Interface]/[Peer] config") },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("offline_pass_input"),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = {
                                    val pasted = clipboard.getText()?.text.orEmpty()
                                    if (pasted.isNotBlank()) {
                                        passInput = pasted
                                    } else {
                                        statusNotice = "Clipboard is empty."
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Paste")
                            }
                            Button(
                                onClick = {
                                    val parsed = OfflinePeerPassCodec.decode(passInput)
                                    parsed.fold(
                                        onSuccess = { newPass ->
                                            scope.launch {
                                                identityStore.saveOfflinePass(newPass)
                                                activePass = newPass
                                                passInput = ""
                                                statusNotice = "Saved offline pass for '${newPass.label}' (${newPass.assignedIp}) inside Android Keystore."
                                            }
                                        },
                                        onFailure = { err ->
                                            statusNotice = err.localizedMessage ?: "Invalid Offline Peer Pass"
                                        }
                                    )
                                },
                                enabled = passInput.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("offline_pass_import_button"),
                            ) {
                                Text("Save Pass")
                            }
                        }
                    }
                }
            }
        }
    }
}
