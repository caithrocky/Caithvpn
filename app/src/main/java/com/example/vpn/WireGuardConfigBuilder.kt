package com.example.vpn

import com.wireguard.config.Config
import com.wireguard.config.InetEndpoint
import com.wireguard.config.InetNetwork
import com.wireguard.config.Interface
import com.wireguard.config.Peer
import com.wireguard.crypto.Key
import com.wireguard.crypto.KeyPair
import java.net.InetAddress

object WireGuardConfigBuilder {

    fun generateKeyPair(): KeyPair = KeyPair()

    fun isValidWireGuardKey(keyBase64: String): Boolean {
        return runCatching {
            Key.fromBase64(keyBase64.trim())
            true
        }.getOrDefault(false)
    }

    fun isValidAssignedIpv4(ip: String): Boolean {
        val clean = ip.trim().substringBefore("/")
        val parts = clean.split(".")
        if (parts.size != 4) return false
        val octets = parts.mapNotNull { it.toIntOrNull() }
        if (octets.size != 4 || octets.any { it < 0 || it > 255 }) return false
        return octets[0] == 10 && octets[1] == 20 && octets[2] == 0 && octets[3] in 2..254
    }

    fun formatEndpoint(host: String, port: Int): String {
        val trimmed = host.trim()
        require(trimmed.isNotEmpty()) { "Server endpoint host cannot be empty" }
        require(port in 1..65535) { "Port must be between 1 and 65535" }
        return if (trimmed.contains(":") && !trimmed.startsWith("[")) {
            "[$trimmed]:$port"
        } else {
            "$trimmed:$port"
        }
    }

    fun parseDnsServers(rawDns: String): List<InetAddress> {
        val tokens = rawDns.split(",", ";", " ")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        require(tokens.isNotEmpty()) { "At least one DNS server is required" }
        return tokens.map { InetAddress.getByName(it) }
    }

    fun buildConfig(request: VpnSessionRequest): Config {
        val cleanIp = request.assignedIp.trim().substringBefore("/")
        require(isValidAssignedIpv4(cleanIp)) {
            "Assigned VPN IP '$cleanIp' is outside the valid 10.20.0.2–10.20.0.254 community subnet"
        }
        require(isValidWireGuardKey(request.clientPrivateKeyBase64)) {
            "Invalid local WireGuard private key"
        }
        require(isValidWireGuardKey(request.serverPublicKey)) {
            "Invalid server WireGuard public key"
        }

        val interfaceBuilder = Interface.Builder()
            .parsePrivateKey(request.clientPrivateKeyBase64.trim())
            .addAddress(InetNetwork.parse("$cleanIp/32"))
            .setMtu(request.mtu.coerceIn(1280, 1500))

        parseDnsServers(request.dnsServers).forEach { dns ->
            interfaceBuilder.addDnsServer(dns)
        }

        if (request.excludedPackages.isNotEmpty()) {
            interfaceBuilder.excludeApplications(request.excludedPackages)
        }

        val peerBuilder = Peer.Builder()
            .parsePublicKey(request.serverPublicKey.trim())
            .setEndpoint(InetEndpoint.parse(formatEndpoint(request.endpointHost, request.listenPort)))
            .addAllowedIp(InetNetwork.parse("0.0.0.0/0"))
            .setPersistentKeepalive(request.persistentKeepaliveSeconds.coerceIn(10, 120))

        if (request.blockIpv6Leaks) {
            peerBuilder.addAllowedIp(InetNetwork.parse("::/0"))
        }

        return Config.Builder()
            .setInterface(interfaceBuilder.build())
            .addPeer(peerBuilder.build())
            .build()
    }

    /**
     * Allocates the next unused IPv4 address from 10.20.0.2..10.20.0.11 (or up to maxUsers + 1)
     * ensuring zero duplicate IP allocations.
     */
    fun allocateNextAvailableIp(usedIps: Collection<String>, maxUsers: Int = 10): String? {
        val normalizedUsed = usedIps.map { it.trim().substringBefore("/") }.toSet()
        val maxOctet = (1 + maxUsers.coerceIn(1, 253)).coerceAtMost(254)
        for (lastOctet in 2..maxOctet) {
            val candidate = "10.20.0.$lastOctet"
            if (candidate !in normalizedUsed) {
                return candidate
            }
        }
        return null
    }
}
