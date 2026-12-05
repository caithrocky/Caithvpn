package com.example.vpn

import android.util.Base64
import com.wireguard.crypto.Key
import com.wireguard.crypto.KeyPair
import java.nio.charset.StandardCharsets
import org.json.JSONObject

data class OfflinePeerPass(
    val deviceId: String,
    val label: String,
    val assignedIp: String,
    val clientPrivateKeyBase64: String,
    val clientPublicKeyBase64: String,
    val serverId: String,
    val serverName: String,
    val endpointHost: String,
    val listenPort: Int,
    val serverPublicKey: String,
    val dnsServers: String,
    val mtu: Int,
    val blockIpv6Leaks: Boolean = true,
)

object OfflinePeerPassCodec {
    private const val PREFIX = "CAITH1:"

    fun encode(pass: OfflinePeerPass): String {
        val json = JSONObject().apply {
            put("v", 1)
            put("id", pass.deviceId)
            put("name", pass.label)
            put("ip", pass.assignedIp)
            put("priv", pass.clientPrivateKeyBase64)
            put("srvId", pass.serverId)
            put("srvName", pass.serverName)
            put("host", pass.endpointHost)
            put("port", pass.listenPort)
            put("srvPub", pass.serverPublicKey)
            put("dns", pass.dnsServers)
            put("mtu", pass.mtu)
            put("v6", pass.blockIpv6Leaks)
        }.toString()
        val encoded = Base64.encodeToString(
            json.toByteArray(StandardCharsets.UTF_8),
            Base64.NO_WRAP or Base64.URL_SAFE
        )
        return "$PREFIX$encoded"
    }

    fun decode(rawInput: String): Result<OfflinePeerPass> = runCatching {
        val trimmed = rawInput.trim()
        require(trimmed.isNotBlank()) { "Paste an Offline Peer Pass (CAITH1:...) or WireGuard [Interface] config." }
        if (trimmed.startsWith(PREFIX, ignoreCase = true)) {
            decodeCaithPass(trimmed)
        } else if (trimmed.contains("[Interface]", ignoreCase = true) && trimmed.contains("[Peer]", ignoreCase = true)) {
            decodeWgQuickConfig(trimmed)
        } else {
            throw IllegalArgumentException("Unrecognized format. Expected a CAITH1:... peer pass or WireGuard .conf text.")
        }
    }

    private fun decodeCaithPass(token: String): OfflinePeerPass {
        val payloadB64 = token.substring(PREFIX.length).trim()
        val jsonBytes = Base64.decode(payloadB64, Base64.NO_WRAP or Base64.URL_SAFE)
        val obj = JSONObject(String(jsonBytes, StandardCharsets.UTF_8))

        val priv = obj.getString("priv").trim()
        val kp = KeyPair(Key.fromBase64(priv))
        val assignedIp = obj.getString("ip").trim().substringBefore("/")
        require(WireGuardConfigBuilder.isValidAssignedIpv4(assignedIp)) {
            "Invalid VPN IP '$assignedIp' in pass."
        }
        val srvPub = obj.getString("srvPub").trim()
        require(WireGuardConfigBuilder.isValidWireGuardKey(srvPub)) {
            "Invalid server public key in pass."
        }
        val host = obj.getString("host").trim()
        require(host.length >= 3) { "Invalid server host in pass." }
        val port = obj.optInt("port", 51820).coerceIn(1024, 65535)

        return OfflinePeerPass(
            deviceId = obj.optString("id", "offline_peer").ifBlank { "offline_peer" },
            label = obj.optString("name", "Community Member").ifBlank { "Community Member" },
            assignedIp = assignedIp,
            clientPrivateKeyBase64 = kp.privateKey.toBase64(),
            clientPublicKeyBase64 = kp.publicKey.toBase64(),
            serverId = obj.optString("srvId", "home_primary").ifBlank { "home_primary" },
            serverName = obj.optString("srvName", "CAITHVPN Gateway").ifBlank { "CAITHVPN Gateway" },
            endpointHost = host,
            listenPort = port,
            serverPublicKey = srvPub,
            dnsServers = obj.optString("dns", "1.1.1.1, 9.9.9.9").ifBlank { "1.1.1.1, 9.9.9.9" },
            mtu = obj.optInt("mtu", 1280).coerceIn(1280, 1500),
            blockIpv6Leaks = obj.optBoolean("v6", true),
        )
    }

    private fun decodeWgQuickConfig(confText: String): OfflinePeerPass {
        var inInterface = false
        var inPeer = false
        var priv = ""
        var address = ""
        var dns = "1.1.1.1, 9.9.9.9"
        var mtu = 1280
        var srvPub = ""
        var endpoint = ""
        var blockV6 = true

        confText.lineSequence().forEach { rawLine ->
            val line = rawLine.substringBefore("#").trim()
            if (line.isEmpty()) return@forEach
            when {
                line.equals("[Interface]", ignoreCase = true) -> {
                    inInterface = true; inPeer = false
                }
                line.equals("[Peer]", ignoreCase = true) -> {
                    inInterface = false; inPeer = true
                }
                line.contains("=") -> {
                    val key = line.substringBefore("=").trim().lowercase()
                    val value = line.substringAfter("=").trim()
                    if (inInterface) {
                        when (key) {
                            "privatekey" -> priv = value
                            "address" -> address = value.split(",").first().trim().substringBefore("/")
                            "dns" -> dns = value
                            "mtu" -> mtu = value.toIntOrNull()?.coerceIn(1280, 1500) ?: 1280
                        }
                    } else if (inPeer) {
                        when (key) {
                            "publickey" -> srvPub = value
                            "endpoint" -> endpoint = value
                            "allowedips" -> blockV6 = value.contains("::/0")
                        }
                    }
                }
            }
        }

        val kp = KeyPair(Key.fromBase64(priv))
        require(WireGuardConfigBuilder.isValidAssignedIpv4(address)) {
            "WireGuard config Address '$address' must be in 10.20.0.2–10.20.0.254"
        }
        require(WireGuardConfigBuilder.isValidWireGuardKey(srvPub)) {
            "WireGuard Peer PublicKey is invalid."
        }
        val lastColon = endpoint.lastIndexOf(':')
        require(lastColon > 0) { "WireGuard Endpoint must be host:port" }
        val host = endpoint.substring(0, lastColon).removePrefix("[").removeSuffix("]")
        val port = endpoint.substring(lastColon + 1).toIntOrNull()?.coerceIn(1024, 65535) ?: 51820

        return OfflinePeerPass(
            deviceId = "offline_wg_conf",
            label = "Imported WireGuard Profile",
            assignedIp = address,
            clientPrivateKeyBase64 = kp.privateKey.toBase64(),
            clientPublicKeyBase64 = kp.publicKey.toBase64(),
            serverId = "home_primary",
            serverName = "CAITHVPN Gateway",
            endpointHost = host,
            listenPort = port,
            serverPublicKey = srvPub,
            dnsServers = dns,
            mtu = mtu,
            blockIpv6Leaks = blockV6,
        )
    }

    fun formatUbuntuWgCommand(publicKey: String, assignedIp: String): String {
        val cleanIp = assignedIp.trim().substringBefore("/")
        return "sudo wg set wg0 peer $publicKey allowed-ips $cleanIp/32 && sudo wg-quick save wg0"
    }
}
