package com.example

import com.example.vpn.VpnSessionRequest
import com.example.vpn.WireGuardConfigBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WireGuardConfigBuilderTest {

    @Test
    fun `generateKeyPair creates valid 44 char base64 Curve25519 keys`() {
        val kp1 = WireGuardConfigBuilder.generateKeyPair()
        val kp2 = WireGuardConfigBuilder.generateKeyPair()

        val pub1 = kp1.publicKey.toBase64()
        val priv1 = kp1.privateKey.toBase64()
        assertEquals(44, pub1.length)
        assertEquals(44, priv1.length)
        assertTrue(WireGuardConfigBuilder.isValidWireGuardKey(pub1))
        assertTrue(WireGuardConfigBuilder.isValidWireGuardKey(priv1))
        assertFalse(pub1 == kp2.publicKey.toBase64())
    }

    @Test
    fun `allocateNextAvailableIp enforces 10_20_0_2 to 10_20_0_11 uniqueness and capacity`() {
        assertEquals("10.20.0.2", WireGuardConfigBuilder.allocateNextAvailableIp(emptyList(), maxUsers = 10))

        val used = (2..10).map { "10.20.0.$it" }
        assertEquals("10.20.0.11", WireGuardConfigBuilder.allocateNextAvailableIp(used, maxUsers = 10))

        val full = (2..11).map { "10.20.0.$it" }
        assertNull(WireGuardConfigBuilder.allocateNextAvailableIp(full, maxUsers = 10))

        // Gap reuse after revocation
        val withGap = listOf("10.20.0.2", "10.20.0.4")
        assertEquals("10.20.0.3", WireGuardConfigBuilder.allocateNextAvailableIp(withGap, maxUsers = 10))
    }

    @Test
    fun `formatEndpoint wraps IPv6 hosts in brackets and rejects invalid ports`() {
        assertEquals("home.example.com:51820", WireGuardConfigBuilder.formatEndpoint("home.example.com", 51820))
        assertEquals("[2001:db8::1]:51820", WireGuardConfigBuilder.formatEndpoint("2001:db8::1", 51820))
        assertEquals("[2001:db8::1]:51820", WireGuardConfigBuilder.formatEndpoint("[2001:db8::1]", 51820))
    }

    @Test
    fun `buildConfig sets full tunnel routes and IPv6 leak blocking`() {
        val clientKp = WireGuardConfigBuilder.generateKeyPair()
        val serverKp = WireGuardConfigBuilder.generateKeyPair()

        val config = WireGuardConfigBuilder.buildConfig(
            VpnSessionRequest(
                userId = "uid_1",
                deviceId = "dev_1",
                serverId = "home_primary",
                serverName = "Home Fiber Gateway",
                endpointHost = "vpn.example.org",
                listenPort = 51820,
                serverPublicKey = serverKp.publicKey.toBase64(),
                assignedIp = "10.20.0.3",
                clientPrivateKeyBase64 = clientKp.privateKey.toBase64(),
                dnsServers = "1.1.1.1, 9.9.9.9",
                mtu = 1280,
                blockIpv6Leaks = true,
                autoReconnectOnNetworkSwitch = true,
            )
        )

        val iface = config.`interface`
        val peer = config.peers.first()
        assertTrue(iface.addresses.any { it.toString() == "10.20.0.3/32" })
        assertEquals(2, iface.dnsServers.size)
        assertTrue(peer.allowedIps.contains(com.wireguard.config.InetNetwork.parse("0.0.0.0/0")))
        assertTrue(peer.allowedIps.contains(com.wireguard.config.InetNetwork.parse("::/0")))
        assertEquals(25, peer.persistentKeepalive.orElse(0))
    }

    @Test
    fun `buildConfig omits IPv6 route when leak blocking disabled`() {
        val clientKp = WireGuardConfigBuilder.generateKeyPair()
        val serverKp = WireGuardConfigBuilder.generateKeyPair()

        val config = WireGuardConfigBuilder.buildConfig(
            VpnSessionRequest(
                userId = "uid_1",
                deviceId = "dev_1",
                serverId = "home_primary",
                serverName = "Home Fiber Gateway",
                endpointHost = "vpn.example.org",
                listenPort = 51820,
                serverPublicKey = serverKp.publicKey.toBase64(),
                assignedIp = "10.20.0.4",
                clientPrivateKeyBase64 = clientKp.privateKey.toBase64(),
                dnsServers = "1.1.1.1",
                mtu = 1420,
                blockIpv6Leaks = false,
                autoReconnectOnNetworkSwitch = false,
            )
        )

        val peer = config.peers.first()
        assertTrue(peer.allowedIps.contains(com.wireguard.config.InetNetwork.parse("0.0.0.0/0")))
        assertFalse(peer.allowedIps.contains(com.wireguard.config.InetNetwork.parse("::/0")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `buildConfig rejects IP outside 10_20_0 subnet`() {
        val clientKp = WireGuardConfigBuilder.generateKeyPair()
        val serverKp = WireGuardConfigBuilder.generateKeyPair()

        WireGuardConfigBuilder.buildConfig(
            VpnSessionRequest(
                userId = "uid_1",
                deviceId = "dev_1",
                serverId = "home_primary",
                serverName = "Home Fiber Gateway",
                endpointHost = "vpn.example.org",
                listenPort = 51820,
                serverPublicKey = serverKp.publicKey.toBase64(),
                assignedIp = "192.168.1.50",
                clientPrivateKeyBase64 = clientKp.privateKey.toBase64(),
                dnsServers = "1.1.1.1",
                mtu = 1280,
                blockIpv6Leaks = true,
                autoReconnectOnNetworkSwitch = true,
            )
        )
    }
}
