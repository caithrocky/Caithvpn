package com.example.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object NetworkDiagnostics {

    fun detectCurrentNetworkLabel(context: Context): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "UNKNOWN"
        val activeNetwork = cm.activeNetwork ?: return "OFFLINE"
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return "UNKNOWN"

        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                val carrier = readCarrierName(context).uppercase()
                when {
                    carrier.contains("SAFARICOM") -> "SAFARICOM"
                    carrier.contains("AIRTEL") -> "AIRTEL"
                    carrier.contains("TELKOM") -> "TELKOM"
                    carrier.isNotBlank() -> carrier.take(24)
                    else -> "CELLULAR"
                }
            }
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
            else -> "OTHER"
        }
    }

    fun readCarrierName(context: Context): String {
        return try {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            tm?.networkOperatorName?.trim().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    suspend fun runDiagnostics(
        context: Context,
        endpointHost: String,
        listenPort: Int,
    ): DiagnosticReport = withContext(Dispatchers.IO) {
        val networkLabel = detectCurrentNetworkLabel(context)
        val carrier = readCarrierName(context).ifBlank { "Wi-Fi / Not Cellular" }

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val linkProps: LinkProperties? = cm?.activeNetwork?.let { cm.getLinkProperties(it) }
        val hasIpv6 = linkProps?.linkAddresses?.any { it.address is Inet6Address } ?: false

        var resolvedIps: List<String> = emptyList()
        var dnsLatency: Long? = null
        var dnsError: String? = null
        var udpSent = false
        var reachabilityNote = "Server host not configured"

        if (endpointHost.isNotBlank()) {
            val start = System.currentTimeMillis()
            try {
                val addresses = InetAddress.getAllByName(endpointHost.trim())
                dnsLatency = System.currentTimeMillis() - start
                resolvedIps = addresses.mapNotNull { it.hostAddress }.distinct()
                val targetAddr = addresses.firstOrNull()
                if (targetAddr != null) {
                    // Send a single empty UDP probe to test local egress/routing; note WireGuard
                    // intentionally ignores unauthenticated packets so UDP response is not expected
                    // without a real Noise handshake.
                    runCatching {
                        DatagramSocket().use { socket ->
                            socket.soTimeout = 1500
                            val packet = DatagramPacket(
                                ByteArray(1),
                                1,
                                InetSocketAddress(targetAddr, listenPort.coerceIn(1, 65535))
                            )
                            socket.send(packet)
                            udpSent = true
                        }
                    }.onFailure { err ->
                        reachabilityNote = "UDP egress failed on $networkLabel: ${err.localizedMessage}"
                    }
                    if (udpSent) {
                        reachabilityNote = "DNS resolved to ${resolvedIps.joinToString()} in ${dnsLatency}ms. " +
                            "UDP socket egress succeeded on $networkLabel; full WireGuard Noise handshake is verified during Connect."
                    }
                }
            } catch (e: Exception) {
                dnsError = e.localizedMessage ?: e.javaClass.simpleName
                reachabilityNote = "DNS resolution failed for '$endpointHost': $dnsError"
            }
        }

        DiagnosticReport(
            networkTransport = networkLabel,
            carrierName = carrier,
            dnsResolvedIps = resolvedIps,
            dnsLatencyMs = dnsLatency,
            dnsError = dnsError,
            udpProbeSent = udpSent,
            endpointReachabilityNote = reachabilityNote,
            ipv6PresentOnNetwork = hasIpv6,
            timestampEpochMs = System.currentTimeMillis(),
        )
    }
}
