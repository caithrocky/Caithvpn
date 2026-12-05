package com.example

import com.example.vpn.OfflinePeerPass
import com.example.vpn.OfflinePeerPassCodec
import com.example.vpn.WireGuardConfigBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflinePeerPassCodecTest {

    @Test
    fun `encode and decode CAITH1 offline pass preserves fields and validates keypair`() {
        val clientKeys = WireGuardConfigBuilder.generateKeyPair()
        val serverKeys = WireGuardConfigBuilder.generateKeyPair()

        val pass = OfflinePeerPass(
            deviceId = "dev_offline_01",
            label = "Alex Phone",
            assignedIp = "10.20.0.4",
            clientPrivateKeyBase64 = clientKeys.privateKey.toBase64(),
            clientPublicKeyBase64 = clientKeys.publicKey.toBase64(),
            serverId = "home_primary",
            serverName = "Home Fiber Gateway",
            endpointHost = "vpn.example.org",
            listenPort = 51820,
            serverPublicKey = serverKeys.publicKey.toBase64(),
            dnsServers = "1.1.1.1, 9.9.9.9",
            mtu = 1280,
            blockIpv6Leaks = true,
        )

        val encoded = OfflinePeerPassCodec.encode(pass)
        assertTrue(encoded.startsWith("CAITH1:"))

        val decoded = OfflinePeerPassCodec.decode(encoded).getOrThrow()
        assertEquals(pass.deviceId, decoded.deviceId)
        assertEquals(pass.label, decoded.label)
        assertEquals("10.20.0.4", decoded.assignedIp)
        assertEquals(clientKeys.publicKey.toBase64(), decoded.clientPublicKeyBase64)
        assertEquals("vpn.example.org", decoded.endpointHost)
        assertEquals(51820, decoded.listenPort)
        assertEquals(serverKeys.publicKey.toBase64(), decoded.serverPublicKey)
    }

    @Test
    fun `decode standard WireGuard conf text succeeds`() {
        val clientKeys = WireGuardConfigBuilder.generateKeyPair()
        val serverKeys = WireGuardConfigBuilder.generateKeyPair()

        val wgQuickConf = """
            [Interface]
            PrivateKey = ${clientKeys.privateKey.toBase64()}
            Address = 10.20.0.6/32
            DNS = 1.1.1.1
            MTU = 1360

            [Peer]
            PublicKey = ${serverKeys.publicKey.toBase64()}
            Endpoint = home.myddns.net:51820
            AllowedIPs = 0.0.0.0/0, ::/0
            PersistentKeepalive = 25
        """.trimIndent()

        val decoded = OfflinePeerPassCodec.decode(wgQuickConf).getOrThrow()
        assertEquals("10.20.0.6", decoded.assignedIp)
        assertEquals("home.myddns.net", decoded.endpointHost)
        assertEquals(51820, decoded.listenPort)
        assertEquals(1360, decoded.mtu)
        assertEquals(clientKeys.publicKey.toBase64(), decoded.clientPublicKeyBase64)
        assertTrue(decoded.blockIpv6Leaks)
    }

    @Test
    fun `decode rejects garbage input and formatUbuntuWgCommand formats wg set`() {
        val badResult = OfflinePeerPassCodec.decode("not-a-valid-pass")
        assertTrue(badResult.isFailure)

        val cmd = OfflinePeerPassCodec.formatUbuntuWgCommand(
            publicKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            assignedIp = "10.20.0.4/32",
        )
        assertEquals(
            "sudo wg set wg0 peer AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA= allowed-ips 10.20.0.4/32 && sudo wg-quick save wg0",
            cmd,
        )
    }
}
