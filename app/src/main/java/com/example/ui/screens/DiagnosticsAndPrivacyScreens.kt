package com.example.ui.screens

import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberConnecting
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.EmeraldConnected
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NavyOutline
import com.example.ui.theme.NavySurface
import com.example.vpn.DiagnosticReport

@Composable
fun DiagnosticsScreen(
    report: DiagnosticReport?,
    isRunning: Boolean,
    serverHost: String,
    serverPort: Int,
    onRunDiagnostics: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Help & Diagnostics", style = MaterialTheme.typography.headlineMedium)

            Button(
                onClick = onRunDiagnostics,
                enabled = !isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("run_diagnostics_button"),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                shape = RoundedCornerShape(16.dp),
            ) {
                if (isRunning) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                    Spacer(Modifier.size(10.dp))
                    Text("Running Live Network Probe...")
                } else {
                    Icon(Icons.Filled.NetworkCheck, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text("Run Network & Reachability Test")
                }
            }

            if (report != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = NavySurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, NavyOutline, RoundedCornerShape(18.dp)),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("LIVE DIAGNOSTIC REPORT", style = MaterialTheme.typography.labelMedium, color = CyberCyan)
                        DiagLine("Transport", report.networkTransport)
                        DiagLine("Carrier", report.carrierName)
                        DiagLine("IPv6 Stack Present", if (report.ipv6PresentOnNetwork) "Yes (protected by ::/0)" else "No")
                        DiagLine("Configured Endpoint", if (serverHost.isBlank()) "None" else "$serverHost:$serverPort")
                        DiagLine("DNS Resolved IPs", report.dnsResolvedIps.joinToString().ifBlank { report.dnsError ?: "None" })
                        DiagLine("DNS Latency", report.dnsLatencyMs?.let { "${it} ms" } ?: "N/A")
                        DiagLine("UDP Egress Probe", if (report.udpProbeSent) "Sent" else "Failed / Not Sent")
                        Text(
                            text = report.endpointReachabilityNote,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (report.dnsError != null) AmberConnecting else EmeraldConnected,
                        )
                    }
                }
            }

            InfoCard(
                icon = Icons.Filled.Warning,
                iconTint = AmberConnecting,
                title = "Home Router, CGNAT & Dynamic IP",
                body = "WireGuard requires UDP packets (default port 51820/UDP) to reach the Ubuntu server. " +
                    "If the owner's home ISP uses Carrier-Grade NAT (CGNAT) or blocks inbound UDP port forwarding, " +
                    "direct home connections will time out at the handshake stage. In that case, use Dynamic DNS + router port forwarding " +
                    "(if public IPv4/IPv6 is reachable) or a lightweight VPS WireGuard relay (documented in /docs/SETUP_AND_NETWORKING.md).",
            )

            InfoCard(
                icon = Icons.Filled.CellTower,
                iconTint = CyberCyan,
                title = "Safaricom, Airtel, Telkom & Wi-Fi",
                body = "CAITHVPN uses standard WireGuard UDP transport and does not inject APN bypasses or billing exploits. " +
                    "Standard mobile operator data charges still apply when connected on Safaricom, Airtel, or Telkom cellular networks. " +
                    "If cellular MTU fragmentation occurs, lower Tunnel MTU in Settings to 1280.",
            )

            InfoCard(
                icon = Icons.Filled.BatteryChargingFull,
                iconTint = EmeraldConnected,
                title = "Battery & Background Reliability",
                body = "CAITHVPN runs a foreground monitor service and Android VpnService so tunnels survive screen lock and network transitions. " +
                    "If your phone aggressively kills background services, set CAITHVPN to Unrestricted under Android Battery settings.",
            )
        }
    }
}

@Composable
fun PrivacySecurityScreen(
    onBack: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Privacy & Security", style = MaterialTheme.typography.headlineMedium)
            }

            InfoCard(
                icon = Icons.Filled.Shield,
                iconTint = CyberCyan,
                title = "Cryptographic Tunnel Architecture",
                body = "All IPv4 and IPv6 traffic is encapsulated with WireGuard (Curve25519 key exchange, ChaCha20Poly1305 AEAD encryption, BLAKE2s hashing). " +
                    "Each device generates a unique Curve25519 keypair locally.",
            )
            InfoCard(
                icon = Icons.Filled.Security,
                iconTint = EmeraldConnected,
                title = "Android Keystore Key Protection",
                body = "Your WireGuard private key is encrypted at rest with a hardware-backed AES-256-GCM key inside AndroidKeyStore and never uploaded to Firestore or any server. " +
                    "Only your public key is registered for peer authorization.",
            )
            InfoCard(
                icon = Icons.Filled.CellTower,
                iconTint = ElectricBlue,
                title = "Zero-Trust Access & Billing Transparency",
                body = "User profiles, IP allocations, and peer revocations are enforced server-side via Firebase Auth and Firestore security rules. " +
                    "Connecting via mobile carriers (Safaricom, Airtel, Telkom) consumes your regular mobile data bundle.",
            )
        }
    }
}

@Composable
private fun DiagLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, style = MaterialTheme.typography.labelSmall, fontFamily = JetBrainsMonoFontFamily)
    }
}

@Composable
private fun InfoCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: androidx.compose.ui.graphics.Color,
    title: String,
    body: String,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, NavyOutline, RoundedCornerShape(18.dp)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(icon, contentDescription = null, tint = iconTint)
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
